package dev.tarva.http;

import dev.tarva.json.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.Optional;

/// File-backed [MaintenanceStore] that persists a JSON payload atomically (write to sibling temp
/// file + move), matching Laravel's `storage/framework/down`.
public final class FileMaintenanceStore implements MaintenanceStore {

  public static final Path DEFAULT_PATH = Path.of("storage", "framework", "down");

  private final Path path;

  public FileMaintenanceStore(Path path) {
    this.path = Objects.requireNonNull(path, "path");
  }

  public Path path() {
    return path;
  }

  @Override
  public void put(MaintenanceState.Payload payload) {
    Objects.requireNonNull(payload, "payload");
    byte[] bytes = Json.bytes(payload);
    Path target = path.toAbsolutePath().normalize();
    Path parent = target.getParent();
    Path tmp = null;
    try {
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Path dir = parent != null ? parent : Path.of(".").toAbsolutePath().normalize();
      tmp = Files.createTempFile(dir, target.getFileName().toString() + ".", ".tmp");
      Files.write(tmp, bytes);
      try {
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
      }
      tmp = null;
    } catch (IOException e) {
      throw new UncheckedIOException("failed to write maintenance file " + target, e);
    } finally {
      if (tmp != null) {
        try {
          Files.deleteIfExists(tmp);
        } catch (IOException ignored) {
          // Best-effort temp-file cleanup.
        }
      }
    }
  }

  @Override
  public Optional<MaintenanceState.Payload> get() {
    if (!Files.exists(path)) {
      return Optional.empty();
    }
    try {
      byte[] bytes = Files.readAllBytes(path);
      return Optional.of(Json.read(bytes, MaintenanceState.Payload.class));
    } catch (NoSuchFileException e) {
      return Optional.empty();
    } catch (IOException e) {
      throw new UncheckedIOException("failed to read maintenance file " + path, e);
    }
  }

  @Override
  public void delete() {
    try {
      Files.deleteIfExists(path);
    } catch (IOException e) {
      throw new UncheckedIOException("failed to delete maintenance file " + path, e);
    }
  }

  @Override
  public boolean isDown() {
    return Files.isRegularFile(path);
  }
}
