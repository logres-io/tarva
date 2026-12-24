import assert from "node:assert/strict";
import { mkdtemp, readdir, rm } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import {
  BroadcastFake,
  EventFake,
  FeatureFake,
  LocalDisk,
  MemoryDisk,
  StorageFake,
} from "@tarvajs/async";

describe("@tarvajs/async — Wave 3A: EventFake, BroadcastFake, FeatureFake, StorageFake, and expanded StorageDisk", () => {
  it("supports EventFake, BroadcastFake, FeatureFake, and StorageFake assertions", async () => {
    // EventFake
    const events = new EventFake();
    events.assertNothingDispatched();
    await events.dispatch("order.placed", { id: 1, total: 50 });
    await events.dispatch("order.placed", { id: 2, total: 120 });

    events.assertDispatched("order.placed");
    events.assertDispatched("order.placed", 2);
    events.assertDispatched("order.placed", (p) => (p as { total: number }).total > 100);
    events.assertDispatchedTimes("order.placed", 2);
    events.assertNotDispatched("order.cancelled");
    events.assertNotDispatched("order.placed", (p) => (p as { id: number }).id === 99);
    assert.equal(events.dispatchedFor("order.placed").length, 2);
    assert.throws(() => events.assertNothingDispatched());
    assert.throws(() => events.assertDispatchedTimes("order.placed", 1));
    assert.throws(() => events.assertNotDispatched("order.placed"));
    events.reset();
    events.assertNothingDispatched();

    // Partial EventFake (only fakes listed events, invokes listeners for others)
    const partial = new EventFake(["faked.event"]);
    let realRan = 0;
    partial.listen("real.event", () => {
      realRan++;
    });
    await partial.dispatch("real.event", { ok: true });
    await partial.dispatch("faked.event", { ok: true });
    assert.equal(realRan, 1);
    partial.assertDispatched("faked.event", 1);
    partial.assertNotDispatched("real.event");

    // BroadcastFake
    const broadcast = new BroadcastFake();
    broadcast.assertNothingBroadcasted();
    await broadcast.publish("orders.1", "OrderShipped", { tracking: "TRK1" });
    await broadcast.publish("orders.1", "OrderShipped", { tracking: "TRK2" });
    broadcast.assertBroadcasted("orders.1", "OrderShipped");
    broadcast.assertBroadcasted(
      "orders.1",
      "OrderShipped",
      (d) => (d as { tracking: string }).tracking === "TRK2",
    );
    broadcast.assertBroadcastedTimes("orders.1", "OrderShipped", 2);
    broadcast.assertNotBroadcasted("orders.2");
    broadcast.assertNotBroadcasted("orders.1", "OrderCancelled");
    assert.throws(() => broadcast.assertNothingBroadcasted());
    assert.throws(() => broadcast.assertBroadcastedTimes("orders.1", "OrderShipped", 1));
    broadcast.reset();
    broadcast.assertNothingBroadcasted();

    // FeatureFake
    const features = new FeatureFake({ "new-ui": true, "legacy-mode": false });
    await features.assertActive("new-ui");
    await features.assertInactive("legacy-mode");
    features.assertNotChecked("new-ui");

    assert.equal(await features.active("new-ui"), true);
    assert.equal(await features.active("new-ui"), true);
    features.assertChecked("new-ui", 2);
    features.set("legacy-mode", true, "tenant-a");
    await features.assertActive("legacy-mode", undefined, "tenant-a");
    assert.throws(() => features.assertChecked("new-ui", 1));
    features.reset();
    features.assertNotChecked("new-ui");

    // StorageFake
    const storage = new StorageFake();
    await storage.assertDirectoryEmpty();
    await storage.put("avatars/1.txt", "ada");
    await storage.assertExists("avatars/1.txt");
    await storage.assertExists("avatars/1.txt", "ada");
    await storage.assertMissing("avatars/2.txt");
    await storage.assertCount("avatars", 1);
    await assert.rejects(storage.assertExists("avatars/1.txt", "wrong"));
    await assert.rejects(storage.assertDirectoryEmpty("avatars"));
    storage.reset();
    await storage.assertDirectoryEmpty();
  });

  it("supports copy, move, files, directories, size, makeDirectory, deleteDirectory, path-traversal guard, and atomic writes on MemoryDisk and LocalDisk", async () => {
    const exerciseDisk = async (disk: MemoryDisk | LocalDisk) => {
      await disk.makeDirectory("empty-dir/nested");
      await disk.put("docs/a.txt", "alpha");
      await disk.put("docs/sub/b.txt", "beta-123");

      assert.equal(await disk.size("docs/a.txt"), 5);
      assert.equal(await disk.size("docs/sub/b.txt"), 8);

      assert.deepEqual(await disk.files(), ["docs/a.txt", "docs/sub/b.txt"]);
      assert.deepEqual(await disk.files("docs"), ["docs/a.txt", "docs/sub/b.txt"]);
      assert.deepEqual(await disk.files("docs/sub"), ["docs/sub/b.txt"]);

      assert.deepEqual(await disk.directories(), [
        "docs",
        "docs/sub",
        "empty-dir",
        "empty-dir/nested",
      ]);
      assert.deepEqual(await disk.directories("docs"), ["docs/sub"]);

      await disk.copy("docs/a.txt", "backup/a-copy.txt");
      assert.equal(await disk.getText("backup/a-copy.txt"), "alpha");
      assert.equal(await disk.exists("docs/a.txt"), true);

      await disk.move("backup/a-copy.txt", "archive/a-moved.txt");
      assert.equal(await disk.exists("backup/a-copy.txt"), false);
      assert.equal(await disk.getText("archive/a-moved.txt"), "alpha");

      assert.equal(await disk.deleteDirectory("docs"), true);
      assert.equal(await disk.exists("docs/a.txt"), false);
      assert.equal(await disk.exists("docs/sub/b.txt"), false);
      assert.equal(await disk.deleteDirectory("nonexistent"), false);

      // Path-traversal guards
      await assert.rejects(disk.put("../escape.txt", "x"), /Invalid disk path/);
      await assert.rejects(disk.put("a/../../escape.txt", "x"), /Invalid disk path/);
      await assert.rejects(disk.put("..\\escape.txt", "x"), /Invalid disk path/);
      await assert.rejects(disk.put("bad\0name.txt", "x"), /Invalid disk path/);
    };

    await exerciseDisk(new MemoryDisk());

    const tmpDir = await mkdtemp(path.join(os.tmpdir(), "tarva-local-disk-wave3a-"));
    try {
      const local = new LocalDisk(tmpDir);
      await exerciseDisk(local);

      // Verify atomic overwrite leaves no .tmp artifacts behind
      await local.put("atomic.txt", "v1");
      await local.put("atomic.txt", "v2-updated");
      assert.equal(await local.getText("atomic.txt"), "v2-updated");
      const rootEntries = await readdir(tmpDir);
      assert.equal(
        rootEntries.some((f) => f.endsWith(".tmp")),
        false,
        "atomic write must not leave stray .tmp files",
      );
    } finally {
      await rm(tmpDir, { recursive: true, force: true });
    }
  });
});
