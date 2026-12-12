package scaffold

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestCreateScaffoldsCompleteProjectWithAppKeyAndArtisanShim(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "my-blog")
	res, err := Create(Options{
		Name:        "my-blog",
		TargetDir:   dir,
		BasePackage: "com.acme.blog",
		Database:    "postgres",
	})
	if err != nil {
		t.Fatalf("Create() error: %v", err)
	}
	if res.AppName != "My Blog" {
		t.Fatalf("AppName = %q, want My Blog", res.AppName)
	}
	if !strings.HasPrefix(res.AppKey, "base64:") {
		t.Fatalf("AppKey = %q, want base64: prefix", res.AppKey)
	}

	envBytes, err := os.ReadFile(filepath.Join(dir, ".env"))
	if err != nil {
		t.Fatal(err)
	}
	envText := string(envBytes)
	if !strings.Contains(envText, "APP_KEY="+res.AppKey) {
		t.Fatalf(".env missing generated APP_KEY:\n%s", envText)
	}
	if !strings.Contains(envText, "DATABASE_URL=postgres://") {
		t.Fatalf(".env missing postgres URL:\n%s", envText)
	}

	artisanInfo, err := os.Stat(filepath.Join(dir, "artisan"))
	if err != nil {
		t.Fatal(err)
	}
	if artisanInfo.Mode()&0o111 == 0 {
		t.Fatalf("artisan shim is not executable: mode=%o", artisanInfo.Mode())
	}

	mainBytes, err := os.ReadFile(filepath.Join(dir, "src/main/java/com/acme/blog/Main.java"))
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(mainBytes), "package com.acme.blog;") {
		t.Fatalf("Main.java wrong package:\n%s", string(mainBytes))
	}

	// Second call without --force must fail on non-empty directory.
	if _, err := Create(Options{Name: "my-blog", TargetDir: dir}); err == nil {
		t.Fatal("expected error on non-empty dir without Force")
	}
}
