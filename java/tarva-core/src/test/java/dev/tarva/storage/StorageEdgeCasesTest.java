package dev.tarva.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.http.Method;
import dev.tarva.httpclient.HttpFake;
import dev.tarva.testing.MutableClock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class StorageEdgeCasesTest {

  @TempDir
  Path tempDir;

  @Test
  void s3DiskPaginatesMultiPageListObjectsV2WithContinuationToken() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Application app = Application.configure(Env.of(Map.of(
            "FILESYSTEM_DISK", "s3",
            "AWS_ACCESS_KEY_ID", "AKIA_PAGE",
            "AWS_SECRET_ACCESS_KEY", "SECRET_PAGE",
            "AWS_REGION", "us-east-1",
            "AWS_BUCKET", "paged-bucket")))
        .withClock(clock)
        .build();

    try (app) {
      HttpFake http = HttpFake.on(app);
      http.respond(
          "https://paged-bucket.s3.us-east-1.amazonaws.com/?list-type=2*",
          HttpFake.callback(req -> {
            if (req.url().contains("continuation-token=tok-page-2")) {
              return HttpFake.text(
                  """
                  <ListBucketResult>
                    <IsTruncated>false</IsTruncated>
                    <Contents><Key>logs/c.txt</Key></Contents>
                    <Contents><Key>logs/d.txt</Key></Contents>
                  </ListBucketResult>
                  """);
            }
            return HttpFake.text(
                """
                <ListBucketResult>
                  <IsTruncated>true</IsTruncated>
                  <NextContinuationToken>tok-page-2</NextContinuationToken>
                  <Contents><Key>logs/b.txt</Key></Contents>
                  <Contents><Key>logs/a.txt</Key></Contents>
                </ListBucketResult>
                """);
          }));

      app.run(() -> {
        assertThat(Storage.allFiles("logs"))
            .containsExactly("logs/a.txt", "logs/b.txt", "logs/c.txt", "logs/d.txt");
      });

      assertThat(http.recorded()).hasSize(2);
      assertThat(http.recorded().get(0).request().url()).doesNotContain("continuation-token=");
      assertThat(http.recorded().get(1).request().url()).contains("continuation-token=tok-page-2");
    }
  }

  @Test
  void s3DiskMaps404ToStorageFileNotFoundAndSupportsCopyMoveAndPathStyleEndpoints() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Application app = Application.configure(Env.of(Map.of(
            "FILESYSTEM_DISK", "s3",
            "AWS_ACCESS_KEY_ID", "MINIO_KEY",
            "AWS_SECRET_ACCESS_KEY", "MINIO_SECRET",
            "AWS_REGION", "auto",
            "AWS_BUCKET", "media-bucket",
            "AWS_ENDPOINT", "http://minio.local:9000",
            "AWS_USE_PATH_STYLE_ENDPOINT", "true")))
        .withClock(clock)
        .build();

    try (app) {
      HttpFake http = HttpFake.on(app);
      http.respond("http://minio.local:9000/media-bucket/missing.txt*", HttpFake.status(404));
      http.respond("http://minio.local:9000/media-bucket/copy-dst.txt", HttpFake.status(200));
      http.respond("http://minio.local:9000/media-bucket/move-dst.txt", HttpFake.status(200));
      http.respond("http://minio.local:9000/media-bucket/src.txt", HttpFake.callback(req ->
          req.method() == Method.DELETE ? HttpFake.status(204) : HttpFake.text("hello")));

      app.run(() -> {
        // Path-style URL for MinIO / R2
        assertThat(Storage.url("dir/photo.jpg"))
            .isEqualTo("http://minio.local:9000/media-bucket/dir/photo.jpg");

        // S3 404 behaviors
        assertThat(Storage.get("missing.txt")).isNull();
        assertThat(Storage.exists("missing.txt")).isFalse();
        assertThat(Storage.delete("missing.txt")).isFalse();
        assertThatThrownBy(() -> Storage.getOrFail("missing.txt"))
            .isInstanceOf(StorageFileNotFoundException.class);
        assertThatThrownBy(() -> Storage.readStream("missing.txt"))
            .isInstanceOf(StorageFileNotFoundException.class);
        assertThatThrownBy(() -> Storage.metadata("missing.txt"))
            .isInstanceOf(StorageFileNotFoundException.class);
        assertThatThrownBy(() -> Storage.setVisibility("missing.txt", Visibility.PUBLIC))
            .isInstanceOf(StorageFileNotFoundException.class);

        // S3 copy sends PUT with x-amz-copy-source header
        Storage.copy("src.txt", "copy-dst.txt");

        // S3 move sends PUT (copy) followed by DELETE on source
        Storage.move("src.txt", "move-dst.txt");
      });

      var copyReq = http.recorded().stream()
          .map(e -> e.request())
          .filter(r -> r.url().equals("http://minio.local:9000/media-bucket/copy-dst.txt"))
          .findFirst()
          .orElseThrow();
      assertThat(copyReq.method()).isEqualTo(Method.PUT);
      assertThat(copyReq.headers().get("x-amz-copy-source")).isEqualTo("/media-bucket/src.txt");

      var movePut = http.recorded().stream()
          .map(e -> e.request())
          .filter(r -> r.url().equals("http://minio.local:9000/media-bucket/move-dst.txt"))
          .findFirst()
          .orElseThrow();
      assertThat(movePut.method()).isEqualTo(Method.PUT);
      assertThat(movePut.headers().get("x-amz-copy-source")).isEqualTo("/media-bucket/src.txt");

      var moveDelete = http.recorded().stream()
          .map(e -> e.request())
          .filter(r -> r.url().equals("http://minio.local:9000/media-bucket/src.txt")
              && r.method() == Method.DELETE)
          .findFirst()
          .orElseThrow();
      assertThat(moveDelete.method()).isEqualTo(Method.DELETE);
    }
  }

  @Test
  void localDiskPreventsPathTraversalSymlinkEscapeAndThrowsOnGetOrFailMissing() throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Path storageRoot = tempDir.resolve("storage-root");
    Path outsideDir = tempDir.resolve("outside-secret");
    Files.createDirectories(storageRoot);
    Files.createDirectories(outsideDir);
    Path outsideSecret = outsideDir.resolve("secret.txt");
    Files.writeString(outsideSecret, "TOP-SECRET");

    // Create symlinks inside storageRoot pointing outside
    Files.createSymbolicLink(storageRoot.resolve("file-escape.txt"), outsideSecret);
    Files.createSymbolicLink(storageRoot.resolve("dir-escape"), outsideDir);
    Files.createSymbolicLink(
        storageRoot.resolve("dangling-escape.txt"), outsideDir.resolve("new-file.txt"));

    LocalDisk disk = new LocalDisk(storageRoot, "https://cdn.test/files", clock);

    // 1. Missing file throws StorageFileNotFoundException on getOrFail / readStream / metadata / copy
    assertThat(disk.get("nope.txt")).isNull();
    assertThatThrownBy(() -> disk.getOrFail("nope.txt"))
        .isInstanceOf(StorageFileNotFoundException.class);
    assertThatThrownBy(() -> disk.readStream("nope.txt"))
        .isInstanceOf(StorageFileNotFoundException.class);
    assertThatThrownBy(() -> disk.metadata("nope.txt"))
        .isInstanceOf(StorageFileNotFoundException.class);
    assertThatThrownBy(() -> disk.copy("nope.txt", "dst.txt"))
        .isInstanceOf(StorageFileNotFoundException.class);

    // 2. Lexical traversal, backslash traversal, null bytes, and empty paths rejected
    assertThatThrownBy(() -> disk.get("../outside-secret/secret.txt"))
        .isInstanceOf(StorageException.class);
    assertThatThrownBy(() -> disk.get("sub/../../outside-secret/secret.txt"))
        .isInstanceOf(StorageException.class);
    assertThatThrownBy(() -> disk.get("sub\\..\\..\\outside-secret\\secret.txt"))
        .isInstanceOf(StorageException.class);
    assertThatThrownBy(() -> disk.get("docs/bad\0name.txt"))
        .isInstanceOf(StorageException.class);
    assertThatThrownBy(() -> disk.get(""))
        .isInstanceOf(StorageException.class);

    // 3. Symlink file escape blocked
    assertThatThrownBy(() -> disk.get("file-escape.txt"))
        .isInstanceOf(StorageException.class)
        .hasMessageContaining("symlink");
    assertThatThrownBy(() -> disk.getOrFail("file-escape.txt"))
        .isInstanceOf(StorageException.class);
    assertThatThrownBy(() -> disk.exists("file-escape.txt"))
        .isInstanceOf(StorageException.class);
    assertThatThrownBy(() -> disk.delete("file-escape.txt"))
        .isInstanceOf(StorageException.class);

    // 4. Symlink directory escape blocked on both reads and writes
    assertThatThrownBy(() -> disk.get("dir-escape/secret.txt"))
        .isInstanceOf(StorageException.class)
        .hasMessageContaining("escapes storage root");
    assertThatThrownBy(
            () -> disk.put("dir-escape/pwned.txt", "evil".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(StorageException.class)
        .hasMessageContaining("escapes storage root");
    assertThat(Files.exists(outsideDir.resolve("pwned.txt"))).isFalse();

    // 5. Dangling symlink pointing outside root blocked on write
    assertThatThrownBy(
            () -> disk.put("dangling-escape.txt", "evil".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(StorageException.class)
        .hasMessageContaining("symlink");
    assertThat(Files.exists(outsideDir.resolve("new-file.txt"))).isFalse();

    // 6. Normal file inside root still works cleanly
    disk.putString("safe/ok.txt", "inside");
    assertThat(new String(disk.getOrFail("safe/ok.txt"), StandardCharsets.UTF_8))
        .isEqualTo("inside");
  }
}
