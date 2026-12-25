package dev.tarva.storage;

import dev.tarva.aws.AwsSigV4;
import dev.tarva.crypt.Encrypter;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// Local filesystem [StorageDisk] rooted strictly inside a configured base directory (rejecting
/// path traversal), with atomic writes, POSIX visibility permissions, and HMAC-signed temporary
/// URLs.
public final class LocalDisk implements StorageDisk {

  private static final Set<PosixFilePermission> PUBLIC_PERMS =
      EnumSet.of(
          PosixFilePermission.OWNER_READ,
          PosixFilePermission.OWNER_WRITE,
          PosixFilePermission.GROUP_READ,
          PosixFilePermission.OTHERS_READ);

  private static final Set<PosixFilePermission> PRIVATE_PERMS =
      EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);

  private final String name;
  private final Path root;
  private final String baseUrl;
  private final InstantSource clock;

  public LocalDisk(Path root, String baseUrl, InstantSource clock) {
    this("local", root, baseUrl, clock);
  }

  public LocalDisk(String name, Path root, String baseUrl, InstantSource clock) {
    this.name = name;
    this.root = root.toAbsolutePath().normalize();
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.clock = clock;
  }

  public Path root() {
    return root;
  }

  @Override
  public String diskName() {
    return name;
  }

  @Override
  public void put(String path, byte[] contents, Visibility visibility) {
    String clean = StoragePath.normalizeFile(path);
    Path target = resolveContained(clean);
    try {
      Path parent = target.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Path tmp = parent.resolve(".lj-" + UUID.randomUUID() + ".tmp");
      try {
        Files.write(tmp, contents);
        applyVisibility(tmp, visibility);
        try {
          Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
          Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
      } catch (IOException e) {
        Files.deleteIfExists(tmp);
        throw e;
      }
    } catch (IOException e) {
      throw new StorageException("failed to write file '" + clean + "'", e);
    }
  }

  @Override
  public void putStream(
      String path,
      InputStream stream,
      long contentLength,
      @Nullable String contentType,
      Visibility visibility) {
    String clean = StoragePath.normalizeFile(path);
    Path target = resolveContained(clean);
    try {
      Path parent = target.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Path tmp = parent.resolve(".lj-" + UUID.randomUUID() + ".tmp");
      try {
        Files.copy(stream, tmp, StandardCopyOption.REPLACE_EXISTING);
        applyVisibility(tmp, visibility);
        try {
          Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
          Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
      } catch (IOException e) {
        Files.deleteIfExists(tmp);
        throw e;
      }
    } catch (IOException e) {
      throw new StorageException("failed to stream file '" + clean + "'", e);
    }
  }

  @Override
  public @Nullable byte[] get(String path) {
    String clean = StoragePath.normalizeFile(path);
    Path target = resolveContained(clean);
    if (!Files.isRegularFile(target)) {
      return null;
    }
    try {
      return Files.readAllBytes(target);
    } catch (IOException e) {
      throw new StorageException("failed to read file '" + clean + "'", e);
    }
  }

  @Override
  public InputStream readStream(String path) {
    String clean = StoragePath.normalizeFile(path);
    Path target = resolveContained(clean);
    if (!Files.isRegularFile(target)) {
      throw new StorageFileNotFoundException(clean);
    }
    try {
      return Files.newInputStream(target);
    } catch (IOException e) {
      throw new StorageException("failed to open stream for '" + clean + "'", e);
    }
  }

  @Override
  public boolean exists(String path) {
    Path target = resolveContained(StoragePath.normalizeFile(path));
    return Files.isRegularFile(target);
  }

  @Override
  public boolean delete(String path) {
    String clean = StoragePath.normalizeFile(path);
    Path target = resolveContained(clean);
    try {
      return Files.isRegularFile(target) && Files.deleteIfExists(target);
    } catch (IOException e) {
      throw new StorageException("failed to delete file '" + clean + "'", e);
    }
  }

  @Override
  public void copy(String from, String to) {
    String srcClean = StoragePath.normalizeFile(from);
    String dstClean = StoragePath.normalizeFile(to);
    Path src = resolveContained(srcClean);
    if (!Files.isRegularFile(src)) {
      throw new StorageFileNotFoundException(srcClean);
    }
    Path dst = resolveContained(dstClean);
    try {
      Path parent = dst.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new StorageException("failed to copy '" + srcClean + "' to '" + dstClean + "'", e);
    }
  }

  @Override
  public void move(String from, String to) {
    String srcClean = StoragePath.normalizeFile(from);
    String dstClean = StoragePath.normalizeFile(to);
    Path src = resolveContained(srcClean);
    if (!Files.isRegularFile(src)) {
      throw new StorageFileNotFoundException(srcClean);
    }
    Path dst = resolveContained(dstClean);
    try {
      Path parent = dst.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new StorageException("failed to move '" + srcClean + "' to '" + dstClean + "'", e);
    }
  }

  @Override
  public FileMetadata metadata(String path) {
    String clean = StoragePath.normalizeFile(path);
    Path target = resolveContained(clean);
    if (!Files.isRegularFile(target)) {
      throw new StorageFileNotFoundException(clean);
    }
    try {
      long size = Files.size(target);
      Instant modified = Files.getLastModifiedTime(target).toInstant();
      String mime = StoragePath.guessMimeType(clean);
      Visibility vis = readVisibility(target);
      return new FileMetadata(clean, size, modified, mime, vis);
    } catch (IOException e) {
      throw new StorageException("failed to read metadata for '" + clean + "'", e);
    }
  }

  @Override
  public Visibility visibility(String path) {
    return metadata(path).visibility();
  }

  @Override
  public void setVisibility(String path, Visibility visibility) {
    String clean = StoragePath.normalizeFile(path);
    Path target = resolveContained(clean);
    if (!Files.isRegularFile(target)) {
      throw new StorageFileNotFoundException(clean);
    }
    try {
      applyVisibility(target, visibility);
    } catch (IOException e) {
      throw new StorageException("failed to set visibility on '" + clean + "'", e);
    }
  }

  @Override
  public List<String> files(String directory) {
    return listEntries(directory, false, false);
  }

  @Override
  public List<String> allFiles(String directory) {
    return listEntries(directory, true, false);
  }

  @Override
  public List<String> directories(String directory) {
    return listEntries(directory, false, true);
  }

  @Override
  public List<String> allDirectories(String directory) {
    return listEntries(directory, true, true);
  }

  @Override
  public void makeDirectory(String path) {
    String clean = StoragePath.normalizeDirectory(path);
    Path target = clean.isEmpty() ? root : resolveContained(clean);
    try {
      Files.createDirectories(target);
    } catch (IOException e) {
      throw new StorageException("failed to create directory '" + clean + "'", e);
    }
  }

  @Override
  public void deleteDirectory(String directory) {
    String clean = StoragePath.normalizeDirectory(directory);
    Path target = clean.isEmpty() ? root : resolveContained(clean);
    if (!Files.exists(target)) {
      return;
    }
    try (Stream<Path> walk = Files.walk(target)) {
      List<Path> paths = walk.sorted(Collections.reverseOrder()).toList();
      for (Path p : paths) {
        if (clean.isEmpty() && p.equals(root)) {
          continue;
        }
        Files.deleteIfExists(p);
      }
    } catch (IOException e) {
      throw new StorageException("failed to delete directory '" + clean + "'", e);
    }
  }

  @Override
  public String url(String path) {
    String clean = StoragePath.normalizeFile(path);
    return baseUrl + "/" + AwsSigV4.awsEncode(clean, false);
  }

  @Override
  public String temporaryUrl(String path, Duration lifetime) {
    String clean = StoragePath.normalizeFile(path);
    return signUrl(url(clean), clean, "GET", lifetime);
  }

  @Override
  public String temporaryUploadUrl(String path, Duration lifetime, @Nullable String contentType) {
    String clean = StoragePath.normalizeFile(path);
    return signUrl(url(clean), clean, "PUT", lifetime);
  }

  /// Verifies an HMAC-signed temporary URL produced by [#temporaryUrl] or [#temporaryUploadUrl]
  /// using the active [Encrypter] and `now`. [TemporaryFiles] does this, and serves the file.
  public static boolean hasValidTemporaryUrl(
      String path, String method, long expiresEpochSeconds, String signature, Instant now) {
    if (!Encrypter.KEY.isBound()) {
      return false;
    }
    if (Instant.ofEpochSecond(expiresEpochSeconds).isBefore(now)) {
      return false;
    }
    String clean = StoragePath.normalizeFile(path);
    String payload = method + "\n" + clean + "\n" + expiresEpochSeconds;
    return Encrypter.KEY.get().verifyHmacHex(payload, signature);
  }

  /// The path part of the URLs of this disk's files, without a slash at the end.
  String urlPath() {
    String path = URI.create(baseUrl).getRawPath();
    return path == null ? "" : path;
  }

  /// Where the file is on disk; it need not exist.
  Path locate(String path) {
    return resolveContained(StoragePath.normalizeFile(path));
  }

  private String signUrl(String fileUrl, String normalizedPath, String method, Duration lifetime) {
    if (!Encrypter.KEY.isBound()) {
      throw new StorageException(
          "LocalDisk.temporaryUrl requires Encrypter (APP_KEY) to sign URLs");
    }
    long expires = clock.instant().plus(lifetime).getEpochSecond();
    String payload = method + "\n" + normalizedPath + "\n" + expires;
    String sig = Encrypter.KEY.get().hmacHex(payload);
    return fileUrl + "?expires=" + expires + "&signature=" + sig;
  }

  private List<String> listEntries(String directory, boolean recursive, boolean dirsOnly) {
    String clean = StoragePath.normalizeDirectory(directory);
    Path base = clean.isEmpty() ? root : resolveContained(clean);
    if (!Files.isDirectory(base)) {
      return List.of();
    }
    int maxDepth = recursive ? Integer.MAX_VALUE : 1;
    List<String> out = new ArrayList<>();
    try (Stream<Path> walk = Files.walk(base, maxDepth)) {
      for (Path p : (Iterable<Path>) walk::iterator) {
        if (p.equals(base)) {
          continue;
        }
        boolean matches = dirsOnly ? Files.isDirectory(p) : Files.isRegularFile(p);
        if (matches) {
          String rel = root.relativize(p).toString().replace('\\', '/');
          out.add(rel);
        }
      }
    } catch (IOException e) {
      throw new StorageException("failed to list directory '" + clean + "'", e);
    }
    Collections.sort(out);
    return List.copyOf(out);
  }

  private Path resolveContained(String normalized) {
    Path resolved = root.resolve(normalized).normalize();
    if (!resolved.startsWith(root)) {
      throw new StorageException("resolved path escapes storage root: " + normalized);
    }
    if (Files.exists(root)) {
      try {
        Path realRoot = root.toRealPath();
        Path cur = resolved;
        while (cur != null && !cur.equals(root)) {
          if (Files.isSymbolicLink(cur)) {
            if (Files.exists(cur)) {
              Path real = cur.toRealPath();
              if (!real.startsWith(realRoot)) {
                throw new StorageException("resolved symlink escapes storage root: " + normalized);
              }
            } else {
              Path rawTarget = Files.readSymbolicLink(cur);
              Path parent = cur.getParent();
              Path targetResolved =
                  rawTarget.isAbsolute() || parent == null
                      ? rawTarget.normalize()
                      : parent.resolve(rawTarget).normalize();
              if (!targetResolved.startsWith(realRoot) && !targetResolved.startsWith(root)) {
                throw new StorageException("resolved symlink escapes storage root: " + normalized);
              }
            }
          } else if (Files.exists(cur)) {
            Path real = cur.toRealPath();
            if (!real.startsWith(realRoot)) {
              throw new StorageException("resolved path escapes storage root: " + normalized);
            }
            break;
          }
          cur = cur.getParent();
        }
      } catch (IOException e) {
        throw new StorageException("failed to verify storage path '" + normalized + "'", e);
      }
    }
    return resolved;
  }

  private static void applyVisibility(Path file, Visibility visibility) throws IOException {
    try {
      Files.setPosixFilePermissions(
          file, visibility == Visibility.PUBLIC ? PUBLIC_PERMS : PRIVATE_PERMS);
    } catch (UnsupportedOperationException ignored) {
      // Non-POSIX filesystem (e.g. Windows).
    }
  }

  private static Visibility readVisibility(Path file) {
    try {
      Set<PosixFilePermission> perms = Files.getPosixFilePermissions(file);
      return perms.contains(PosixFilePermission.OTHERS_READ)
          ? Visibility.PUBLIC
          : Visibility.PRIVATE;
    } catch (UnsupportedOperationException | IOException ignored) {
      return Visibility.PRIVATE;
    }
  }
}
