---
title: File uploads
description: Let users upload, list, download and delete their own files, stored in Amazon S3 or an S3-compatible server.
---

Users keep their own files under `/api/v1/files`. The contents go to one bucket of Amazon S3 or an S3-compatible server,
the metadata to PostgreSQL. The feature is off until `FILES_ENABLED=true`; [ADR 20](../../adr/0020-file-uploads/) explains
the design.

## Try it locally

```bash
docker compose --profile files up -d s3   # SeaweedFS on http://localhost:8333, creates the bucket "files"
# in .env (the other S3_* values of .env.example match the container):
FILES_ENABLED=true
```

A `.env` created before this feature has no `S3_*` values; copy them from `.env.example`. Then, with an access token:

```bash
curl -H "Authorization: Bearer $TOKEN" -F file=@report.pdf http://localhost:8080/api/v1/files
curl -H "Authorization: Bearer $TOKEN" -OJ http://localhost:8080/api/v1/files/1/content
```

## Rules

- **Types:** PNG, JPEG, GIF, WebP and PDF, recognized by their first bytes. The name and `Content-Type` the client sends
  are not trusted. Add a constant to `FileType` for another type.
- **Limits:** `FILES_MAX_SIZE` (10 MB) per file and `FILES_MAX_PER_USER` (100) files. Tomcat stops reading an upload that
  is too large, and may close the connection before the client has read the `413`; check the size in the client too.
- **Access:** only the owner. Everyone else, administrators included, gets `404`.
- **Downloads** are always an `application/octet-stream` attachment, so a browser never renders an uploaded file on the
  API's origin. To show an image, fetch it and use a `Blob` with the `contentType` of the metadata.
- **Export:** the personal data export lists the files; their contents are downloaded one by one.
- **Not included:** malware scanning, image resizing, sharing, and uploads that resume.

## Deletion

Deleting a file, or the account it belongs to, removes the row at once. A database trigger puts the object's key in
`file_deletions`, and `FileCleanup` removes the object within about a minute. If the storage is down, the key stays queued
and is tried again every ten minutes. An upload that fails halfway is removed after an hour. `Could not remove
stored object` in the log means a removal failed.

While `FILES_ENABLED=false` nothing is removed from the storage. Before turning the feature off for good, delete the
remaining objects yourself, including those of accounts deleted meanwhile.

## Production

- The bucket must exist and must not be public. On Amazon S3, leave `S3_ENDPOINT` empty, set `S3_REGION`, keep *Block Public
  Access* on, and give the key only `s3:PutObject`, `s3:GetObject` and `s3:DeleteObject` on `arn:aws:s3:::<bucket>/*`.
- In Kubernetes, put `S3_ACCESS_KEY` and `S3_SECRET_KEY` in the `app-secrets` Secret. The NetworkPolicy lets the pods
  reach port 443 anywhere; add the port of a server that uses another one.
- Uploads wait in `/tmp` until they are stored. Its 256 MiB in `deployment.yaml` hold about 25 uploads of 10 MB per pod at once;
  raise `sizeLimit` with `FILES_MAX_SIZE`. Also raise the ingress limit (`nginx.ingress.kubernetes.io/proxy-body-size`).
- Bucket versioning keeps deleted objects. Add a lifecycle rule that expires old versions, or a deleted account's files stay.
- Back up the bucket along with the database: a restored row whose object is gone answers `503` on download.
