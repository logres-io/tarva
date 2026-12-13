package io.belac.larajava.http;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.storage.Storage;
import io.belac.larajava.storage.StorageFake;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.testing.TestResponse;
import io.belac.larajava.validation.FileRules;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class HttpUploadsAndStreamingTest {

  private static final byte[] PNG_BYTES = new byte[] {
      (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01, 0x02, 0x03
  };

  @Test
  void multipartUploadValidationAndStorage(@TempDir Path dir) throws Exception {
    try (Application app = Application.configure(Env.of(Map.of()))
        .withRouting(router -> {
          router.post("/upload", req -> {
            UploadedFile avatar = FileRules.file()
                .required()
                .image()
                .mimes("png", "jpg")
                .maxKb(64)
                .validateOrThrow("avatar", req.file("avatar"));
            String stored = avatar.store("avatars");
            return Response.json(Map.of(
                "title", req.multipartFields().get("title").getFirst(),
                "stored", stored,
                "mime", avatar.detectedMimeType(),
                "size", avatar.size()));
          });
        })
        .build()) {
      StorageFake fake = StorageFake.on(app);
      TestClient client = TestClient.of(app);

      // Valid PNG upload
      TestResponse ok = client.postMultipart(
          "/upload",
          Map.of("title", "Profile pic"),
          List.of(UploadedFile.of("avatar", "photo.png", "image/png", PNG_BYTES)));
      ok.assertOk();
      assertThat(ok.json().get("title").stringValue()).isEqualTo("Profile pic");
      assertThat(ok.json().get("mime").stringValue()).isEqualTo("image/png");
      String stored = ok.json().get("stored").stringValue();
      fake.assertExists(stored);
      assertThat(app.call(() -> Storage.disk().get(stored))).isEqualTo(PNG_BYTES);

      // Fake image (text bytes pretending to be image/png) fails magic-byte check with 422
      TestResponse invalid = client.postMultipart(
          "/upload",
          Map.of("title", "Spoofed"),
          List.of(UploadedFile.of("avatar", "evil.png", "image/png",
              "not a png".getBytes(StandardCharsets.UTF_8))));
      assertThat(invalid.status()).isEqualTo(422);
      assertThat(invalid.text()).contains("must be an image");
    }
  }

  @Test
  void fileDownloadStreamAndSseResponses(@TempDir Path dir) throws Exception {
    Path report = dir.resolve("report.csv");
    Files.writeString(report, "id,name\n1,Ada\n");

    try (Application app = Application.configure(Env.of(Map.of()))
        .withRouting(router -> {
          router.get("/file", req -> Response.file(report));
          router.get("/download", req -> Response.download(report, "q4-report.csv"));
          router.get("/stream", req -> Response.stream("text/plain", out -> {
            out.write("part1-".getBytes(StandardCharsets.UTF_8));
            out.write("part2".getBytes(StandardCharsets.UTF_8));
          }));
          router.get("/events", req -> Response.streamEvents(sse -> {
            sse.comment("connected");
            sse.send(SseEvent.of("tick", "one").withId("1"));
            sse.send("update", Map.of("count", 2));
          }));
        })
        .build()) {
      TestClient client = TestClient.of(app);

      TestResponse f = client.get("/file");
      f.assertOk();
      assertThat(f.text()).isEqualTo("id,name\n1,Ada\n");

      TestResponse d = client.get("/download");
      d.assertOk();
      assertThat(d.header("Content-Disposition")).isEqualTo("attachment; filename=\"q4-report.csv\"");
      assertThat(d.text()).isEqualTo("id,name\n1,Ada\n");

      TestResponse s = client.get("/stream");
      s.assertOk();
      assertThat(s.text()).isEqualTo("part1-part2");

      TestResponse sse = client.get("/events");
      sse.assertOk();
      assertThat(sse.header("Content-Type")).startsWith("text/event-stream");
      assertThat(sse.text())
          .contains(": connected\n\n")
          .contains("id: 1\nevent: tick\ndata: one\n\n")
          .contains("event: update\ndata: {\"count\":2}\n\n");
    }
  }
}
