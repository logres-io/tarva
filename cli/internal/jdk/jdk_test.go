package jdk

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"runtime"
	"strings"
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

// fakeCorretto serves a list of downloads and a tiny JDK whose `bin/java -version` prints Java 27.
// `checksum` changes the checksum that the list gives.
func fakeCorretto(t *testing.T, checksum func(string) string) Options {
	t.Helper()
	if runtime.GOOS == "windows" {
		t.Skip("the fake JDK is a shell script")
	}
	var buf bytes.Buffer
	gz := gzip.NewWriter(&buf)
	tw := tar.NewWriter(gz)
	fakeJava := "#!/usr/bin/env sh\necho 'openjdk version \"27.0.1.1\" 2026-10-20' >&2\n"
	hdr := &tar.Header{
		Name:     "amazon-corretto-27.jdk/Contents/Home/bin/java",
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
	osName, archName, format, err := correttoPlatform(runtime.GOOS, runtime.GOARCH)
	if err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(buf.Bytes())
	// As in the real list, one entry is nested differently.
	index := fmt.Sprintf(`{"jmc":{"linux":{"x64":{"tar.gz":{"checksum":"md5"}}}},%q:{%q:{"jdk":{"27":{%q:{"checksum":"md5","checksum_sha256":%q,"resource":"/jdk.tar.gz"}}}}}}`,
		osName, archName, format, checksum(hex.EncodeToString(sum[:])))

	mux := http.NewServeMux()
	mux.HandleFunc("/index.json", func(w http.ResponseWriter, r *http.Request) { _, _ = w.Write([]byte(index)) })
	mux.HandleFunc("/jdk.tar.gz", func(w http.ResponseWriter, r *http.Request) { _, _ = w.Write(buf.Bytes()) })
	srv := httptest.NewServer(mux)
	t.Cleanup(srv.Close)
	return Options{
		CacheDir:    t.TempDir(),
		IndexURL:    srv.URL + "/index.json",
		DownloadURL: srv.URL,
		HTTPClient:  srv.Client(),
		Stderr:      io.Discard,
	}
}

func TestInstallDownloadsVerifiesAndCachesJDK(t *testing.T) {
	opts := fakeCorretto(t, func(sum string) string { return sum })
	j, err := Install(context.Background(), opts)
	if err != nil {
		t.Fatalf("Install() failed: %v", err)
	}
	if j.Major != 27 {
		t.Fatalf("Major = %d, want 27", j.Major)
	}
	expectedHome := filepath.Join(opts.CacheDir, "corretto-27", "Contents", "Home")
	if j.Home != expectedHome {
		t.Fatalf("Home = %q, want %q", j.Home, expectedHome)
	}
	if _, err := os.Stat(j.JavaBin); err != nil {
		t.Fatalf("JavaBin missing: %v", err)
	}
	onlyEntry(t, opts.CacheDir, "corretto-27")
}

func TestInstallRefusesAWrongOrMissingChecksum(t *testing.T) {
	cases := map[string]struct {
		checksum string
		want     string
	}{
		"wrong":   {strings.Repeat("0", 64), "does not have the published checksum"},
		"missing": {"", "no SHA-256 checksum"},
		"short":   {"abcd", "no SHA-256 checksum"},
	}
	for name, tc := range cases {
		t.Run(name, func(t *testing.T) {
			opts := fakeCorretto(t, func(string) string { return tc.checksum })
			// An earlier JDK stays as it was.
			if err := os.Mkdir(filepath.Join(opts.CacheDir, "corretto-27"), 0o755); err != nil {
				t.Fatal(err)
			}
			_, err := Install(context.Background(), opts)
			if err == nil || !strings.Contains(err.Error(), tc.want) {
				t.Fatalf("Install() error = %v, want %q", err, tc.want)
			}
			onlyEntry(t, opts.CacheDir, "corretto-27")
		})
	}
}

func TestInstallReportsAPlatformWithoutADownload(t *testing.T) {
	opts := fakeCorretto(t, func(sum string) string { return sum })
	_, _, err := findArchive(context.Background(), opts.HTTPClient, opts.IndexURL, "windows", "arm64")
	if err == nil || !strings.Contains(err.Error(), "JAVA_HOME") {
		t.Fatalf("error = %v, want advice to set JAVA_HOME", err)
	}
	if _, _, _, err := correttoPlatform("plan9", "amd64"); err == nil {
		t.Fatal("expected error for unsupported OS")
	}
}

func TestFindStillUsesACachedTemurin(t *testing.T) {
	opts := fakeCorretto(t, func(sum string) string { return sum })
	if _, err := Install(context.Background(), opts); err != nil {
		t.Fatal(err)
	}
	t.Setenv("TARVA_JAVA_HOME", "")
	t.Setenv("JAVA_HOME", "")
	old := filepath.Join(opts.CacheDir, "temurin-27")
	if err := os.Rename(filepath.Join(opts.CacheDir, "corretto-27"), old); err != nil {
		t.Fatal(err)
	}
	j, err := Find(Options{CacheDir: opts.CacheDir})
	if err != nil {
		t.Fatal(err)
	}
	if want := filepath.Join(old, "Contents", "Home"); j.Home != want {
		t.Fatalf("Home = %q, want %q", j.Home, want)
	}
}

func onlyEntry(t *testing.T, dir, name string) {
	t.Helper()
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatal(err)
	}
	if len(entries) != 1 || entries[0].Name() != name {
		t.Fatalf("%s holds %v, want only %s", dir, entries, name)
	}
}
