package io.belac.larajava.process;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/// Handle to a running (or already-faked) external process started via `ProcessRunner.start(...)`.
/// Pumps stdout and stderr concurrently on virtual threads so buffers never deadlock.
public final class RunningProcess {

  private final String commandLine;
  private final @Nullable Process osProcess;
  private final @Nullable ProcessResult fakedResult;
  private final @Nullable RuntimeException fakedError;
  private final boolean ensureSuccessful;
  private final boolean quietly;
  private final Duration timeout;
  private final @Nullable Duration idleTimeout;
  private final @Nullable Consumer<OutputChunk> listener;
  private final ByteArrayOutputStream stdoutBuf = new ByteArrayOutputStream(256);
  private final ByteArrayOutputStream stderrBuf = new ByteArrayOutputStream(256);
  private final BlockingQueue<String> chunks = new LinkedBlockingQueue<>();
  private final AtomicLong lastOutputNanos = new AtomicLong(System.nanoTime());
  private final AtomicBoolean done = new AtomicBoolean(false);
  private final @Nullable Thread stdoutThread;
  private final @Nullable Thread stderrThread;

  RunningProcess(
      String commandLine,
      Process osProcess,
      byte[] stdinBytes,
      boolean ensureSuccessful,
      boolean quietly,
      Duration timeout,
      @Nullable Duration idleTimeout,
      @Nullable Consumer<OutputChunk> listener) {
    this.commandLine = commandLine;
    this.osProcess = osProcess;
    this.fakedResult = null;
    this.fakedError = null;
    this.ensureSuccessful = ensureSuccessful;
    this.quietly = quietly;
    this.timeout = timeout;
    this.idleTimeout = idleTimeout;
    this.listener = listener;

    if (stdinBytes.length > 0) {
      Thread.ofVirtual().name("proc-stdin").start(() -> {
        try (OutputStream out = osProcess.getOutputStream()) {
          out.write(stdinBytes);
          out.flush();
        } catch (IOException ignored) {
          // process exited before consuming all stdin
        }
      });
    } else {
      try {
        osProcess.getOutputStream().close();
      } catch (IOException ignored) {
        // already closed
      }
    }

    this.stdoutThread = Thread.ofVirtual().name("proc-stdout")
        .start(() -> pump(osProcess.getInputStream(), OutputKind.STDOUT, stdoutBuf));
    this.stderrThread = Thread.ofVirtual().name("proc-stderr")
        .start(() -> pump(osProcess.getErrorStream(), OutputKind.STDERR, stderrBuf));
  }

  private RunningProcess(
      String commandLine,
      @Nullable ProcessResult fakedResult,
      @Nullable RuntimeException fakedError,
      boolean ensureSuccessful) {
    this.commandLine = commandLine;
    this.osProcess = null;
    this.fakedResult = fakedResult;
    this.fakedError = fakedError;
    this.ensureSuccessful = ensureSuccessful;
    this.quietly = false;
    this.timeout = Duration.ZERO;
    this.idleTimeout = null;
    this.listener = null;
    this.stdoutThread = null;
    this.stderrThread = null;
    this.done.set(true);
    if (fakedResult != null) {
      if (!fakedResult.output().isEmpty()) {
        chunks.add(fakedResult.output());
      }
      if (!fakedResult.errorOutput().isEmpty()) {
        chunks.add(fakedResult.errorOutput());
      }
    }
  }

  static RunningProcess faked(String commandLine, ProcessResult result, boolean ensureSuccessful) {
    return new RunningProcess(commandLine, result, null, ensureSuccessful);
  }

  static RunningProcess fakedError(String commandLine, RuntimeException error) {
    return new RunningProcess(commandLine, null, error, false);
  }

  public long pid() {
    return osProcess == null ? -1L : osProcess.pid();
  }

  public boolean isAlive() {
    return osProcess != null && osProcess.isAlive();
  }

  /// Waits up to `maxWait` until a chunk of output matches `matcher`, returning `false` if the
  /// deadline expires or the process exits before matching.
  public boolean waitUntil(Duration maxWait, Predicate<String> matcher) {
    long deadline = System.nanoTime() + maxWait.toNanos();
    while (true) {
      long remaining = deadline - System.nanoTime();
      if (remaining <= 0) {
        return false;
      }
      try {
        String chunk = chunks.poll(Math.min(remaining, 50_000_000L), TimeUnit.NANOSECONDS);
        if (chunk != null) {
          if (matcher.test(chunk)) {
            return true;
          }
        } else if (!isAlive() && chunks.isEmpty()) {
          return false;
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
  }

  /// Stops the process gracefully (sending `SIGTERM` on Unix), waiting up to `grace` before
  /// forcibly terminating the process tree, and returns the resulting [ProcessResult].
  public ProcessResult stop(Duration grace) {
    if (osProcess == null) {
      return waitForResult();
    }
    osProcess.descendants().forEach(ProcessHandle::destroy);
    osProcess.destroy();
    try {
      boolean exited = osProcess.waitFor(Math.max(1L, grace.toMillis()), TimeUnit.MILLISECONDS);
      if (!exited) {
        destroyTree(osProcess);
        osProcess.waitFor(5, TimeUnit.SECONDS);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      destroyTree(osProcess);
    }
    joinPumps();
    int code = osProcess.isAlive() ? -1 : osProcess.exitValue();
    return snapshot(code);
  }

  /// Waits for the process to exit, enforcing configured total and idle timeouts.
  public ProcessResult waitForResult() {
    if (fakedError != null) {
      throw fakedError;
    }
    if (fakedResult != null) {
      return ensureSuccessful ? fakedResult.ensureSuccessful() : fakedResult;
    }
    Process proc = osProcess;
    if (proc == null) {
      throw new IllegalStateException("missing OS process");
    }
    boolean hasTotal = !timeout.isZero() && !timeout.isNegative();
    boolean hasIdle = idleTimeout != null && !idleTimeout.isZero() && !idleTimeout.isNegative();
    long totalDeadline = hasTotal ? System.nanoTime() + timeout.toNanos() : Long.MAX_VALUE;
    long idleNanos = hasIdle ? idleTimeout.toNanos() : Long.MAX_VALUE;

    try {
      while (true) {
        if (!hasTotal && !hasIdle) {
          int code = proc.waitFor();
          joinPumps();
          ProcessResult result = snapshot(code);
          return ensureSuccessful ? result.ensureSuccessful() : result;
        }
        long now = System.nanoTime();
        if (hasTotal && now >= totalDeadline) {
          destroyTree(proc);
          joinPumps();
          throw new ProcessTimeoutException(snapshot(-1), false);
        }
        if (hasIdle && (now - lastOutputNanos.get()) >= idleNanos) {
          destroyTree(proc);
          joinPumps();
          throw new ProcessTimeoutException(snapshot(-1), true);
        }
        long stepMs = 25L;
        if (hasTotal) {
          stepMs = Math.min(stepMs, Math.max(1L, (totalDeadline - now) / 1_000_000L));
        }
        if (proc.waitFor(stepMs, TimeUnit.MILLISECONDS)) {
          joinPumps();
          ProcessResult result = snapshot(proc.exitValue());
          return ensureSuccessful ? result.ensureSuccessful() : result;
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      destroyTree(proc);
      joinPumps();
      throw new ProcessStartException("interrupted while waiting for process " + commandLine, e);
    }
  }

  private void pump(InputStream in, OutputKind kind, ByteArrayOutputStream target) {
    byte[] buf = new byte[4096];
    try (InputStream stream = in) {
      int n;
      while ((n = stream.read(buf)) != -1) {
        lastOutputNanos.set(System.nanoTime());
        byte[] copy = new byte[n];
        System.arraycopy(buf, 0, copy, 0, n);
        if (!quietly) {
          synchronized (target) {
            target.write(copy, 0, n);
          }
        }
        chunks.offer(new String(copy, StandardCharsets.UTF_8));
        if (listener != null) {
          listener.accept(new OutputChunk(kind, copy));
        }
      }
    } catch (IOException ignored) {
      // stream closed when process terminates
    }
  }

  private void joinPumps() {
    done.set(true);
    try {
      if (stdoutThread != null) {
        stdoutThread.join(2000);
      }
      if (stderrThread != null) {
        stderrThread.join(2000);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private ProcessResult snapshot(int exitCode) {
    byte[] out;
    byte[] err;
    synchronized (stdoutBuf) {
      out = quietly ? new byte[0] : stdoutBuf.toByteArray();
    }
    synchronized (stderrBuf) {
      err = quietly ? new byte[0] : stderrBuf.toByteArray();
    }
    return new ProcessResult(commandLine, exitCode, out, err);
  }

  private static void destroyTree(Process proc) {
    proc.descendants().forEach(ProcessHandle::destroyForcibly);
    proc.destroyForcibly();
  }
}
