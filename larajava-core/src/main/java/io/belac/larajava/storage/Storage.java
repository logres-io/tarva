package io.belac.larajava.storage;

import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Static facade forwarding to the active [StorageManager], matching Laravel's `Storage::` facade.
public final class Storage {

  private Storage() {}

  public static StorageManager manager() {
    return StorageManager.KEY.get();
  }

  public static StorageDisk disk() {
    return manager().disk();
  }

  public static StorageDisk disk(String name) {
    return manager().disk(name);
  }

  public static void put(String path, byte[] contents) {
    disk().put(path, contents);
  }

  public static void put(String path, byte[] contents, Visibility visibility) {
    disk().put(path, contents, visibility);
  }

  public static void putString(String path, String contents) {
    disk().putString(path, contents);
  }

  public static void putStream(String path, InputStream stream, long contentLength) {
    disk().putStream(path, stream, contentLength);
  }

  public static @Nullable byte[] get(String path) {
    return disk().get(path);
  }

  public static byte[] getOrFail(String path) {
    return disk().getOrFail(path);
  }

  public static @Nullable String getString(String path) {
    return disk().getString(path);
  }

  public static InputStream readStream(String path) {
    return disk().readStream(path);
  }

  public static boolean exists(String path) {
    return disk().exists(path);
  }

  public static boolean missing(String path) {
    return disk().missing(path);
  }

  public static boolean delete(String path) {
    return disk().delete(path);
  }

  public static long delete(List<String> paths) {
    return disk().delete(paths);
  }

  public static void copy(String from, String to) {
    disk().copy(from, to);
  }

  public static void move(String from, String to) {
    disk().move(from, to);
  }

  public static FileMetadata metadata(String path) {
    return disk().metadata(path);
  }

  public static long size(String path) {
    return disk().size(path);
  }

  public static Instant lastModified(String path) {
    return disk().lastModified(path);
  }

  public static String mimeType(String path) {
    return disk().mimeType(path);
  }

  public static Visibility visibility(String path) {
    return disk().visibility(path);
  }

  public static void setVisibility(String path, Visibility visibility) {
    disk().setVisibility(path, visibility);
  }

  public static List<String> files(String directory) {
    return disk().files(directory);
  }

  public static List<String> allFiles(String directory) {
    return disk().allFiles(directory);
  }

  public static List<String> directories(String directory) {
    return disk().directories(directory);
  }

  public static List<String> allDirectories(String directory) {
    return disk().allDirectories(directory);
  }

  public static void makeDirectory(String path) {
    disk().makeDirectory(path);
  }

  public static void deleteDirectory(String directory) {
    disk().deleteDirectory(directory);
  }

  public static String url(String path) {
    return disk().url(path);
  }

  public static String temporaryUrl(String path, Duration lifetime) {
    return disk().temporaryUrl(path, lifetime);
  }

  public static String temporaryUploadUrl(
      String path, Duration lifetime, @Nullable String contentType) {
    return disk().temporaryUploadUrl(path, lifetime, contentType);
  }
}
