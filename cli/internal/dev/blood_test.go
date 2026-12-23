package dev

import (
	"os"
	"path/filepath"
	"testing"
)

func TestBloodSnapshotSeesSourcesOnly(t *testing.T) {
	dir := t.TempDir()
	for _, rel := range []string{"web.blood", "admin/pages.blood", "package.lock", "README.md", ".blood/pkgs/x.blood", "dist/app", "storage/app.db"} {
		path := filepath.Join(dir, rel)
		if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(path, []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	snap := bloodSnapshot(dir)
	if len(snap) != 3 {
		t.Fatalf("watched %v", snap)
	}
	if err := os.WriteFile(filepath.Join(dir, "web.blood"), []byte("changed"), 0o644); err != nil {
		t.Fatal(err)
	}
	if changed := DiffSnapshots(snap, bloodSnapshot(dir)); len(changed) != 1 || filepath.Base(changed[0]) != "web.blood" {
		t.Fatalf("changed = %v", changed)
	}
}
