package io.belac.larajava.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Cipher;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.httpclient.HttpFake;
import io.belac.larajava.testing.MutableClock;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StorageTest {

  @TempDir
  Path tempDir;

  @Test
  void localDiskSupportsCrudStreamingDirectoriesVisibilitySignedTemporaryUrlsAndBlocksTraversal()
      throws Exception {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    String key = Encrypter.generateKey(Cipher.AES_256_GCM);
    Application app = Application.configure(Env.of(Map.of(
            "APP_KEY", key,
            "APP_CIPHER", "AES-256-GCM",
            "FILESYSTEM_DISK", "local",
            "FILESYSTEM_LOCAL_ROOT", tempDir.resolve("disk").toString(),
            "FILESYSTEM_LOCAL_URL", "https://cdn.acme.test/storage")))
        .withClock(clock)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .build();

    try (app) {
      app.run(() -> {
        Storage.putString("docs/hello.txt", "hello world");
        assertThat(Storage.exists("docs/hello.txt")).isTrue();
        assertThat(Storage.missing("docs/missing.txt")).isTrue();
        assertThat(Storage.getString("docs/hello.txt")).isEqualTo("hello world");
        assertThat(Storage.size("docs/hello.txt")).isEqualTo(11L);
        assertThat(Storage.mimeType("docs/hello.txt")).startsWith("text/plain");
        assertThat(Storage.visibility("docs/hello.txt")).isEqualTo(Visibility.PRIVATE);

        Storage.setVisibility("docs/hello.txt", Visibility.PUBLIC);
        assertThat(Storage.visibility("docs/hello.txt")).isEqualTo(Visibility.PUBLIC);

        // Stream write & read
        byte[] streamed = "streamed-bytes".getBytes(StandardCharsets.UTF_8);
        Storage.putStream("docs/sub/bin.dat", new ByteArrayInputStream(streamed), streamed.length);
        try (var in = Storage.readStream("docs/sub/bin.dat")) {
          assertThat(in.readAllBytes()).isEqualTo(streamed);
        } catch (Exception e) {
          throw new AssertionError(e);
        }

        // Copy, move, directory listings
        Storage.copy("docs/hello.txt", "docs/copy.txt");
        Storage.move("docs/copy.txt", "archive/moved.txt");
        assertThat(Storage.exists("docs/copy.txt")).isFalse();
        assertThat(Storage.getString("archive/moved.txt")).isEqualTo("hello world");
        assertThat(Storage.files("docs")).containsExactly("docs/hello.txt");
        assertThat(Storage.allFiles("docs")).containsExactly("docs/hello.txt", "docs/sub/bin.dat");
        assertThat(Storage.directories("docs")).containsExactly("docs/sub");
        assertThat(Storage.allDirectories("")).containsExactly("archive", "docs", "docs/sub");

        // Public URL and HMAC-signed temporary URL verification + expiration
        assertThat(Storage.url("docs/hello.txt")).isEqualTo("https://cdn.acme.test/storage/docs/hello.txt");
        String tempUrl = Storage.temporaryUrl("docs/hello.txt", Duration.ofMinutes(5));
        URI parsed = URI.create(tempUrl);
        String query = parsed.getRawQuery();
        long expires = Long.parseLong(param(query, "expires"));
        String sig = param(query, "signature");
        assertThat(LocalDisk.hasValidTemporaryUrl("docs/hello.txt", "GET", expires, sig, clock.instant()))
            .isTrue();
        assertThat(LocalDisk.hasValidTemporaryUrl("docs/other.txt", "GET", expires, sig, clock.instant()))
            .isFalse();
        clock.advance(Duration.ofMinutes(6));
        assertThat(LocalDisk.hasValidTemporaryUrl("docs/hello.txt", "GET", expires, sig, clock.instant()))
            .isFalse();

        // Traversal rejected
        assertThatThrownBy(() -> Storage.get("../secret.txt"))
            .isInstanceOf(StorageException.class)
            .hasMessageContaining("traversal");

        // Delete & deleteDirectory
        assertThat(Storage.delete("archive/moved.txt")).isTrue();
        Storage.deleteDirectory("docs");
        assertThat(Storage.allFiles("docs")).isEmpty();
      });
    }
  }

  @Test
  void s3DiskSignsRequestsParsesListXmlAndGeneratesSigV4PresignedUrls() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
    Application app = Application.configure(Env.of(Map.of(
            "FILESYSTEM_DISK", "s3",
            "AWS_ACCESS_KEY_ID", "AKIA_S3",
            "AWS_SECRET_ACCESS_KEY", "SECRET_S3",
            "AWS_REGION", "us-east-1",
            "AWS_BUCKET", "acme-uploads",
            "AWS_URL", "https://files.acme.test")))
        .withClock(clock)
        .build();

    try (app) {
      HttpFake http = HttpFake.on(app);
      http.respond("https://acme-uploads.s3.us-east-1.amazonaws.com/avatars/1.png", HttpFake.callback(req ->
          switch (req.method()) {
            case PUT -> HttpFake.status(200);
            case GET -> HttpFake.text("PNG-BYTES");
            case HEAD -> HttpFake.status(200)
                .withHeader("Content-Length", "9")
                .withHeader("Content-Type", "image/png")
                .withHeader("Last-Modified", "Sat, 12 Dec 2026 10:00:00 GMT");
            case DELETE -> HttpFake.status(204);
            default -> HttpFake.status(405);
          }));
      http.respond(
          "https://acme-uploads.s3.us-east-1.amazonaws.com/?list-type=2*",
          HttpFake.text(
              """
              <ListBucketResult>
                <IsTruncated>false</IsTruncated>
                <Contents><Key>avatars/1.png</Key></Contents>
                <Contents><Key>avatars/2.png</Key></Contents>
                <CommonPrefixes><Prefix>avatars/thumbs/</Prefix></CommonPrefixes>
              </ListBucketResult>
              """));

      app.run(() -> {
        Storage.put("avatars/1.png", "PNG-BYTES".getBytes(StandardCharsets.UTF_8), Visibility.PUBLIC);
        assertThat(Storage.exists("avatars/1.png")).isTrue();
        assertThat(Storage.getString("avatars/1.png")).isEqualTo("PNG-BYTES");
        FileMetadata meta = Storage.metadata("avatars/1.png");
        assertThat(meta.size()).isEqualTo(9L);
        assertThat(meta.contentType()).isEqualTo("image/png");
        assertThat(Storage.files("avatars")).containsExactly("avatars/1.png", "avatars/2.png");
        assertThat(Storage.directories("avatars")).containsExactly("avatars/thumbs");
        assertThat(Storage.delete("avatars/1.png")).isTrue();

        assertThat(Storage.url("avatars/1.png")).isEqualTo("https://files.acme.test/avatars/1.png");
        String tempGet = Storage.temporaryUrl("avatars/1.png", Duration.ofMinutes(15));
        assertThat(tempGet)
            .startsWith("https://acme-uploads.s3.us-east-1.amazonaws.com/avatars/1.png?")
            .contains("X-Amz-Algorithm=AWS4-HMAC-SHA256")
            .contains("X-Amz-Expires=900")
            .contains("X-Amz-Signature=");

        String tempPut = Storage.temporaryUploadUrl("avatars/new.png", Duration.ofMinutes(5), "image/png");
        assertThat(tempPut)
            .contains("X-Amz-SignedHeaders=content-type%3Bhost")
            .contains("X-Amz-Expires=300")
            .contains("X-Amz-Signature=");
      });

      // Verify PUT request carried SigV4 auth and public-read ACL
      var putReq = http.recorded().getFirst().request();
      assertThat(putReq.headers().get("Authorization"))
          .startsWith("AWS4-HMAC-SHA256 Credential=AKIA_S3/20261212/us-east-1/s3/aws4_request");
      assertThat(putReq.headers().get("x-amz-acl")).isEqualTo("public-read");
    }
  }

  @Test
  void storageFakeIsolatesDiskAndRestoresOnClose() {
    Application app = Application.configure(Env.of(Map.of(
            "FILESYSTEM_DISK", "local",
            "FILESYSTEM_LOCAL_ROOT", tempDir.resolve("real").toString())))
        .build();

    try (app) {
      try (StorageFake fake = StorageFake.on(app)) {
        fake.assertDirectoryEmpty("uploads");
        app.run(() -> {
          Storage.putString("uploads/a.txt", "alpha");
          Storage.putString("uploads/b.txt", "beta");
        });
        fake.assertExists("uploads/a.txt");
        fake.assertMissing("uploads/c.txt");
        fake.assertCount("uploads", 2);
      }

      // Original local disk was never touched
      app.run(() -> assertThat(Storage.exists("uploads/a.txt")).isFalse());
    }
  }

  private static String param(String query, String name) {
    for (String pair : query.split("&")) {
      int eq = pair.indexOf('=');
      if (eq > 0 && pair.substring(0, eq).equals(name)) {
        return pair.substring(eq + 1);
      }
    }
    throw new AssertionError("missing query param: " + name);
  }
}
