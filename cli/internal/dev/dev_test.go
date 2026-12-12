package dev

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestWatchSnapshotAndDiffDetectsChangesAndIgnoresBuildDir(t *testing.T) {
	dir := t.TempDir()
	srcDir := filepath.Join(dir, "src", "main", "java")
	buildDir := filepath.Join(dir, "build")
	if err := os.MkdirAll(srcDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.MkdirAll(buildDir, 0o755); err != nil {
		t.Fatal(err)
	}
	javaFile := filepath.Join(srcDir, "App.java")
	if err := os.WriteFile(javaFile, []byte("class App {}"), 0o644); err != nil {
		t.Fatal(err)
	}

	snap1, err := WatchSnapshot([]string{dir})
	if err != nil {
		t.Fatal(err)
	}
	if len(snap1) != 1 {
		t.Fatalf("expected 1 watched file, got %d", len(snap1))
	}

	// Writing to build/ must be ignored.
	if err := os.WriteFile(filepath.Join(buildDir, "App.java"), []byte("ignored"), 0o644); err != nil {
		t.Fatal(err)
	}
	snap2, err := WatchSnapshot([]string{dir})
	if err != nil {
		t.Fatal(err)
	}
	if diff := DiffSnapshots(snap1, snap2); len(diff) != 0 {
		t.Fatalf("expected no diff for build/ file, got %v", diff)
	}

	// Modifying a watched Java file must be detected.
	if err := os.WriteFile(javaFile, []byte("class App { int x; }"), 0o644); err != nil {
		t.Fatal(err)
	}
	future := time.Now().Add(2 * time.Second)
	_ = os.Chtimes(javaFile, future, future)

	snap3, err := WatchSnapshot([]string{dir})
	if err != nil {
		t.Fatal(err)
	}
	diff := DiffSnapshots(snap2, snap3)
	if len(diff) != 1 || diff[0] != javaFile {
		t.Fatalf("expected diff [%s], got %v", javaFile, diff)
	}
}

func TestHasScriptReadsPackageJSON(t *testing.T) {
	dir := t.TempDir()
	if HasScript(dir, "dev") {
		t.Fatal("a directory without package.json has no scripts")
	}
	if err := os.WriteFile(filepath.Join(dir, "package.json"), []byte(`{"scripts": {"dev": "vp dev"}}`), 0o644); err != nil {
		t.Fatal(err)
	}
	if !HasScript(dir, "dev") || HasScript(dir, "build") {
		t.Fatal("expected the dev script and no build script")
	}
	if HasNodeModules(dir) {
		t.Fatal("node_modules is not there yet")
	}
	if err := os.Mkdir(filepath.Join(dir, "node_modules"), 0o755); err != nil {
		t.Fatal(err)
	}
	if !HasNodeModules(dir) {
		t.Fatal("node_modules should be found")
	}

	if err := os.WriteFile(filepath.Join(dir, "package.json"), []byte(`{not json`), 0o644); err != nil {
		t.Fatal(err)
	}
	if HasScript(dir, "dev") {
		t.Fatal("a broken package.json has no scripts")
	}
}
