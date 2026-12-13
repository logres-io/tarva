package io.belac.larajava.logging;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

/// Appends log lines to a single file (`LOG_CHANNEL=file` / `single`), creating parent directories
/// on first write.
final class FileLogSink implements LogSink {

  private final Path path;
  private boolean dirReady;

  FileLogSink(Path path) {
    this.path = path;
  }

  @Override
  public void write(byte[] line, Instant now) throws IOException {
    if (!dirReady) {
      Path parent = path.toAbsolutePath().getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      dirReady = true;
    }
    Files.write(path, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
  }
}
