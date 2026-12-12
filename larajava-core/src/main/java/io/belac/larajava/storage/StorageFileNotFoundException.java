package io.belac.larajava.storage;

/// Raised when a requested file does not exist on a [StorageDisk].
public final class StorageFileNotFoundException extends StorageException {

  private static final long serialVersionUID = 1L;

  public StorageFileNotFoundException(String path) {
    super("file not found: " + path);
  }
}
