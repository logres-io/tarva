package dev.tarva.http.vertx;

import static org.assertj.core.api.Assertions.assertThat;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.http.Response;
import dev.tarva.server.HttpServer;
import dev.tarva.server.ServerConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/// Files over the 2 MiB that `PublicFiles` keeps in memory, over a real connection.
final class VertxPublicFilesTest {

  private static final int MIB = 1024 * 1024;

  @Test
  void sendsLargeFilesAndTheirRangesWithALength(@TempDir Path dir) throws Exception {
    byte[] video = new byte[5 * MIB + 7];
    new Random(1).nextBytes(video);
    Files.write(dir.resolve("clip.mp4"), video);

    try (Application app = Application.configure(Env.of(Map.of(
            "HTTP_HOST", "127.0.0.1",
            "HTTP_PORT", "0",
            "APP_PUBLIC_DIR", dir.toString())))
        .withServer(VertxHttpServer.factory())
        .withRouting(r -> r.get("/media", req -> Response.file(req, dir.resolve("clip.mp4"))))
        .build();
        HttpServer server = app.serve(ServerConfig.from(app.config()));
        HttpClient client =
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
      String base = "http://127.0.0.1:" + server.port();
      for (String path : new String[] {"/clip.mp4", "/media"}) {
        URI uri = URI.create(base + path);
        assertPart(get(client, uri), 200, video);
        assertPart(get(client, uri, "Range", "bytes=10-19"), 206, Arrays.copyOfRange(video, 10, 20));
        // Over 2 MiB, so sent from the file.
        HttpResponse<byte[]> rest = get(client, uri, "Range", "bytes=" + MIB + "-");
        assertPart(rest, 206, Arrays.copyOfRange(video, MIB, video.length));
        assertThat(rest.headers().firstValue("Content-Range"))
            .contains("bytes " + MIB + "-" + (video.length - 1) + "/" + video.length);
      }

      HttpResponse<byte[]> head = client.send(
          HttpRequest.newBuilder(URI.create(base + "/clip.mp4"))
              .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
          HttpResponse.BodyHandlers.ofByteArray());
      assertThat(head.headers().firstValueAsLong("Content-Length")).hasValue(video.length);
      assertThat(head.body()).isEmpty();
    }
  }

  private static void assertPart(HttpResponse<byte[]> response, int status, byte[] body) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Transfer-Encoding")).isEmpty();
    assertThat(response.headers().firstValueAsLong("Content-Length")).hasValue(body.length);
    assertThat(Arrays.equals(response.body(), body)).isTrue();
  }

  private static HttpResponse<byte[]> get(HttpClient client, URI uri, String... headers)
      throws Exception {
    HttpRequest.Builder request = HttpRequest.newBuilder(uri);
    if (headers.length > 0) {
      request.headers(headers);
    }
    return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
  }
}
