package io.belac.larajava.http.vertx;

import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.transport.Transport;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Builds a Vert.x instance on the Netty transport that `IO_TRANSPORT` names.
///
/// | Name | What it is | Needs |
/// |---|---|---|
/// | `nio` | The JDK's selectors. The default; works everywhere. | nothing |
/// | `epoll` | Netty's own epoll binding | Linux, and `netty-transport-native-epoll` for the machine's architecture |
/// | `io_uring` | Linux's io_uring | Linux 5.10 or later, `netty-transport-native-io_uring`, and a container that allows the io_uring system calls (Docker's default seccomp profile does not) |
///
/// A transport that cannot be used is reported once and NIO is used instead, so an app starts
/// the same on a laptop as on its server. The Vert.x SQL backend has the same
/// class: the two modules share no code but Vert.x.
final class IoTransport {

  private static final Logger LOG = LoggerFactory.getLogger(IoTransport.class);
  private static final AtomicBoolean WARNED = new AtomicBoolean();

  static {
    // A native image cannot link to `free`, so Netty there can only free a direct buffer by
    // closing a shared arena, which stops every thread. The pooled allocator keeps large
    // buffers instead of freeing them: on the paginated route it took the Vert.x SQL
    // backend's p99 from 114 ms to 14 ms in a native image. On a JVM native access is the
    // cheaper answer (about 8 MB less at the peak), so Netty's default is left alone there.
    if (System.getProperty("org.graalvm.nativeimage.imagecode") != null
        && System.getProperty("io.netty.allocator.type") == null) {
      System.setProperty("io.netty.allocator.type", "pooled");
    }
  }

  private IoTransport() {}

  static Vertx vertx(VertxOptions options, String name) {
    warnWithoutNativeAccess();
    Transport transport =
        switch (name) {
          case "epoll" -> Transport.EPOLL;
          case "io_uring" -> Transport.IO_URING;
          default -> Transport.NIO;
        };
    if (transport == null || !transport.available()) {
      LOG.atWarn()
          .setMessage("this transport cannot be used here; using nio")
          .addKeyValue("transport", name)
          .addKeyValue("reason", reason(transport))
          .log();
      transport = Transport.NIO;
    }
    return Vertx.builder().with(options).withTransport(transport).build();
  }

  /// On Java 25 and later Netty can free a direct buffer in two ways: with `free`, which
  /// needs native access, or by closing a shared memory arena, which makes the JVM stop every
  /// thread at a handshake. The second cost two thirds of the throughput of a route returning
  /// a page of rows (`docs/performance.md`). `lj` and the generated launch scripts pass the
  /// flag; this is for a JVM started some other way. A native image has no such flag.
  private static void warnWithoutNativeAccess() {
    if (System.getProperty("org.graalvm.nativeimage.imagecode") != null
        || io.netty.buffer.ByteBuf.class.getModule().isNativeAccessEnabled()
        || !WARNED.compareAndSet(false, true)) {
      return;
    }
    LOG.atWarn()
        .setMessage(
            "the JVM was started without --enable-native-access=ALL-UNNAMED, so Netty frees"
                + " buffers slowly; add the flag")
        .log();
  }

  private static String reason(@Nullable Transport transport) {
    Throwable cause = transport == null ? null : transport.unavailabilityCause();
    return cause == null ? "its library is not on the class path" : String.valueOf(cause.getMessage());
  }
}
