package io.belac.larajava.storage;

import io.belac.larajava.foundation.Application;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Per-application storage fake for tests, matching Laravel's `Storage::fake()`. Replaces the
/// target disk with an isolated [MemoryDisk] and restores the original disk on [#close()].
public final class StorageFake implements AutoCloseable {

  private final StorageManager manager;
  private final String diskName;
  private final MemoryDisk fakeDisk;
  private final @Nullable StorageDisk previous;

  private StorageFake(
      StorageManager manager,
      String diskName,
      MemoryDisk fakeDisk,
      @Nullable StorageDisk previous) {
    this.manager = manager;
    this.diskName = diskName;
    this.fakeDisk = fakeDisk;
    this.previous = previous;
  }

  /// Replaces the application's default storage disk with a fresh isolated [MemoryDisk].
  public static StorageFake on(Application app) {
    StorageManager manager = resolve(app);
    return on(app, manager.defaultDiskName());
  }

  /// Replaces the named storage disk `diskName` with a fresh isolated [MemoryDisk].
  public static StorageFake on(Application app, String diskName) {
    StorageManager manager = resolve(app);
    MemoryDisk mem = new MemoryDisk(diskName, "/storage/" + diskName, app.clock());
    StorageDisk previous = manager.swapDisk(diskName, mem);
    return new StorageFake(manager, diskName, mem, previous);
  }

  private static StorageManager resolve(Application app) {
    StorageManager[] holder = new StorageManager[1];
    app.run(() -> holder[0] = StorageManager.KEY.get());
    return holder[0];
  }

  public MemoryDisk disk() {
    return fakeDisk;
  }

  public void assertExists(String path) {
    if (!fakeDisk.exists(path)) {
      throw new AssertionError("expected file '" + path + "' to exist on disk '" + diskName + "'");
    }
  }

  public void assertMissing(String path) {
    if (fakeDisk.exists(path)) {
      throw new AssertionError(
          "expected file '" + path + "' to be missing on disk '" + diskName + "'");
    }
  }

  public void assertDirectoryEmpty(String directory) {
    List<String> files = fakeDisk.allFiles(directory);
    if (!files.isEmpty()) {
      throw new AssertionError(
          "expected directory '"
              + directory
              + "' to be empty on disk '"
              + diskName
              + "', found "
              + files.size()
              + " files");
    }
  }

  public void assertCount(String directory, int expected) {
    int actual = fakeDisk.allFiles(directory).size();
    if (actual != expected) {
      throw new AssertionError(
          "expected "
              + expected
              + " files in '"
              + directory
              + "' on disk '"
              + diskName
              + "', got "
              + actual);
    }
  }

  @Override
  public void close() {
    manager.restoreDisk(diskName, previous);
  }
}
