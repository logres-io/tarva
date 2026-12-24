package dev.tarva.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.tarva.aws.AwsSigV4;
import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Application;
import dev.tarva.httpclient.Http;
import dev.tarva.testing.MutableClock;
import dev.tarva.testing.TestClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class StorageStreamingTest {

  private static final String PUBLIC_ACL =
      """
      <AccessControlPolicy><AccessControlList>
        <Grant><Grantee><ID>owner</ID></Grantee><Permission>FULL_CONTROL</Permission></Grant>
        <Grant><Grantee xsi:type="Group">\
      <URI>http://acs.amazonaws.com/groups/global/AllUsers</URI></Grantee>\
      <Permission>READ</Permission></Grant>
      </AccessControlList></AccessControlPolicy>
      """;
  private static final String PRIVATE_ACL =
      """
      <AccessControlPolicy><AccessControlList>
        <Grant><Grantee><ID>owner</ID></Grantee><Permission>FULL_CONTROL</Permission></Grant>
      </AccessControlList></AccessControlPolicy>
      """;

  @TempDir Path tempDir;

  @Test
  @Timeout(30)
  void s3StreamsUploadsAndDownloadsWithoutHoldingTheWholeFile() throws Exception {
    CountDownLatch firstPartRead = new CountDownLatch(1);
    Map<String, String> put = new ConcurrentHashMap<>();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.createContext("/files/", exchange -> {
      try (exchange) {
        if (exchange.getRequestMethod().equals("PUT")) {
          byte[] body = exchange.getRequestBody().readAllBytes();
          put.put("length", exchange.getRequestHeaders().getFirst("Content-Length"));
          put.put("type", exchange.getRequestHeaders().getFirst("Content-Type"));
          put.put("signed", exchange.getRequestHeaders().getFirst("X-Amz-Content-Sha256"));
          put.put("actual", AwsSigV4.sha256Hex(body));
          exchange.sendResponseHeaders(200, -1);
          return;
        }
        if (exchange.getRequestURI().getPath().endsWith("missing.bin")) {
          exchange.sendResponseHeaders(404, -1);
          return;
        }
        exchange.sendResponseHeaders(200, 0);
        exchange.getResponseBody().write("first".getBytes(StandardCharsets.UTF_8));
        exchange.getResponseBody().flush();
        // The rest comes only once the client has read the first part.
        boolean read = firstPartRead.await(3, TimeUnit.SECONDS);
        exchange.getResponseBody().write((read ? "-rest" : "-late").getBytes(StandardCharsets.UTF_8));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    });
    server.start();
    try (Application app = s3App("http://127.0.0.1:" + server.getAddress().getPort())) {
      app.run(() -> {
        byte[] data = "a,b\n1,2\n".repeat(50_000).getBytes(StandardCharsets.UTF_8);
        // The length the caller gives is only a hint: -1 when it is not known.
        Storage.putStream("exports/ledger.csv", new ByteArrayInputStream(data), -1);
        assertThat(put.get("length")).isEqualTo(Integer.toString(data.length));
        assertThat(put.get("type")).startsWith("text/csv");
        assertThat(put.get("signed")).isEqualTo(put.get("actual")).isEqualTo(AwsSigV4.sha256Hex(data));

        try (InputStream in = Storage.readStream("exports/large.bin")) {
          assertThat(new String(in.readNBytes(5), StandardCharsets.UTF_8)).isEqualTo("first");
          firstPartRead.countDown();
          assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("-rest");
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
        assertThatThrownBy(() -> Storage.readStream("exports/missing.bin"))
            .isInstanceOf(StorageFileNotFoundException.class);
      });
    } finally {
      server.stop(0);
    }
  }

  @Test
  @Timeout(30)
  void bodyFileSendsAFileLargerThanAnArrayCanHold() throws Exception {
    Path large = tempDir.resolve("large.bin");
    long size = 3L * 1024 * 1024 * 1024;
    try (RandomAccessFile file = new RandomAccessFile(large.toFile(), "rw")) {
      file.setLength(size);
    }
    CompletableFuture<String> head = new CompletableFuture<>();
    try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Application app = Application.configure(Env.of(Map.of())).build()) {
      Thread.ofVirtual().start(() -> {
        try (Socket socket = server.accept()) {
          StringBuilder text = new StringBuilder();
          while (text.indexOf("\r\n\r\n") < 0) {
            text.append((char) socket.getInputStream().read());
          }
          head.complete(text.toString());
        } catch (IOException e) {
          head.completeExceptionally(e);
        }
      });
      // The server hangs up after the headers, so only what it was sent matters here.
      app.run(() -> assertThatThrownBy(() ->
              Http.bodyFile(large, "application/octet-stream")
                  .put("http://127.0.0.1:" + server.getLocalPort() + "/upload"))
          .isInstanceOf(RuntimeException.class));
      assertThat(head.get(5, TimeUnit.SECONDS)).containsIgnoringCase("Content-Length: " + size);
    }
  }

  @Test
  void s3ReadsVisibilityFromTheAccessControlList() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/files/", exchange -> {
      try (exchange) {
        String path = exchange.getRequestURI().getPath();
        if (exchange.getRequestURI().getRawQuery() == null) {
          exchange.getResponseHeaders().add("Content-Type", "image/png");
          exchange.sendResponseHeaders(path.endsWith("gone.png") ? 404 : 200, -1);
          return;
        }
        int status = path.endsWith("noacl.png") ? 501 : path.endsWith("gone.png") ? 404 : 200;
        byte[] body = (path.endsWith("public.png") ? PUBLIC_ACL : PRIVATE_ACL)
            .getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
      }
    });
    server.start();
    try (Application app = s3App("http://127.0.0.1:" + server.getAddress().getPort())) {
      app.run(() -> {
        assertThat(Storage.visibility("public.png")).isEqualTo(Visibility.PUBLIC);
        assertThat(Storage.metadata("public.png").visibility()).isEqualTo(Visibility.PUBLIC);
        assertThat(Storage.visibility("private.png")).isEqualTo(Visibility.PRIVATE);
        assertThatThrownBy(() -> Storage.visibility("gone.png"))
            .isInstanceOf(StorageFileNotFoundException.class);
        // Some S3-compatible services have no access control lists.
        assertThatThrownBy(() -> Storage.visibility("noacl.png"))
            .isInstanceOf(StorageException.class);
        assertThat(Storage.metadata("noacl.png").visibility()).isEqualTo(Visibility.PRIVATE);
      });
    } finally {
      server.stop(0);
    }
  }

  @Test
  void temporaryUrlsOfALocalDiskAreServedAndTakeUploads() throws Exception {
    MutableClock clock = MutableClock.startingAtEpochOf2026();
    Application app = Application.configure(Env.of(Map.of(
            "APP_KEY", Encrypter.generateKey(),
            "FILESYSTEM_DISK", "local",
            "FILESYSTEM_LOCAL_ROOT", tempDir.resolve("disk").toString())))
        .withClock(clock)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withMiddleware(m -> m.append(TemporaryFiles.of("local")))
        .build();
    try (app) {
      String url = app.call(() -> {
        Storage.putString("reports/été 1.html", "<p>hello</p>");
        return Storage.temporaryUrl("reports/été 1.html", Duration.ofMinutes(5));
      });
      assertThat(URI.create(url).getRawPath()).isEqualTo("/storage/reports/%C3%A9t%C3%A9%201.html");

      TestClient client = TestClient.of(app);
      client.get(url)
          .assertOk()
          .assertSee("<p>hello</p>")
          .assertHeader("X-Content-Type-Options", "nosniff")
          .assertHeader("Cache-Control", "private, no-store");
      assertThat(client.get(url).header("Content-Security-Policy")).contains("sandbox");
      client.get(url + "0").assertForbidden();
      client.get(url.replace("reports", "secrets")).assertForbidden();
      client.get("/storage/reports/%C3%A9t%C3%A9%201.html").assertNotFound();
      client.put(url, "changed").assertForbidden();

      String pdf = app.call(() -> {
        Storage.putString("reports/a.pdf", "%PDF");
        return Storage.temporaryUrl("reports/a.pdf", Duration.ofMinutes(5));
      });
      client.get(pdf).assertOk().assertHeaderMissing("Content-Security-Policy");

      String upload = app.call(
          () -> Storage.temporaryUploadUrl("uploads/note.txt", Duration.ofMinutes(5), "text/plain"));
      client.put(upload, "from the browser").assertNoContent();
      app.run(() ->
          assertThat(Storage.getString("uploads/note.txt")).isEqualTo("from the browser"));
      client.get(upload).assertForbidden();

      clock.advance(Duration.ofMinutes(6));
      client.get(url).assertForbidden();
      client.put(upload, "late").assertForbidden();
    }
    assertThat(Files.exists(tempDir.resolve("disk/uploads/note.txt"))).isTrue();
  }

  private static Application s3App(String endpoint) {
    return Application.configure(Env.of(Map.of(
            "FILESYSTEM_DISK", "s3",
            "AWS_ACCESS_KEY_ID", "AKIA_S3",
            "AWS_SECRET_ACCESS_KEY", "SECRET_S3",
            "AWS_REGION", "us-east-1",
            "AWS_BUCKET", "files",
            "AWS_ENDPOINT", endpoint)))
        .build();
  }
}
