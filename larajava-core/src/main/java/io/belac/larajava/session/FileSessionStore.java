package io.belac.larajava.session;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// File-backed session store writing one file per session atomically into a directory.
public final class FileSessionStore implements SessionStore {

  private final Path directory;
  private final InstantSource clock;

  public FileSessionStore(Path directory, InstantSource clock) {
    this.directory = directory;
    this.clock = clock;
  }

  @Override
  public @Nullable String read(String id, Duration lifetime) {
    Path file = sessionFile(id);
    if (file == null || !Files.isRegularFile(file)) {
      return null;
    }
    try {
      Instant modified = Files.getLastModifiedTime(file).toInstant();
      if (modified.plus(lifetime).isBefore(clock.instant())) {
        Files.deleteIfExists(file);
        return null;
      }
      return Files.readString(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      return null;
    }
  }

  @Override
  public void write(
      String id,
      String payload,
      Duration lifetime,
      SessionIdentity identity,
      boolean existing) {
    Path file = sessionFile(id);
    if (file == null) {
      throw new IllegalArgumentException("invalid session id");
    }
    if (existing && !Files.exists(file)) {
      return;
    }
    try {
      Files.createDirectories(directory);
      Path tmp = Files.createTempFile(directory, ".sess-", ".tmp");
      try {
        Files.writeString(tmp, payload, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(tmp, FileTime.from(clock.instant()));
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (IOException e) {
        Files.deleteIfExists(tmp);
        throw e;
      }
    } catch (IOException e) {
      throw new UncheckedIOException("failed to write session file", e);
    }
  }

  @Override
  public void destroy(String id) {
    Path file = sessionFile(id);
    if (file == null) {
      return;
    }
    try {
      Files.deleteIfExists(file);
    } catch (IOException ignored) {
      // already gone or unreadable
    }
  }

  @Override
  public void collectGarbage(Duration lifetime) {
    if (!Files.isDirectory(directory)) {
      return;
    }
    Instant cutoff = clock.instant().minus(lifetime);
    try (Stream<Path> files = Files.list(directory)) {
      for (Path p : (Iterable<Path>) files::iterator) {
        if (!Files.isRegularFile(p) || p.getFileName().toString().startsWith(".")) {
          continue;
        }
        try {
          if (Files.getLastModifiedTime(p).toInstant().isBefore(cutoff)) {
            Files.deleteIfExists(p);
          }
        } catch (IOException ignored) {
          // skip concurrently removed file
        }
      }
    } catch (IOException ignored) {
      // directory unreadable
    }
  }

  private @Nullable Path sessionFile(String id) {
    if (!isValidId(id)) {
      return null;
    }
    return directory.resolve(id);
  }

  private static boolean isValidId(String id) {
    if (id.length() < 16 || id.length() > 128) {
      return false;
    }
    for (int i = 0; i < id.length(); i++) {
      char c = id.charAt(i);
      boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
          || (c >= '0' && c <= '9') || c == '-' || c == '_';
      if (!ok) {
        return false;
      }
    }
    return true;
  }
}
