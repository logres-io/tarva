package io.belac.larajava.logging;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// Daily rotating file sink (`LOG_CHANNEL=daily`): writes `<stem>-YYYY-MM-DD.<ext>` using the
/// logger's UTC clock and prunes older daily log files beyond `retainDays`.
final class DailyFileLogSink implements LogSink {

  private final Path directory;
  private final String prefix;
  private final String suffix;
  private final int retainDays;
  private @Nullable LocalDate lastPrunedDate;

  DailyFileLogSink(Path basePath, int retainDays) {
    Path abs = basePath.toAbsolutePath();
    this.directory = abs.getParent() != null ? abs.getParent() : Path.of(".");
    String fileName = abs.getFileName().toString();
    int dot = fileName.lastIndexOf('.');
    if (dot > 0) {
      this.prefix = fileName.substring(0, dot) + "-";
      this.suffix = fileName.substring(dot);
    } else {
      this.prefix = fileName + "-";
      this.suffix = ".log";
    }
    this.retainDays = Math.max(1, retainDays);
  }

  @Override
  public void write(byte[] line, Instant now) throws IOException {
    LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
    Files.createDirectories(directory);
    Path target = directory.resolve(prefix + today + suffix);
    Files.write(target, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    if (!today.equals(lastPrunedDate)) {
      lastPrunedDate = today;
      prune(today.minusDays(retainDays));
    }
  }

  private void prune(LocalDate cutoff) {
    try (Stream<Path> files = Files.list(directory)) {
      files.forEach(p -> {
        String name = p.getFileName().toString();
        if (!name.startsWith(prefix) || !name.endsWith(suffix)) {
          return;
        }
        String datePart = name.substring(prefix.length(), name.length() - suffix.length());
        try {
          LocalDate fileDate = LocalDate.parse(datePart);
          if (fileDate.isBefore(cutoff)) {
            Files.deleteIfExists(p);
          }
        } catch (RuntimeException | IOException ignored) {
        }
      });
    } catch (IOException ignored) {
    }
  }
}
