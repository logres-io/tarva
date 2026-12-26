---
title: File Storage
lead: Store, stream, manage, and presign files across LocalDisk, MemoryDisk, and zero-dependency S3Disk (AWS S3, Cloudflare R2, MinIO) with built-in path-traversal protection and test fakes.
---

## Storage Disks & Configuration

Tarva provides a unified `StorageDisk` abstraction across three built-in backends in both Java 27 and TypeScript:

- **`LocalDisk`**: Stores files on the host filesystem using atomic writes (same-directory temp file + rename in TypeScript) and strict path normalization that rejects NUL bytes and `..` traversal attempts.
- **`MemoryDisk`**: In-memory disk with identical path-normalization semantics for fast unit tests and ephemeral workspaces.
- **`S3Disk`**: Pure-Java / pure-TypeScript S3-compatible object store backed by Tarva's zero-dependency **AWS SigV4** signer (`AwsSigV4` / `signAwsRequest` + `presignAwsUrl`). Works with AWS S3, Cloudflare R2, MinIO, and DigitalOcean Spaces without pulling in the AWS SDK.

:::tabs
```java Java 27
import dev.tarva.foundation.Application;
import dev.tarva.storage.LocalDisk;
import dev.tarva.storage.S3Config;
import dev.tarva.storage.S3Disk;
import dev.tarva.storage.StorageManager;
import java.nio.file.Path;

// Default boot registers "local" (FILESYSTEM_LOCAL_ROOT, default "storage/app"),
// "memory", and auto-registers "s3" when AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY,
// AWS_DEFAULT_REGION, and AWS_BUCKET are present (plus optional AWS_ENDPOINT,
// AWS_URL, AWS_USE_PATH_STYLE_ENDPOINT). Default disk: FILESYSTEM_DISK (default "local").
Application app = Application.configure(env)
    .withServices(StorageManager.KEY, ctx -> {
        StorageManager manager = StorageManager.boot(ctx);
        // Register additional named disks:
        manager.register("exports", new LocalDisk("exports", Path.of("storage/exports"), "/exports", ctx.clock()));
        return manager;
    })
    .build();
```
```ts TypeScript
import { LocalDisk, MemoryDisk, S3Disk, StorageManager } from "@tarvajs/async";

// Local filesystem disk (atomic writes, traversal protection, visibility & signed temporaryUrl):
const local = new LocalDisk("./storage/app", {
  baseUrl: "/storage",
  signingSecret: process.env.APP_KEY,
});

// S3 / Cloudflare R2 / MinIO disk (pathStyle defaults to true when endpoint is set):
const s3 = new S3Disk({
  bucket: process.env.AWS_BUCKET!,
  region: process.env.AWS_REGION ?? "us-east-1",
  credentials: {
    accessKeyId: process.env.AWS_ACCESS_KEY_ID!,
    secretAccessKey: process.env.AWS_SECRET_ACCESS_KEY!,
    sessionToken: process.env.AWS_SESSION_TOKEN, // optional
  },
  endpoint: process.env.S3_ENDPOINT, // e.g. https://<account>.r2.cloudflarestorage.com
  prefix: "uploads",                   // optional key prefix
});

// Multi-disk StorageManager registry:
const storage = new StorageManager(local, "local")
  .register("s3", s3)
  .register("memory", new MemoryDisk());
```
:::

## Reading, Writing & Managing Files

Use the `Storage` static facade (default disk) or `Storage.disk("s3")` in Java, and any `StorageDisk` instance directly in TypeScript.

:::tabs
```java Java 27
import dev.tarva.storage.FileMetadata;
import dev.tarva.storage.Storage;
import dev.tarva.storage.StorageDisk;
import dev.tarva.storage.Visibility;
import java.util.List;

StorageDisk s3 = Storage.disk("s3");

// Write bytes or UTF-8 text (optional Visibility.PUBLIC / Visibility.PRIVATE)
s3.put("invoices/2026/inv-42.pdf", pdfBytes);
s3.put("avatars/42.png", pngBytes, Visibility.PUBLIC);
s3.putString("reports/summary.txt", "Revenue: $12,400");

// Read bytes, text, or throw StorageFileNotFoundException if missing
byte[] bytes = s3.get("invoices/2026/inv-42.pdf");       // null if missing
byte[] required = s3.getOrFail("invoices/2026/inv-42.pdf");
String text = s3.getString("reports/summary.txt");

// Existence & metadata
boolean exists = s3.exists("invoices/2026/inv-42.pdf");
boolean missing = s3.missing("invoices/2026/inv-99.pdf");
long size = s3.size("invoices/2026/inv-42.pdf");
String mime = s3.mimeType("invoices/2026/inv-42.pdf");
FileMetadata meta = s3.metadata("invoices/2026/inv-42.pdf"); // size, lastModified, contentType, visibility

// Visibility, copy, move, delete (single or batch)
s3.setVisibility("avatars/42.png", Visibility.PRIVATE);
s3.copy("invoices/2026/inv-42.pdf", "archive/inv-42.pdf");
s3.move("reports/summary.txt", "reports/2026/summary.txt");
s3.delete("archive/inv-42.pdf");
long removedCount = s3.delete(List.of("tmp/a.txt", "tmp/b.txt"));
```
```ts TypeScript
// Write bytes or UTF-8 string (S3Disk accepts an optional 3rd contentType arg)
await s3.put("invoices/2026/inv-42.pdf", pdfBytes, "application/pdf");
await local.put("reports/summary.txt", "Revenue: $12,400");

// Read bytes or UTF-8 text (undefined if missing)
const bytes = await s3.get("invoices/2026/inv-42.pdf");
const text = await local.getText("reports/summary.txt");

// Existence, size, and S3 object metadata
const exists = await s3.exists("invoices/2026/inv-42.pdf");
const byteLength = await s3.size("invoices/2026/inv-42.pdf");
const meta = await s3.metadata("invoices/2026/inv-42.pdf"); // { size, contentType, etag, lastModified }

// Copy, move, delete
await s3.copy("invoices/2026/inv-42.pdf", "archive/inv-42.pdf");
await s3.move("reports/summary.txt", "reports/2026/summary.txt");
const deleted = await s3.delete("archive/inv-42.pdf");
```
:::

### Streams & Directories

Both Java and TypeScript support streaming reads and writes (`putStream(...)` / `readStream(...)`) to avoid buffering large uploads or downloads in memory, along with `visibility` / `setVisibility` and directory listing, creation, and recursive deletion helpers.

:::tabs
```java Java 27
import java.io.InputStream;
import java.util.List;

// Stream large files directly without loading full bytes into memory
try (InputStream in = Files.newInputStream(exportFile)) {
    Storage.disk("s3").putStream("exports/ledger.csv", in, Files.size(exportFile));
}

try (InputStream out = Storage.disk("s3").readStream("exports/ledger.csv")) {
    out.transferTo(responseStream);
}

// Directory operations (sorted ascending)
Storage.makeDirectory("exports/2026");
List<String> directFiles = Storage.files("exports");
List<String> recursiveFiles = Storage.allFiles("exports");
List<String> directDirs = Storage.directories("exports");
List<String> recursiveDirs = Storage.allDirectories("exports");
Storage.deleteDirectory("exports/tmp");
```
```ts TypeScript
// Stream large files directly without loading full bytes into memory:
await local.putStream("exports/ledger.csv", webReadableStream);
const stream = await local.readStream("exports/ledger.csv");

// Visibility & directory operations:
await local.setVisibility("avatars/42.png", "public");
await local.makeDirectory("exports/2026");
const files = await local.files("exports");
const dirs = await local.directories("exports");
const removed = await local.deleteDirectory("exports/tmp");
```
:::

On S3, `putStream` first copies the stream to a temporary file, because S3 needs the length and a hash before the data. One upload can be up to 5 GB, which is S3's limit for a single request.

`visibility(path)` on S3 reads the object's access control list, so the credentials need the `s3:GetObjectAcl` permission. It throws when the service has no such lists, as Cloudflare R2. In Java, `metadata(path)` reads the list too, but reports `PRIVATE` when it cannot. A copy made with `copy` or `move` is private, whatever the original was.

## Temporary Signed URLs & AWS SigV4

Generate short-lived, cryptographically signed download and direct-to-S3 upload URLs without proxying large payloads through your application servers:

:::tabs
```java Java 27
import dev.tarva.storage.Storage;
import java.time.Duration;

// Public URL (respects AWS_URL / filesystem.local.url)
String publicUrl = Storage.disk("s3").url("avatars/42.png");

// Time-limited presigned GET URL for private downloads
String downloadUrl = Storage.disk("s3")
    .temporaryUrl("invoices/2026/inv-42.pdf", Duration.ofMinutes(15));

// Time-limited presigned PUT URL for direct browser uploads
String uploadUrl = Storage.disk("s3")
    .temporaryUploadUrl("uploads/user-42/video.mp4", Duration.ofMinutes(10), "video/mp4");
```
```ts TypeScript
// Time-limited presigned GET URL (S3Disk or HMAC-signed LocalDisk):
const downloadUrl = s3.temporaryUrl("invoices/2026/inv-42.pdf", 900);
const localSignedUrl = local.temporaryUrl("invoices/2026/inv-42.pdf", 900);

// Time-limited presigned PUT URL for direct browser uploads:
const uploadUrl = s3.temporaryUploadUrl("uploads/user-42/video.mp4", 600);
```
:::

### Serving the Temporary URLs of a Local Disk

S3 answers its own temporary URLs. Those of a `LocalDisk` lead to your application, which has to check the signature and send the file:

:::tabs
```java Java 27
import dev.tarva.storage.TemporaryFiles;

Application app = Application.configure(env)
    .withServices(Encrypter.KEY, Encrypter::boot)
    .withMiddleware(m -> m.append(TemporaryFiles.of("local")))
    .build();
```
```ts TypeScript
import { TarvaResponse, type Middleware } from "@tarvajs/core";

const temporaryFiles: Middleware = async (req, next) => {
  if (!req.path.startsWith("/storage/") || !req.query("signature")) return next(req);
  const checked = local.verifyTemporaryUrl(`${req.path}?${req.rawQuery}`);
  if (!checked.valid || !checked.path) return TarvaResponse.text("Invalid signature.", 403);
  const file = await local.readStream(checked.path);
  if (!file) return TarvaResponse.text("Not found.", 404);
  return TarvaResponse.stream("application/octet-stream", async (out) => {
    for await (const part of file) await out.write(part);
  });
};
```
:::

`TemporaryFiles` in Java also saves what a browser sends with `PUT` to a `temporaryUploadUrl`. Add it to the global middleware and not to the `web` group, whose CSRF check refuses those uploads. An upload can be as large as the server's limit for a request body.

Both runtimes also expose the underlying pure SigV4 helpers directly (`dev.tarva.aws.AwsSigV4` in Java; `signAwsRequest(...)` and `presignAwsUrl(...)` from `@tarvajs/async` in TypeScript) for signing custom AWS API requests.

## Handling Uploaded Files

In both Java and TypeScript, `req.file(name)` returns an `UploadedFile` that sniffs MIME types from magic bytes (rather than trusting the client's `Content-Type` header) and stores directly onto a `StorageDisk`:

:::tabs
```java Java 27
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.http.UploadedFile;
import java.util.Map;

public Response uploadAvatar(Request req) {
    UploadedFile file = req.file("avatar");
    if (file == null || !file.isImage()) {
        throw ValidationException.withMessages("avatar", "Please upload a valid PNG, JPEG, or WebP image.");
    }

    // Store with a random collision-resistant hashName() on default disk or named disk:
    String path = file.store("avatars");                   // e.g. "avatars/a9f3...c1.png"
    String custom = file.storeAs("avatars", userId + ".png");
    String onS3 = file.storeOn("s3", "avatars");

    return Response.json(Map.of(
        "path", onS3,
        "mime", file.detectedMimeType(),
        "size", file.size()
    ));
}
```
```ts TypeScript
import { TarvaResponse, ValidationException, type TarvaRequest } from "@tarvajs/core";

export async function uploadAvatar(req: TarvaRequest) {
  const file = req.file("avatar");
  if (!file || !file.isImage()) {
    throw new ValidationException({ avatar: ["Please upload a valid PNG, JPEG, or WebP image."] });
  }

  // Store with a collision-resistant hashName() or explicit name:
  const savedPath = await file.store(storage.disk("s3"), "avatars");
  // const custom = await file.storeAs(storage.disk("s3"), "avatars", `${userId}.png`);

  return TarvaResponse.json({
    path: savedPath,
    mime: file.detectedMimeType(),
    size: file.size,
  });
}
```
:::

## Testing with `StorageFake` & `MemoryDisk`

Swap out `local` or `s3` disks with an isolated in-memory `StorageFake` to test uploads, exports, and cleanup with zero filesystem or network I/O. Both Java and TypeScript ship `UploadedFile.fake(...)` and `UploadedFile.fakeImage(...)` to generate valid synthetic multipart payloads (including real PNG/PDF magic bytes).

:::tabs
```java Java 27
import dev.tarva.http.UploadedFile;
import dev.tarva.storage.Storage;
import dev.tarva.storage.StorageFake;

try (StorageFake fake = StorageFake.on(app, "s3")) {
    UploadedFile avatar = UploadedFile.fakeImage("avatar", "profile.png");
    String savedPath = avatar.storeOn("s3", "avatars");

    fake.assertExists(savedPath);
    fake.assertMissing("avatars/other.png");
    fake.assertCount("avatars", 1);

    Storage.disk("s3").delete(savedPath);
    fake.assertDirectoryEmpty("avatars");
}
```
```ts TypeScript
import { StorageFake } from "@tarvajs/async";

const fake = new StorageFake();

await fake.put("invoices/inv-42.pdf", "pdf-content");
await fake.assertExists("invoices/inv-42.pdf", "pdf-content");
await fake.assertMissing("invoices/inv-99.pdf");
await fake.assertCount("invoices", 1);

await fake.delete("invoices/inv-42.pdf");
await fake.assertDirectoryEmpty("invoices");
fake.reset();
```
:::
