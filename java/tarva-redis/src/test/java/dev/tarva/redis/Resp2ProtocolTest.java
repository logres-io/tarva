package dev.tarva.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

final class Resp2ProtocolTest {

  @Test
  void decodesFragmentedTcpChunksAcrossLineHeadersAndBulkPayloads() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
      int port = server.getLocalPort();
      byte[] rawReply = "$17\r\nhello-chunk-world\r\n".getBytes(StandardCharsets.UTF_8);

      Thread serverThread = Thread.ofVirtual().start(() -> {
        try (Socket sock = server.accept()) {
          BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
          OutputStream out = sock.getOutputStream();
          readRespCommand(in);
          // Drip reply across fragmented chunks splitting CRLF boundaries and payload
          int[] chunkSizes = {1, 2, 1, 1, 3, 2, 4, 3, 4, 1, 1};
          int offset = 0;
          for (int size : chunkSizes) {
            if (offset >= rawReply.length) {
              break;
            }
            int len = Math.min(size, rawReply.length - offset);
            out.write(rawReply, offset, len);
            out.flush();
            offset += len;
            Thread.sleep(4);
          }
          if (offset < rawReply.length) {
            out.write(rawReply, offset, rawReply.length - offset);
            out.flush();
          }
        } catch (Exception ignored) {
          // Test assertions verify client outcome.
        }
      });

      RedisConfig config = new RedisConfig(
          "127.0.0.1", port, false, null, null, 0, Duration.ofSeconds(3), 2);
      try (RedisClient client = RedisClient.connect(config)) {
        byte[] result = client.get("fragmented-key");
        assertThat(result).isNotNull();
        assertThat(new String(result, StandardCharsets.UTF_8)).isEqualTo("hello-chunk-world");
      }
      serverThread.join(2000);
    }
  }

  @Test
  void roundTripsBinaryBulkStringsContainingCrLfAndNullBytes() throws Exception {
    byte[] binaryPayload = new byte[] {
        0x00, 0x01, '\r', '\n', '$', '5', '\r', '\n', (byte) 0xFE, (byte) 0xFF, '\r', '\n', 0x42
    };
    AtomicReference<byte[]> receivedOnServer = new AtomicReference<>();

    try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
      int port = server.getLocalPort();
      Thread serverThread = Thread.ofVirtual().start(() -> {
        try (Socket sock = server.accept()) {
          BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
          OutputStream out = sock.getOutputStream();

          // 1. SET bin-key <binaryPayload>
          List<byte[]> setCmd = readRespCommand(in);
          receivedOnServer.set(setCmd.get(2));
          out.write("+OK\r\n".getBytes(StandardCharsets.US_ASCII));
          out.flush();

          // 2. GET bin-key -> echo exact binary payload
          readRespCommand(in);
          out.write(("$" + binaryPayload.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
          out.write(binaryPayload);
          out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
          out.flush();
        } catch (Exception ignored) {
          // Test assertions verify round-trip fidelity.
        }
      });

      RedisConfig config = new RedisConfig(
          "127.0.0.1", port, false, null, null, 0, Duration.ofSeconds(3), 2);
      try (RedisClient client = RedisClient.connect(config)) {
        client.set("bin-key", binaryPayload);
        byte[] echoed = client.get("bin-key");
        assertThat(receivedOnServer.get()).isEqualTo(binaryPayload);
        assertThat(echoed).isEqualTo(binaryPayload);
      }
      serverThread.join(2000);
    }
  }

  @Test
  void parsesNestedArraysNullBulkStringsAndNullArrays() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
      int port = server.getLocalPort();
      Thread serverThread = Thread.ofVirtual().start(() -> {
        try (Socket sock = server.accept()) {
          BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
          OutputStream out = sock.getOutputStream();

          // 1. GET missing -> null bulk string ($-1)
          readRespCommand(in);
          out.write("$-1\r\n".getBytes(StandardCharsets.US_ASCII));
          out.flush();

          // 2. Nested array containing simple string, negative integer, empty bulk, null bulk,
          //    inner array, and null array (*-1)
          readRespCommand(in);
          String nested =
              "*6\r\n"
                  + "+PONG\r\n"
                  + ":-42\r\n"
                  + "$0\r\n\r\n"
                  + "$-1\r\n"
                  + "*2\r\n$3\r\nfoo\r\n:7\r\n"
                  + "*-1\r\n";
          out.write(nested.getBytes(StandardCharsets.UTF_8));
          out.flush();
        } catch (Exception ignored) {
          // Verified below.
        }
      });

      RedisConfig config = new RedisConfig(
          "127.0.0.1", port, false, null, null, 0, Duration.ofSeconds(3), 2);
      try (RedisClient client = RedisClient.connect(config)) {
        assertThat(client.get("missing")).isNull();

        RespValue reply = client.command("XREAD");
        assertThat(reply).isInstanceOf(RespArray.class);
        List<RespValue> elems = ((RespArray) reply).elements();
        assertThat(elems).isNotNull().hasSize(6);
        assertThat(elems.get(0)).isEqualTo(new RespSimple("PONG"));
        assertThat(elems.get(1)).isEqualTo(new RespInteger(-42L));
        assertThat(((RespBulk) elems.get(2)).asString()).isEqualTo("");
        assertThat(((RespBulk) elems.get(3)).value()).isNull();

        RespArray inner = (RespArray) elems.get(4);
        assertThat(inner.elements()).isNotNull().hasSize(2);
        assertThat(((RespBulk) inner.elements().get(0)).asString()).isEqualTo("foo");
        assertThat(inner.elements().get(1)).isEqualTo(new RespInteger(7L));

        RespArray nullArr = (RespArray) elems.get(5);
        assertThat(nullArr.elements()).isNull();
      }
      serverThread.join(2000);
    }
  }

  @Test
  void surfacesRespErrorRepliesAsRedisException() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
      int port = server.getLocalPort();
      Thread serverThread = Thread.ofVirtual().start(() -> {
        try (Socket sock = server.accept()) {
          BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
          OutputStream out = sock.getOutputStream();

          readRespCommand(in);
          out.write("-ERR unknown command 'NOPE'\r\n".getBytes(StandardCharsets.UTF_8));
          out.flush();

          readRespCommand(in);
          out.write(
              "-WRONGTYPE Operation against a key holding the wrong kind of value\r\n"
                  .getBytes(StandardCharsets.UTF_8));
          out.flush();
        } catch (Exception ignored) {
          // Verified below.
        }
      });

      RedisConfig config = new RedisConfig(
          "127.0.0.1", port, false, null, null, 0, Duration.ofSeconds(3), 2);
      try (RedisClient client = RedisClient.connect(config)) {
        assertThatThrownBy(() -> client.command("NOPE"))
            .isInstanceOf(RedisException.class)
            .hasMessageContaining("ERR unknown command 'NOPE'");

        assertThatThrownBy(() -> client.get("list-key"))
            .isInstanceOf(RedisException.class)
            .hasMessageContaining("WRONGTYPE");
      }
      serverThread.join(2000);
    }
  }

  @Test
  void framesAuthAndSelectHandshakeForPasswordOnlyAclAndErrorReplies() throws Exception {
    // 1. Password-only AUTH + SELECT DB 3 + PING
    List<List<String>> legacyCmds = new CopyOnWriteArrayList<>();
    try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
      int port = server.getLocalPort();
      CountDownLatch done = new CountDownLatch(1);
      Thread serverThread = Thread.ofVirtual().start(() -> {
        try (Socket sock = server.accept()) {
          BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
          OutputStream out = sock.getOutputStream();
          for (int i = 0; i < 3; i++) {
            legacyCmds.add(asStrings(readRespCommand(in)));
            String reply = i == 2 ? "+PONG\r\n" : "+OK\r\n";
            out.write(reply.getBytes(StandardCharsets.US_ASCII));
            out.flush();
          }
        } catch (Exception ignored) {
          // Verified below.
        } finally {
          done.countDown();
        }
      });

      RedisConfig cfg = new RedisConfig(
          "127.0.0.1", port, false, null, "s3cr3t", 3, Duration.ofSeconds(3), 2);
      try (RedisClient client = RedisClient.connect(cfg)) {
        assertThat(client.ping()).isEqualTo("PONG");
      }
      assertThat(done.await(2, TimeUnit.SECONDS)).isTrue();
      serverThread.join(2000);
      assertThat(legacyCmds).containsExactly(
          List.of("AUTH", "s3cr3t"),
          List.of("SELECT", "3"),
          List.of("PING"));
    }

    // 2. Redis 6+ ACL AUTH <username> <password> + SELECT DB 5 + PING
    List<List<String>> aclCmds = new CopyOnWriteArrayList<>();
    try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
      int port = server.getLocalPort();
      CountDownLatch done = new CountDownLatch(1);
      Thread serverThread = Thread.ofVirtual().start(() -> {
        try (Socket sock = server.accept()) {
          BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
          OutputStream out = sock.getOutputStream();
          for (int i = 0; i < 3; i++) {
            aclCmds.add(asStrings(readRespCommand(in)));
            String reply = i == 2 ? "+PONG\r\n" : "+OK\r\n";
            out.write(reply.getBytes(StandardCharsets.US_ASCII));
            out.flush();
          }
        } catch (Exception ignored) {
          // Verified below.
        } finally {
          done.countDown();
        }
      });

      RedisConfig cfg = new RedisConfig(
          "127.0.0.1", port, false, "alice", "pw123", 5, Duration.ofSeconds(3), 2);
      try (RedisClient client = RedisClient.connect(cfg)) {
        assertThat(client.ping()).isEqualTo("PONG");
      }
      assertThat(done.await(2, TimeUnit.SECONDS)).isTrue();
      serverThread.join(2000);
      assertThat(aclCmds).containsExactly(
          List.of("AUTH", "alice", "pw123"),
          List.of("SELECT", "5"),
          List.of("PING"));
    }

    // 3. Failed AUTH handshake throws RedisException
    try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
      int port = server.getLocalPort();
      Thread serverThread = Thread.ofVirtual().start(() -> {
        try (Socket sock = server.accept()) {
          BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
          OutputStream out = sock.getOutputStream();
          readRespCommand(in);
          out.write("-WRONGPASS invalid credentials\r\n".getBytes(StandardCharsets.US_ASCII));
          out.flush();
        } catch (Exception ignored) {
          // Verified below.
        }
      });

      RedisConfig cfg = new RedisConfig(
          "127.0.0.1", port, false, null, "badpass", 0, Duration.ofSeconds(3), 2);
      try (RedisClient client = RedisClient.connect(cfg)) {
        assertThatThrownBy(client::ping)
            .isInstanceOf(RedisException.class)
            .hasMessageContaining("AUTH failed")
            .hasMessageContaining("WRONGPASS");
      }
      serverThread.join(2000);
    }

    // 4. Failed SELECT handshake throws RedisException
    try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
      int port = server.getLocalPort();
      Thread serverThread = Thread.ofVirtual().start(() -> {
        try (Socket sock = server.accept()) {
          BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
          OutputStream out = sock.getOutputStream();
          readRespCommand(in);
          out.write("-ERR DB index is out of range\r\n".getBytes(StandardCharsets.US_ASCII));
          out.flush();
        } catch (Exception ignored) {
          // Verified below.
        }
      });

      RedisConfig cfg = new RedisConfig(
          "127.0.0.1", port, false, null, null, 99, Duration.ofSeconds(3), 2);
      try (RedisClient client = RedisClient.connect(cfg)) {
        assertThatThrownBy(client::ping)
            .isInstanceOf(RedisException.class)
            .hasMessageContaining("SELECT failed")
            .hasMessageContaining("out of range");
      }
      serverThread.join(2000);
    }
  }

  private static List<byte[]> readRespCommand(InputStream in) throws IOException {
    int prefix = in.read();
    if (prefix != '*') {
      throw new IOException("expected RESP array '*', got " + prefix);
    }
    int count = Integer.parseInt(readCrlfLine(in));
    List<byte[]> parts = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      int bulkPrefix = in.read();
      if (bulkPrefix != '$') {
        throw new IOException("expected RESP bulk '$', got " + bulkPrefix);
      }
      int len = Integer.parseInt(readCrlfLine(in));
      byte[] buf = new byte[len];
      int off = 0;
      while (off < len) {
        int n = in.read(buf, off, len - off);
        if (n < 0) {
          throw new EOFException("unexpected EOF in bulk payload");
        }
        off += n;
      }
      int cr = in.read();
      int lf = in.read();
      if (cr != '\r' || lf != '\n') {
        throw new IOException("expected CRLF after bulk payload");
      }
      parts.add(buf);
    }
    return parts;
  }

  private static String readCrlfLine(InputStream in) throws IOException {
    ByteArrayOutputStream buf = new ByteArrayOutputStream(16);
    while (true) {
      int b = in.read();
      if (b < 0) {
        throw new EOFException("unexpected EOF in RESP line");
      }
      if (b == '\r') {
        int lf = in.read();
        if (lf != '\n') {
          throw new IOException("expected LF after CR");
        }
        return buf.toString(StandardCharsets.US_ASCII);
      }
      buf.write(b);
    }
  }

  private static List<String> asStrings(List<byte[]> parts) {
    List<String> out = new ArrayList<>(parts.size());
    for (byte[] p : parts) {
      out.add(new String(p, StandardCharsets.UTF_8));
    }
    return out;
  }
}
