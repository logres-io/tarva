# Design: File Storage (phase 8b)

Reference: Laravel Go (`go.laravel.com/filesystem`), Laravel Rust (`laravel::storage`), and Laravel
PHP (`Illuminate\Filesystem`).

All house rules apply: Java 27 no preview; one top-level type per file, no nested/inner/local/anonymous
classes; `@NullMarked`; `@ValueBased` records; `ScopedValue`; injected `InstantSource`; virtual
threads via `Http` and blocking file I/O; SLF4J structured key-value logging (never logging file
contents or credentials); no `ThreadLocal`; no mocks.

## Configuration

| Variable | Config Key | Default | Notes |
|---|---|---|---|
| `FILESYSTEM_DISK` | `filesystem.disk` | `local` | Default disk (`local`, `memory`, `s3`, …) |
| `FILESYSTEM_LOCAL_ROOT` | `filesystem.local.root` | `storage/app` | Local disk root directory |
| `FILESYSTEM_LOCAL_URL` | `filesystem.local.url` | `/storage` | Base URL prefix for `local` disk |
| `AWS_BUCKET` | `aws.bucket` | `""` | S3 bucket name |
| `AWS_REGION` | `aws.region` | `us-east-1` | S3 region |
| `AWS_ENDPOINT` | `aws.endpoint` | `""` | Custom S3 endpoint (R2, MinIO, Spaces) |
| `AWS_URL` | `aws.url` | `""` | Custom public/CDN URL prefix |
| `AWS_USE_PATH_STYLE_ENDPOINT` | `aws.use_path_style_endpoint` | `false` | Force path-style S3 URLs |

## Core (`larajava-core`, package `io.belac.larajava.storage`)

- `Visibility` enum: `PUBLIC`, `PRIVATE`.
- `FileMetadata` (`@ValueBased` record): `path`, `size`, `lastModified`, `contentType`, `visibility`.
- `StorageException` and `StorageFileNotFoundException`.
- `StoragePath`: normalizes paths and rejects `..` traversal attempts.
- `StorageDisk` interface:
  - `put` / `putString` / `putStream`, `get` / `getOrFail` / `getString` / `readStream`
  - `exists` / `missing`, `delete(String)` / `delete(List<String>)`, `copy`, `move`
  - `size`, `lastModified`, `mimeType`, `metadata`, `visibility`, `setVisibility`
  - `files`, `allFiles`, `directories`, `allDirectories`, `makeDirectory`, `deleteDirectory`
  - `url`, `temporaryUrl(path, lifetime)`, `temporaryUploadUrl(path, lifetime, contentType)`
- Built-in disks:
  1. **`MemoryDisk`** (`"memory"`): thread-safe in-memory disk with `InstantSource`, visibility,
     directories, copy/move, streaming, and URL / signed temporary URL generation.
  2. **`LocalDisk`** (`"local"`): real filesystem disk rooted safely within `root` (path traversal
     blocked), atomic write via temp file + move, visibility permissions, `url`, and HMAC-signed
     `temporaryUrl` (verifiable via `LocalDisk.hasValidTemporaryUrl`).
  3. **`S3Disk`** (`"s3"`): S3-compatible disk using Larajava's `Http` client + `AwsSigV4` (`PUT`,
     `GET`, `HEAD`, `DELETE`, `PUT` copy, `ListObjectsV2` XML parsing, `public-read`/`private` ACLs,
     SigV4 presigned `temporaryUrl` and `temporaryUploadUrl`).
- `StorageManager` (`ServiceKey<StorageManager> KEY`, auto-booted in `ApplicationBuilder`) &
  `Storage` static facade.
- `StorageFake` (`AutoCloseable`): replaces a named (or default) disk with an isolated `MemoryDisk`,
  restoring the original disk on `close()`, with `assertExists`, `assertMissing`,
  `assertDirectoryEmpty`, `assertCount`.
