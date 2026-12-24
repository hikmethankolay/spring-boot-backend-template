# syntax=docker/dockerfile:1

# --- Build stage: compile, extract the layered jar and list the JDK modules it needs ---
# Runs on the build machine's platform: the jar is the same for every target architecture.
# Base images are pinned by digest for reproducible builds; Dependabot proposes updates.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS build
WORKDIR /workspace

COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline

COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -DskipTests \
 && java -Djarmode=tools -jar target/*.jar extract --layers --destination target/extracted --application-filename app.jar
# Modules the code reaches (the libraries on the class path, so their module descriptors are not resolved), plus ones
# only loaded at runtime: Unsafe (Netty, Hibernate), JMX metrics, DNS, SASL and Kerberos (mail and JDBC authentication)
# and zipfs.
RUN jdeps --ignore-missing-deps --multi-release 25 --print-module-deps --recursive \
      --class-path 'target/extracted/dependencies/lib/*' target/extracted/application/app.jar \
      > modules.txt \
 && echo "$(cat modules.txt),jdk.unsupported,jdk.management,jdk.naming.dns,java.security.sasl,java.security.jgss,jdk.zipfs" \
      > modules.txt

# --- JRE stage: a Java runtime with only those modules ---
# Runs on the target platform, because jlink copies that platform's native libraries.
FROM eclipse-temurin:25-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS jre
COPY --from=build /workspace/modules.txt /modules.txt
RUN jlink --add-modules "$(cat /modules.txt)" --strip-debug --no-man-pages --no-header-files --compress=zip-6 \
      --output /jre

# --- AOT cache stage: a training run records the classes the app loads, so it starts in about half the time ---
# The cache only works with this exact runtime, these jars and this path, hence the same base, /opt/java and /app as
# below. The run stops once the context is ready (spring.context.exit) and connects to nothing: no migrations, no schema
# check, no JDBC metadata. Its secrets are dummies that no running app uses.
# BuildKit's container builder (the release uses it) sets OTEL_* to its own trace socket, which Spring Boot would read
# and refuse, so they are unset.
FROM eclipse-temurin:25-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS aot
COPY --from=jre /jre /opt/java
WORKDIR /app
COPY --from=build /workspace/target/extracted/dependencies/ ./
COPY --from=build /workspace/target/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/target/extracted/application/ ./
RUN unset OTEL_TRACES_EXPORTER OTEL_EXPORTER_OTLP_TRACES_ENDPOINT OTEL_EXPORTER_OTLP_TRACES_PROTOCOL \
 && dummy="$(od -An -N48 -tx1 /dev/urandom | tr -d ' \n')" \
 && JWT_SECRET="$dummy" MFA_ENCRYPTION_KEY="$dummy" WEBHOOK_ENCRYPTION_KEY="$dummy" FLYWAY_ENABLED=false \
    /opt/java/bin/java -XX:AOTCacheOutput=app.aot -Dspring.context.exit=onRefresh \
      -Dspring.jpa.hibernate.ddl-auto=none -Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false \
      -Dspring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect -jar app.jar

# --- Runtime stage: distroless (no shell, no package manager), non-root ---
# java-base has the C library and the few system libraries a JDK needs; the JRE comes from the stage above.
FROM gcr.io/distroless/java-base-debian13:nonroot@sha256:9fee44b53353491f3e2cf4ff8197132f9232ecc41f450026d6f1556ca66434e4
COPY --from=jre /jre /opt/java
# A numeric user lets Kubernetes verify runAsNonRoot (see deploy/kubernetes).
USER 10001:10001
WORKDIR /app

# Least frequently changing layers first, for better caching.
COPY --from=build /workspace/target/extracted/dependencies/ ./
COPY --from=build /workspace/target/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/target/extracted/application/ ./
COPY --from=aot /app/app.aot ./

# 8080: API. 8081: Actuator with SPRING_PROFILES_ACTIVE=prod (keep it internal).
# No HEALTHCHECK: the image has no shell or HTTP client; Kubernetes uses the probes in deploy/kubernetes.
EXPOSE 8080 8081
# MaxRAMPercentage: 40% stays free for memory outside the heap (metaspace, code, threads, buffers), about 330 MiB under
# load. With 75% of 768 MiB the kernel killed the container before the heap was full.
# ExitOnOutOfMemoryError: a JVM that ran out of heap is left half-broken, and liveness is served by the separate
# management port, so it might never be restarted. Exiting lets the orchestrator restart it.
ENTRYPOINT ["/opt/java/bin/java", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-XX:AOTCache=app.aot", "-jar", "app.jar"]
