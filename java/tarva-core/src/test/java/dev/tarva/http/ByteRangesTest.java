package dev.tarva.http;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.testing.TestClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ByteRangesTest {

  @Test
  void responseFileAndPublicFilesServe206PartialContentAnd416(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("sample.txt");
    Files.writeString(file, "0123456789abcdefghij");

    Path pubDir = dir.resolve("public");
    Files.createDirectories(pubDir);
    Files.writeString(pubDir.resolve("clip.txt"), "ABCDEFGHIJ");

    try (Application app = Application.configure(Env.of(Map.of(
            "APP_ENV", "testing",
            "APP_PUBLIC_DIR", pubDir.toString())))
        .withRouting(r -> r.get("/media", req -> Response.file(req, file)))
        .build()) {
      TestClient client = TestClient.of(app);

      // Full request advertises Accept-Ranges: bytes
      var full = client.get("/media");
      full.assertOk().assertSee("0123456789abcdefghij");
      assertThat(full.header("Accept-Ranges")).isEqualTo("bytes");

      // Bounded range: bytes=0-4 -> "01234"
      var bounded = client.withHeader("Range", "bytes=0-4").get("/media");
      bounded.assertStatus(206);
      assertThat(bounded.text()).isEqualTo("01234");
      assertThat(bounded.header("Content-Range")).isEqualTo("bytes 0-4/20");

      // Open-ended range: bytes=15- -> "fghij"
      var openEnded = client.withHeader("Range", "bytes=15-").get("/media");
      openEnded.assertStatus(206);
      assertThat(openEnded.text()).isEqualTo("fghij");
      assertThat(openEnded.header("Content-Range")).isEqualTo("bytes 15-19/20");

      // Suffix range: bytes=-4 -> "ghij"
      var suffix = client.withHeader("Range", "bytes=-4").get("/media");
      suffix.assertStatus(206);
      assertThat(suffix.text()).isEqualTo("ghij");
      assertThat(suffix.header("Content-Range")).isEqualTo("bytes 16-19/20");

      // Out-of-bounds range -> 416 Range Not Satisfiable
      var bad = client.withHeader("Range", "bytes=50-60").get("/media");
      bad.assertStatus(416);
      assertThat(bad.header("Content-Range")).isEqualTo("bytes */20");

      // PublicFiles also honors Range requests
      var pubRange = client.withHeader("Range", "bytes=2-5").get("/clip.txt");
      pubRange.assertStatus(206);
      assertThat(pubRange.text()).isEqualTo("CDEF");
      assertThat(pubRange.header("Content-Range")).isEqualTo("bytes 2-5/10");

      // A resumed download continues only when the file is still the one it started with.
      String modified = pubRange.header("Last-Modified");
      assertThat(modified).endsWith(" GMT");
      var resumed =
          client.withHeader("Range", "bytes=2-").withHeader("If-Range", modified).get("/clip.txt");
      resumed.assertStatus(206);
      assertThat(resumed.text()).isEqualTo("CDEFGHIJ");
      for (String other :
          new String[] {"Wed, 21 Oct 2015 07:28:00 GMT", pubRange.header("ETag"), "\"x\""}) {
        var restarted =
            client.withHeader("Range", "bytes=2-").withHeader("If-Range", other).get("/clip.txt");
        restarted.assertStatus(200);
        assertThat(restarted.text()).isEqualTo("ABCDEFGHIJ");
      }
    }
  }
}
