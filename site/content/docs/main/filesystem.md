---
title: File Storage
lead: Store and stream files across Memory, Local (with path-traversal protection), and S3-compatible object storage.
---

## Storage Disks

Every disk enforces strict path normalization and rejects `..` traversal attempts automatically. Both Tarva Java and `@tarva/async` ship a zero-dependency `S3Disk` backed by a pure AWS SigV4 signer (compatible with AWS S3, Cloudflare R2, MinIO, and DigitalOcean Spaces — no AWS SDK required).

:::tabs
```java Java 27
Storage.disk("s3").put("invoices/2026/inv-42.pdf", pdfBytes);
byte[] bytes = Storage.disk("s3").get("invoices/2026/inv-42.pdf");
String signed = Storage.disk("s3").temporaryUrl("invoices/2026/inv-42.pdf", Duration.ofMinutes(15));
```
```ts TypeScript
import { LocalDisk, S3Disk } from "@tarva/async";

const local = new LocalDisk("./storage/app");
await local.put("invoices/2026/inv-42.pdf", pdfBytes);
const bytes = await local.get("invoices/2026/inv-42.pdf");

const s3 = new S3Disk({
  bucket: "acme-uploads",
  region: "us-east-1",
  credentials: { accessKeyId, secretAccessKey },
  endpoint: process.env.S3_ENDPOINT, // optional (R2 / MinIO)
});
await s3.put("invoices/2026/inv-42.pdf", pdfBytes, "application/pdf");
const signed = s3.temporaryUrl("invoices/2026/inv-42.pdf", 900);
const uploadUrl = s3.temporaryUploadUrl("invoices/2026/inv-43.pdf", 900);
```
:::

`@tarva/async` also exports the lower-level `signAwsRequest(...)` and `presignAwsUrl(...)` SigV4 helpers for signing custom AWS requests directly.

## Testing with `StorageFake` & `MemoryDisk`

Test uploads and exports with zero filesystem or network side effects:

:::tabs
```java Java 27
try (var fake = StorageFake.on(app, "s3")) {
    Storage.disk("s3").put("invoices/inv-42.pdf", pdfBytes);
    fake.assertExists("invoices/inv-42.pdf");
    fake.assertCount("invoices", 1);
}
```
```ts TypeScript
import { MemoryDisk } from "@tarva/async";

const disk = new MemoryDisk();
await disk.put("invoices/inv-42.pdf", pdfBytes);
const exists = await disk.exists("invoices/inv-42.pdf"); // true
```
:::
