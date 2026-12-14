package project

import (
	"os"
	"path/filepath"
	"testing"
)

func TestDiscoverStandaloneAndSubproject(t *testing.T) {
	root := t.TempDir()
	write(t, filepath.Join(root, "settings.gradle.kts"), `rootProject.name = "demo"`)
	write(t, filepath.Join(root, "build.gradle.kts"), `plugins { application }`)

	p, err := Discover(root)
	if err != nil {
		t.Fatal(err)
	}
	if p.ModulePath != "" {
		t.Fatalf("ModulePath = %q, want empty", p.ModulePath)
	}
	if p.Task("classes") != ":classes" {
		t.Fatalf("Task = %q, want :classes", p.Task("classes"))
	}

	sub := filepath.Join(root, "examples", "hello")
	write(t, filepath.Join(sub, "build.gradle.kts"), `plugins { application }`)
	nested := filepath.Join(sub, "src", "main", "java")
	if err := os.MkdirAll(nested, 0o755); err != nil {
		t.Fatal(err)
	}

	sp, err := Discover(nested)
	if err != nil {
		t.Fatal(err)
	}
	if sp.ModulePath != ":examples:hello" {
		t.Fatalf("ModulePath = %q, want :examples:hello", sp.ModulePath)
	}
	if sp.Task("test") != ":examples:hello:test" {
		t.Fatalf("Task = %q, want :examples:hello:test", sp.Task("test"))
	}

	h1, err := sp.BuildHash()
	if err != nil {
		t.Fatal(err)
	}
	write(t, filepath.Join(sub, "build.gradle.kts"), `plugins { application; java }`)
	h2, err := sp.BuildHash()
	if err != nil {
		t.Fatal(err)
	}
	if h1 == h2 {
		t.Fatal("expected BuildHash to change after build.gradle.kts edit")
	}
}

func TestDiscoverTypeScriptProject(t *testing.T) {
	root := t.TempDir()
	write(t, filepath.Join(root, "package.json"), `{"name":"ts-app","seroni":{"runtime":"node"},"dependencies":{"@seroni/core":"^0.1.0"}}`)
	nested := filepath.Join(root, "src", "routes")
	if err := os.MkdirAll(nested, 0o755); err != nil {
		t.Fatal(err)
	}

	p, err := Discover(nested)
	if err != nil {
		t.Fatal(err)
	}
	if !p.IsTypeScript() {
		t.Fatalf("Kind = %q, want typescript", p.Kind)
	}
	if p.TSRuntime != "node" {
		t.Fatalf("TSRuntime = %q, want node", p.TSRuntime)
	}
	if p.Dir != root {
		t.Fatalf("Dir = %q, want %q", p.Dir, root)
	}
}

func write(t *testing.T, path, content string) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
		t.Fatal(err)
	}
}
