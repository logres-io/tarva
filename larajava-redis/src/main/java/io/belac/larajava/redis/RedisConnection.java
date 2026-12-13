package io.belac.larajava.redis;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.jspecify.annotations.Nullable;

/// Single blocking RESP2 TCP/TLS connection. Designed for JDK 27 virtual threads: blocking socket
/// reads/writes unmount the virtual thread without creating any background platform threads.
final class RedisConnection implements AutoCloseable {

  private static final byte[] CRLF = {'\r', '\n'};
  private static final byte[] CMD_AUTH = "AUTH".getBytes(StandardCharsets.UTF_8);
  private static final byte[] CMD_SELECT = "SELECT".getBytes(StandardCharsets.UTF_8);

  private final Socket socket;
  private final BufferedInputStream in;
  private final BufferedOutputStream out;
  private boolean closed;

  private RedisConnection(Socket socket) throws IOException {
    this.socket = socket;
    this.in = new BufferedInputStream(socket.getInputStream(), 8192);
    this.out = new BufferedOutputStream(socket.getOutputStream(), 8192);
  }

  static RedisConnection open(RedisConfig config) throws IOException {
    int timeoutMs = Math.max(1, (int) Math.min(Integer.MAX_VALUE, config.timeout().toMillis()));
    Socket raw = new Socket();
    raw.setTcpNoDelay(true);
    raw.setSoTimeout(timeoutMs);
    raw.connect(new InetSocketAddress(config.host(), config.port()), timeoutMs);
    Socket socket = raw;
    if (config.tls()) {
      SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
      SSLSocket ssl = (SSLSocket) factory.createSocket(raw, config.host(), config.port(), true);
      SSLParameters params = ssl.getSSLParameters();
      params.setEndpointIdentificationAlgorithm("HTTPS");
      ssl.setSSLParameters(params);
      ssl.startHandshake();
      socket = ssl;
    }
    RedisConnection conn = new RedisConnection(socket);
    try {
      conn.authenticateAndSelect(config);
      return conn;
    } catch (IOException | RuntimeException e) {
      conn.close();
      throw e;
    }
  }

  private void authenticateAndSelect(RedisConfig config) throws IOException {
    if (config.password() != null) {
      RespValue authReply;
      if (config.username() != null) {
        authReply = send(
            CMD_AUTH,
            config.username().getBytes(StandardCharsets.UTF_8),
            config.password().getBytes(StandardCharsets.UTF_8));
      } else {
        authReply = send(CMD_AUTH, config.password().getBytes(StandardCharsets.UTF_8));
      }
      if (authReply instanceof RespError err) {
        throw new RedisException("redis AUTH failed: " + err.message());
      }
    }
    if (config.database() != 0) {
      RespValue selectReply = send(
          CMD_SELECT, Integer.toString(config.database()).getBytes(StandardCharsets.UTF_8));
      if (selectReply instanceof RespError err) {
        throw new RedisException("redis SELECT failed: " + err.message());
      }
    }
  }

  RespValue send(byte[]... parts) throws IOException {
    out.write('*');
    writeAsciiInt(parts.length);
    out.write(CRLF);
    for (byte[] part : parts) {
      out.write('$');
      writeAsciiInt(part.length);
      out.write(CRLF);
      out.write(part);
      out.write(CRLF);
    }
    out.flush();
    return readValue();
  }

  boolean isClosed() {
    return closed || socket.isClosed();
  }

  void setSoTimeout(int timeoutMs) throws IOException {
    socket.setSoTimeout(timeoutMs);
  }

  RespValue readNext() throws IOException {
    return readValue();
  }

  @Override
  public void close() {
    closed = true;
    try {
      socket.close();
    } catch (IOException ignored) {
      // Best-effort close.
    }
  }

  private void writeAsciiInt(int value) throws IOException {
    String digits = Integer.toString(value);
    for (int i = 0; i < digits.length(); i++) {
      out.write(digits.charAt(i));
    }
  }

  private RespValue readValue() throws IOException {
    int prefix = in.read();
    if (prefix < 0) {
      throw new EOFException("redis connection closed");
    }
    return switch (prefix) {
      case '+' -> new RespSimple(readLine());
      case '-' -> new RespError(readLine());
      case ':' -> new RespInteger(Long.parseLong(readLine()));
      case '$' -> readBulk();
      case '*' -> readArray();
      default -> throw new RedisException("unexpected RESP2 prefix byte: " + (char) prefix);
    };
  }

  private RespBulk readBulk() throws IOException {
    int length = Integer.parseInt(readLine());
    if (length < 0) {
      return new RespBulk(null);
    }
    byte[] buf = new byte[length];
    int offset = 0;
    while (offset < length) {
      int n = in.read(buf, offset, length - offset);
      if (n < 0) {
        throw new EOFException("unexpected EOF reading RESP bulk payload");
      }
      offset += n;
    }
    consumeCrlf();
    return new RespBulk(buf);
  }

  private RespArray readArray() throws IOException {
    int count = Integer.parseInt(readLine());
    if (count < 0) {
      return new RespArray(null);
    }
    List<RespValue> items = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      items.add(readValue());
    }
    return new RespArray(items);
  }

  private String readLine() throws IOException {
    ByteArrayOutputStream buf = new ByteArrayOutputStream(32);
    while (true) {
      int b = in.read();
      if (b < 0) {
        throw new EOFException("unexpected EOF reading RESP line");
      }
      if (b == '\r') {
        int next = in.read();
        if (next != '\n') {
          throw new RedisException("malformed RESP line ending");
        }
        return buf.toString(StandardCharsets.UTF_8);
      }
      buf.write(b);
    }
  }

  private void consumeCrlf() throws IOException {
    int r = in.read();
    int n = in.read();
    if (r != '\r' || n != '\n') {
      throw new RedisException("malformed RESP bulk trailer");
    }
  }

  static @Nullable byte[] asBytes(RespValue value) {
    return switch (value) {
      case RespBulk b -> b.value();
      case RespSimple s -> s.value().getBytes(StandardCharsets.UTF_8);
      case RespInteger i -> Long.toString(i.value()).getBytes(StandardCharsets.UTF_8);
      case RespError e -> throw new RedisException(e.message());
      case RespArray ignored -> throw new RedisException("expected scalar Redis value, got array");
    };
  }
}
