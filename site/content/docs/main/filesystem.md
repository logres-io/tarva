---
title: File Storage
lead: Store and stream files across Memory, Local (with path-traversal protection), and S3-compatible object storage.
---

## Storage Disks

Every disk enforces strict path normalization and rejects `..` traversal attempts automatically. In Java, `S3Disk` ships with a built-in zero-dependency AWS SigV4 signer (no AWS SDK bloat).

:::tabs
```java Java 27
Storage.disk("s3").put("invoices/2026/inv-42.pdf", pdfBytes);
byte[] bytes = Storage.disk("s3").get("invoices/2026/inv-42.pdf");
String signed = Storage.disk("s3").temporaryUrl("invoices/2026/inv-42.pdf", Duration.ofMinutes(15));
```
```ts TypeScript
const disk = new LocalDisk("./storage/app");
await disk.put("invoices/2026/inv-42.pdf", pdfBytes);
const bytes = await disk.get("invoices/2026/inv-42.pdf");
```
:::

## Testing with `MemoryDisk`

Use `MemoryDisk` (`Storage.fake()` in Java) to test uploads and exports with zero filesystem side effects.
