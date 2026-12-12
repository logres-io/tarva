package jdk

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

func TestParseMajorVersion(t *testing.T) {
	cases := []struct {
		in   string
		want int
	}{
		{`openjdk version "27.0.1.1" 2026-10-20`, 27},
		{`java version "27"`, 27},
		{`openjdk 27.0.1 2026-10-20`, 27},
		{`openjdk version "21.0.4" 2024-07-16`, 21},
		{`java version "1.8.0_402"`, 8},
	}
	for _, tc := range cases {
		got, err := ParseMajorVersion(tc.in)
		if err != nil {
			t.Fatalf("ParseMajorVersion(%q) error = %v", tc.in, err)
		}
		if got != tc.want {
			t.Fatalf("ParseMajorVersion(%q) = %d, want %d", tc.in, got, tc.want)
		}
	}
	if _, err := ParseMajorVersion("not java"); err == nil {
		t.Fatal("expected error for invalid version output")
	}
}

func TestAdoptiumURL(t *testing.T) {
	u, err := AdoptiumURL("darwin", "arm64")
	if err != nil {
		t.Fatal(err)
	}
	want := "https://api.adoptium.net/v3/binary/latest/27/ga/mac/aarch64/jdk/hotspot/normal/eclipse"
	if u != want {
		t.Fatalf("got %q, want %q", u, want)
	}
	u2, err := AdoptiumURL("linux", "amd64")
	if err != nil {
		t.Fatal(err)
	}
	want2 := "https://api.adoptium.net/v3/binary/latest/27/ga/linux/x64/jdk/hotspot/normal/eclipse"
	if u2 != want2 {
		t.Fatalf("got %q, want %q", u2, want2)
	}
	if _, err := AdoptiumURL("plan9", "amd64"); err == nil {
		t.Fatal("expected error for unsupported OS")
	}
}

func TestInstallDownloadsExtractsAndVerifiesCachedJDK(t *testing.T) {
	// Serve a tiny fake JDK tarball whose `bin/java -version` prints Java 27.
	var buf bytes.Buffer
	gz := gzip.NewWriter(&buf)
	tw := tar.NewWriter(gz)

	fakeJava := "#!/usr/bin/env sh\necho 'openjdk version \"27.0.1.1\" 2026-10-20' >&2\n"
	hdr := &tar.Header{
		Name:     "jdk-27.0.1.1+4/Contents/Home/bin/java",
		Mode:     0o755,
		Size:     int64(len(fakeJava)),
		Typeflag: tar.TypeReg,
	}
	if err := tw.WriteHeader(hdr); err != nil {
		t.Fatal(err)
	}
	if _, err := tw.Write([]byte(fakeJava)); err != nil {
		t.Fatal(err)
	}
	if err := tw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := gz.Close(); err != nil {
		t.Fatal(err)
	}
	archiveBytes := buf.Bytes()

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/gzip")
		_, _ = w.Write(archiveBytes)
	}))
	defer srv.Close()

	cacheDir := t.TempDir()
	var stderr bytes.Buffer
	j, err := Install(context.Background(), Options{
		CacheDir:    cacheDir,
		DownloadURL: srv.URL + "/temurin-27.tar.gz",
		HTTPClient:  srv.Client(),
		Stderr:      &stderr,
	})
	if err != nil {
		t.Fatalf("Install() failed: %v (stderr: %s)", err, stderr.String())
	}
	if j.Major != 27 {
		t.Fatalf("Major = %d, want 27", j.Major)
	}
	expectedHome := filepath.Join(cacheDir, "temurin-27", "Contents", "Home")
	if j.Home != expectedHome {
		t.Fatalf("Home = %q, want %q", j.Home, expectedHome)
	}
	if _, err := os.Stat(j.JavaBin); err != nil {
		t.Fatalf("JavaBin missing: %v", err)
	}
}
