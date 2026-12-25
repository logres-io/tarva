package dev.tarva.storage;

import dev.tarva.aws.AwsSigV4;
import dev.tarva.crypt.Encrypter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Thread-safe in-memory [StorageDisk] ideal for tests ([StorageFake]) and ephemeral storage.
public final class MemoryDisk implements StorageDisk {

  private final String name;
  private final String baseUrl;
  private final InstantSource clock;
  private final ConcurrentHashMap<String, MemoryFileEntry> files = new ConcurrentHashMap<>();
  private final Set<String> explicitDirs = ConcurrentHashMap.newKeySet();

  public MemoryDisk(InstantSource clock) {
    this("memory", "/storage", clock);
  }

  public MemoryDisk(String name, String baseUrl, InstantSource clock) {
    this.name = name;
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.clock = clock;
  }

  @Override
  public String diskName() {
    return name;
  }

  @Override
  public void put(String path, byte[] contents, Visibility visibility) {
    String clean = StoragePath.normalizeFile(path);
    files.put(
        clean,
        new MemoryFileEntry(
            contents.clone(), clock.instant(), StoragePath.guessMimeType(clean), visibility));
  }

  @Override
  public void putStream(
      String path,
      InputStream stream,
      long contentLength,
      @Nullable String contentType,
      Visibility visibility) {
    String clean = StoragePath.normalizeFile(path);
    try {
      byte[] data = stream.readAllBytes();
      String mime =
          contentType == null || contentType.isBlank()
              ? StoragePath.guessMimeType(clean)
              : contentType;
      files.put(clean, new MemoryFileEntry(data, clock.instant(), mime, visibility));
    } catch (IOException e) {
      throw new StorageException("failed to read input stream for " + clean, e);
    }
  }

  @Override
  public @Nullable byte[] get(String path) {
    String clean = StoragePath.normalizeFile(path);
    MemoryFileEntry entry = files.get(clean);
    return entry == null ? null : entry.data().clone();
  }

  @Override
  public InputStream readStream(String path) {
    return new ByteArrayInputStream(getOrFail(path));
  }

  @Override
  public boolean exists(String path) {
    return files.containsKey(StoragePath.normalizeFile(path));
  }

  @Override
  public boolean delete(String path) {
    return files.remove(StoragePath.normalizeFile(path)) != null;
  }

  @Override
  public void copy(String from, String to) {
    String src = StoragePath.normalizeFile(from);
    String dst = StoragePath.normalizeFile(to);
    MemoryFileEntry entry = files.get(src);
    if (entry == null) {
      throw new StorageFileNotFoundException(src);
    }
    files.put(
        dst,
        new MemoryFileEntry(
            entry.data().clone(), clock.instant(), entry.contentType(), entry.visibility()));
  }

  @Override
  public void move(String from, String to) {
    copy(from, to);
    delete(from);
  }

  @Override
  public FileMetadata metadata(String path) {
    String clean = StoragePath.normalizeFile(path);
    MemoryFileEntry entry = files.get(clean);
    if (entry == null) {
      throw new StorageFileNotFoundException(clean);
    }
    return new FileMetadata(
        clean, entry.data().length, entry.lastModified(), entry.contentType(), entry.visibility());
  }

  @Override
  public Visibility visibility(String path) {
    return metadata(path).visibility();
  }

  @Override
  public void setVisibility(String path, Visibility visibility) {
    String clean = StoragePath.normalizeFile(path);
    MemoryFileEntry updated =
        files.computeIfPresent(
            clean,
            (k, v) -> new MemoryFileEntry(v.data(), v.lastModified(), v.contentType(), visibility));
    if (updated == null) {
      throw new StorageFileNotFoundException(clean);
    }
  }

  @Override
  public List<String> files(String directory) {
    String dir = StoragePath.normalizeDirectory(directory);
    String prefix = dir.isEmpty() ? "" : dir + "/";
    List<String> out = new ArrayList<>();
    for (String key : files.keySet()) {
      if (key.startsWith(prefix)) {
        String rest = key.substring(prefix.length());
        if (!rest.isEmpty() && rest.indexOf('/') < 0) {
          out.add(key);
        }
      }
    }
    Collections.sort(out);
    return List.copyOf(out);
  }

  @Override
  public List<String> allFiles(String directory) {
    String dir = StoragePath.normalizeDirectory(directory);
    String prefix = dir.isEmpty() ? "" : dir + "/";
    List<String> out = new ArrayList<>();
    for (String key : files.keySet()) {
      if (prefix.isEmpty() || key.startsWith(prefix)) {
        out.add(key);
      }
    }
    Collections.sort(out);
    return List.copyOf(out);
  }

  @Override
  public List<String> directories(String directory) {
    String dir = StoragePath.normalizeDirectory(directory);
    String prefix = dir.isEmpty() ? "" : dir + "/";
    TreeSet<String> dirs = new TreeSet<>();
    for (String key : files.keySet()) {
      if (key.startsWith(prefix)) {
        String rest = key.substring(prefix.length());
        int slash = rest.indexOf('/');
        if (slash > 0) {
          dirs.add(prefix + rest.substring(0, slash));
        }
      }
    }
    for (String explicit : explicitDirs) {
      if (explicit.startsWith(prefix)) {
        String rest = explicit.substring(prefix.length());
        if (!rest.isEmpty()) {
          int slash = rest.indexOf('/');
          dirs.add(slash < 0 ? explicit : prefix + rest.substring(0, slash));
        }
      }
    }
    return List.copyOf(dirs);
  }

  @Override
  public List<String> allDirectories(String directory) {
    String dir = StoragePath.normalizeDirectory(directory);
    String prefix = dir.isEmpty() ? "" : dir + "/";
    TreeSet<String> dirs = new TreeSet<>();
    for (String key : files.keySet()) {
      if (key.startsWith(prefix)) {
        collectParentDirs(key, prefix, dirs);
      }
    }
    for (String explicit : explicitDirs) {
      if (explicit.startsWith(prefix) && !explicit.equals(dir)) {
        dirs.add(explicit);
        collectParentDirs(explicit, prefix, dirs);
      }
    }
    return List.copyOf(dirs);
  }

  @Override
  public void makeDirectory(String path) {
    String clean = StoragePath.normalizeDirectory(path);
    if (!clean.isEmpty()) {
      explicitDirs.add(clean);
    }
  }

  @Override
  public void deleteDirectory(String directory) {
    String dir = StoragePath.normalizeDirectory(directory);
    if (dir.isEmpty()) {
      files.clear();
      explicitDirs.clear();
      return;
    }
    String prefix = dir + "/";
    for (Map.Entry<String, MemoryFileEntry> e : new LinkedHashSet<>(files.entrySet())) {
      if (e.getKey().startsWith(prefix)) {
        files.remove(e.getKey());
      }
    }
    explicitDirs.removeIf(d -> d.equals(dir) || d.startsWith(prefix));
  }

  @Override
  public String url(String path) {
    String clean = StoragePath.normalizeFile(path);
    return baseUrl + "/" + AwsSigV4.awsEncode(clean, false);
  }

  @Override
  public String temporaryUrl(String path, Duration lifetime) {
    return signLocalStyleUrl(url(path), StoragePath.normalizeFile(path), "GET", lifetime, clock.instant());
  }

  @Override
  public String temporaryUploadUrl(String path, Duration lifetime, @Nullable String contentType) {
    return signLocalStyleUrl(url(path), StoragePath.normalizeFile(path), "PUT", lifetime, clock.instant());
  }

  static String signLocalStyleUrl(
      String baseFileUrl, String normalizedPath, String method, Duration lifetime, Instant now) {
    long expires = now.plus(lifetime).getEpochSecond();
    String payload = method + "\n" + normalizedPath + "\n" + expires;
    String sig =
        Encrypter.KEY.isBound()
            ? Encrypter.KEY.get().hmacHex(payload)
            : Integer.toHexString(payload.hashCode());
    return baseFileUrl + "?expires=" + expires + "&signature=" + sig;
  }

  private static void collectParentDirs(String path, String prefix, Set<String> out) {
    int idx = path.indexOf('/', prefix.length());
    while (idx > 0) {
      out.add(path.substring(0, idx));
      idx = path.indexOf('/', idx + 1);
    }
  }
}
