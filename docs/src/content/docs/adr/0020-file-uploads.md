---
title: 'ADR 20: File uploads'
description: Why files are streamed through the application into S3-compatible storage, and how stored objects are never forgotten.
---

**Status:** accepted

## Context

Most applications sooner or later store files of their users: avatars, invoices, attachments. Files do not belong in
PostgreSQL (backups, memory) nor on a pod's disk (several replicas, read-only filesystem). S3 is the common protocol, offered
by every large cloud and by servers one can host. Uploads are also a classic way in: scripts disguised as images,
files that fill the storage, and objects nobody deletes when their owner leaves.

## Decision

**Streamed through the application, not presigned URLs.** With presigned URLs the browser talks to the bucket, which
needs a public endpoint, its own CORS rules, a second request to confirm the upload, a check of what was really stored,
and a cleanup of uploads never confirmed. Streaming needs none of it: size, type, owner and rate limit are checked where
every other rule is, and the bucket stays private. The price is that the bytes pass through the pods.

**Type from the contents, download as an attachment.** `FileType` compares the first bytes with four signatures. Such a
check does not stop a file that is valid in two formats, so downloads are always `application/octet-stream` attachments with
`nosniff`.

**A queue in the database for removals.** PostgreSQL and S3 share no transaction. A trigger on `stored_files` writes the
key of every deleted row to `file_deletions`, also when `ON DELETE CASCADE` removes the files of a deleted user, in the same
transaction. `FileCleanup` works the queue off every minute and drops a key only when the storage confirmed. An upload
queues its own key first, due in an hour, and takes it off when its row is saved, so a crash in between leaves nothing
behind. Removing an object twice is harmless, so every instance runs the job without a lock
([ADR 18](../0018-multi-instance-scheduling/)).

**AWS SDK with the JDK's HTTP client.** The S3 client of the AWS SDK for Java, without its Netty and Apache clients. Only the
checksums S3 requires are sent, since several compatible servers refuse the optional ones.

**SeaweedFS for development and tests.** The MinIO repository is archived. SeaweedFS is Apache-2.0, released
regularly, and creates its bucket from an environment variable. The application uses only put, get and delete, so any
other server does as well.

**Off by default.** It needs a bucket and credentials, which existing deployments do not have.

## Consequences

- A pod carries every byte. For large files or many downloads, move to presigned URLs; the table and the removal queue
  stay as they are.
- Credentials are a static key. Workload identity (IRSA and similar) needs another credentials provider in `FileStorage`.
- Contents are not scanned for malware.
- With the feature off, removals wait in the queue.
