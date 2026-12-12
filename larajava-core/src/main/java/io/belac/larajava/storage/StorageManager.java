package io.belac.larajava.storage;

import io.belac.larajava.config.Config;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/// Manages named [StorageDisk]s (`local`, `memory`, `s3`, and custom disks), bound via
/// [StorageManager#KEY].
public final class StorageManager {

  public static final ServiceKey<StorageManager> KEY = ServiceKey.create("storage");

  private final String defaultDisk;
  private final ConcurrentHashMap<String, StorageDisk> disks = new ConcurrentHashMap<>();

  public StorageManager(String defaultDisk) {
    this.defaultDisk = defaultDisk;
  }

  public static StorageManager boot(BootContext ctx) {
    Config cfg = ctx.config();
    String defaultDisk = cfg.string("filesystem.disk", "local");
    StorageManager manager = new StorageManager(defaultDisk);

    Path localRoot = Path.of(cfg.string("filesystem.local.root", "storage/app"));
    String localUrl = cfg.string("filesystem.local.url", "/storage");
    manager.register("local", new LocalDisk("local", localRoot, localUrl, ctx.clock()));
    manager.register("memory", new MemoryDisk("memory", localUrl, ctx.clock()));

    S3Config s3 = S3Config.fromConfig(cfg);
    if (s3 != null) {
      manager.register("s3", new S3Disk("s3", s3, ctx.clock()));
    }
    return manager;
  }

  public StorageManager register(String name, StorageDisk disk) {
    disks.put(name, disk);
    return this;
  }

  public String defaultDiskName() {
    return defaultDisk;
  }

  public StorageDisk disk() {
    return disk(defaultDisk);
  }

  public StorageDisk disk(String name) {
    StorageDisk d = disks.get(name);
    if (d == null) {
      throw new IllegalStateException(
          "storage disk '" + name + "' is not configured (available: " + disks.keySet() + ")");
    }
    return d;
  }

  @Nullable StorageDisk swapDisk(String name, StorageDisk replacement) {
    return disks.put(name, replacement);
  }

  void restoreDisk(String name, @Nullable StorageDisk previous) {
    if (previous == null) {
      disks.remove(name);
    } else {
      disks.put(name, previous);
    }
  }
}
