package io.belac.larajava.storage;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// File storage backend (`local`, `memory`, `s3`, or custom disks).
public interface StorageDisk {

  String diskName();

  void put(String path, byte[] contents, Visibility visibility);

  default void put(String path, byte[] contents) {
    put(path, contents, Visibility.PRIVATE);
  }

  default void putString(String path, String contents) {
    put(path, contents.getBytes(StandardCharsets.UTF_8), Visibility.PRIVATE);
  }

  default void putString(String path, String contents, Visibility visibility) {
    put(path, contents.getBytes(StandardCharsets.UTF_8), visibility);
  }

  void putStream(
      String path,
      InputStream stream,
      long contentLength,
      @Nullable String contentType,
      Visibility visibility);

  default void putStream(String path, InputStream stream, long contentLength) {
    putStream(path, stream, contentLength, null, Visibility.PRIVATE);
  }

  @Nullable byte[] get(String path);

  default byte[] getOrFail(String path) {
    byte[] data = get(path);
    if (data == null) {
      throw new StorageFileNotFoundException(path);
    }
    return data;
  }

  default @Nullable String getString(String path) {
    byte[] data = get(path);
    return data == null ? null : new String(data, StandardCharsets.UTF_8);
  }

  InputStream readStream(String path);

  boolean exists(String path);

  default boolean missing(String path) {
    return !exists(path);
  }

  boolean delete(String path);

  default long delete(List<String> paths) {
    long removed = 0;
    for (String p : paths) {
      if (delete(p)) {
        removed++;
      }
    }
    return removed;
  }

  void copy(String from, String to);

  void move(String from, String to);

  FileMetadata metadata(String path);

  default long size(String path) {
    return metadata(path).size();
  }

  default Instant lastModified(String path) {
    return metadata(path).lastModified();
  }

  default String mimeType(String path) {
    return metadata(path).contentType();
  }

  Visibility visibility(String path);

  void setVisibility(String path, Visibility visibility);

  /// Direct files inside `directory` (non-recursive), sorted ascending.
  List<String> files(String directory);

  /// All files inside `directory` recursively, sorted ascending.
  List<String> allFiles(String directory);

  /// Direct subdirectories inside `directory` (non-recursive), sorted ascending.
  List<String> directories(String directory);

  /// All subdirectories inside `directory` recursively, sorted ascending.
  List<String> allDirectories(String directory);

  void makeDirectory(String path);

  void deleteDirectory(String directory);

  String url(String path);

  String temporaryUrl(String path, Duration lifetime);

  String temporaryUploadUrl(String path, Duration lifetime, @Nullable String contentType);
}
