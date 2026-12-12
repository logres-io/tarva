package jdk

import (
	"archive/tar"
	"archive/zip"
	"compress/gzip"
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"sort"
	"strconv"
	"strings"
)

const MinJavaVersion = 27

// JDK describes a verified Java installation meeting MinJavaVersion.
type JDK struct {
	Home    string
	JavaBin string
	Major   int
	Source  string
}

// Options controls JDK discovery and auto-provisioning.
type Options struct {
	CacheDir    string
	DownloadURL string
	HTTPClient  *http.Client
	Stderr      io.Writer
	AutoInstall bool
}

var versionQuotedRe = regexp.MustCompile(`version\s+"(\d+)(?:\.(\d+))?`)
var versionBareRe = regexp.MustCompile(`(?m)^(?:openjdk|java)\s+(\d+)(?:\.(\d+))?`)

// ParseMajorVersion extracts the Java feature version (e.g. 27) from `java -version` output.
func ParseMajorVersion(output string) (int, error) {
	if m := versionQuotedRe.FindStringSubmatch(output); len(m) >= 2 {
		v, err := strconv.Atoi(m[1])
		if err == nil {
			if v == 1 && len(m) >= 3 && m[2] != "" {
				return strconv.Atoi(m[2])
			}
			return v, nil
		}
	}
	if m := versionBareRe.FindStringSubmatch(output); len(m) >= 2 {
		return strconv.Atoi(m[1])
	}
	return 0, fmt.Errorf("could not parse Java version from %q", strings.TrimSpace(output))
}

// AdoptiumURL returns the Eclipse Temurin 27 download URL for the given GOOS/GOARCH.
func AdoptiumURL(goos, goarch string) (string, error) {
	var osName string
	switch goos {
	case "darwin":
		osName = "mac"
	case "linux":
		osName = "linux"
	case "windows":
		osName = "windows"
	default:
		return "", fmt.Errorf("unsupported operating system for auto-JDK download: %s", goos)
	}

	var archName string
	switch goarch {
	case "arm64":
		archName = "aarch64"
	case "amd64":
		archName = "x64"
	default:
		return "", fmt.Errorf("unsupported architecture for auto-JDK download: %s", goarch)
	}

	return fmt.Sprintf(
		"https://api.adoptium.net/v3/binary/latest/%d/ga/%s/%s/jdk/hotspot/normal/eclipse",
		MinJavaVersion, osName, archName,
	), nil
}

// DefaultCacheDir returns the default directory for cached Larajava JDK installs.
func DefaultCacheDir() (string, error) {
	if xdg := os.Getenv("XDG_CACHE_HOME"); xdg != "" {
		return filepath.Join(xdg, "larajava", "jdks"), nil
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return "", err
	}
	return filepath.Join(home, ".larajava", "jdks"), nil
}

// Find locates an existing JDK 27+ installation without downloading anything.
func Find(opts Options) (*JDK, error) {
	if v := strings.TrimSpace(os.Getenv("LARAJAVA_JAVA_HOME")); v != "" {
		if j, err := probeHome(v, "LARAJAVA_JAVA_HOME"); err == nil {
			return j, nil
		}
	}
	if v := strings.TrimSpace(os.Getenv("JAVA_HOME")); v != "" {
		if j, err := probeHome(v, "JAVA_HOME"); err == nil {
			return j, nil
		}
	}
	cacheDir := opts.CacheDir
	if cacheDir == "" {
		cacheDir, _ = DefaultCacheDir()
	}
	if cacheDir != "" {
		if j, err := probeHome(filepath.Join(cacheDir, fmt.Sprintf("temurin-%d", MinJavaVersion)), "larajava cache"); err == nil {
			return j, nil
		}
	}
	if javaPath, err := exec.LookPath(javaExeName()); err == nil {
		if j, err := probeJavaBin(javaPath, "PATH"); err == nil {
			return j, nil
		}
	}
	if home, err := os.UserHomeDir(); err == nil {
		miseJava := filepath.Join(home, ".local", "share", "mise", "installs", "java")
		if entries, err := os.ReadDir(miseJava); err == nil {
			var names []string
			for _, e := range entries {
				if e.IsDir() && strings.Contains(e.Name(), fmt.Sprintf("-%d", MinJavaVersion)) {
					names = append(names, e.Name())
				}
			}
			sort.Sort(sort.Reverse(sort.StringSlice(names)))
			for _, n := range names {
				if j, err := probeHome(filepath.Join(miseJava, n), "mise"); err == nil {
					return j, nil
				}
			}
		}
	}
	return nil, fmt.Errorf("no JDK %d+ found (checked LARAJAVA_JAVA_HOME, JAVA_HOME, cache, PATH, mise)", MinJavaVersion)
}

// Ensure finds an existing JDK 27+ or downloads Eclipse Temurin 27 when AutoInstall is true.
func Ensure(ctx context.Context, opts Options) (*JDK, error) {
	if j, err := Find(opts); err == nil {
		return j, nil
	}
	if !opts.AutoInstall {
		return nil, fmt.Errorf("JDK %d+ is required; install Temurin %d or run `lj jdk --install`", MinJavaVersion, MinJavaVersion)
	}
	return Install(ctx, opts)
}

// Install downloads and caches Eclipse Temurin 27 into CacheDir.
func Install(ctx context.Context, opts Options) (*JDK, error) {
	cacheDir := opts.CacheDir
	if cacheDir == "" {
		var err error
		cacheDir, err = DefaultCacheDir()
		if err != nil {
			return nil, err
		}
	}
	url := opts.DownloadURL
	if url == "" {
		var err error
		url, err = AdoptiumURL(runtime.GOOS, runtime.GOARCH)
		if err != nil {
			return nil, err
		}
	}
	stderr := opts.Stderr
	if stderr == nil {
		stderr = os.Stderr
	}
	client := opts.HTTPClient
	if client == nil {
		client = http.DefaultClient
	}

	if err := os.MkdirAll(cacheDir, 0o755); err != nil {
		return nil, err
	}
	fmt.Fprintf(stderr, "Downloading Eclipse Temurin JDK %d (%s/%s)...\n", MinJavaVersion, runtime.GOOS, runtime.GOARCH)

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "larajava-cli/0.1")
	resp, err := client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("download JDK %d: %w", MinJavaVersion, err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("download JDK %d: unexpected HTTP %d from %s", MinJavaVersion, resp.StatusCode, url)
	}

	tmpArchive, err := os.CreateTemp(cacheDir, "temurin-27-*")
	if err != nil {
		return nil, err
	}
	archivePath := tmpArchive.Name()
	defer os.Remove(archivePath)

	if _, err := io.Copy(tmpArchive, resp.Body); err != nil {
		tmpArchive.Close()
		return nil, fmt.Errorf("write JDK archive: %w", err)
	}
	if err := tmpArchive.Close(); err != nil {
		return nil, err
	}

	stageDir, err := os.MkdirTemp(cacheDir, "temurin-stage-*")
	if err != nil {
		return nil, err
	}
	defer os.RemoveAll(stageDir)

	ct := strings.ToLower(resp.Header.Get("Content-Type"))
	isZip := strings.HasSuffix(strings.ToLower(resp.Request.URL.Path), ".zip") ||
		strings.Contains(ct, "application/zip") || strings.Contains(ct, "application/x-zip")
	if isZip {
		if err := extractZip(archivePath, stageDir); err != nil {
			return nil, err
		}
	} else {
		if err := extractTarGz(archivePath, stageDir); err != nil {
			return nil, err
		}
	}

	extractedRoot, err := locateExtractedHome(stageDir)
	if err != nil {
		return nil, err
	}

	targetDir := filepath.Join(cacheDir, fmt.Sprintf("temurin-%d", MinJavaVersion))
	if err := os.RemoveAll(targetDir); err != nil {
		return nil, err
	}
	if err := os.Rename(extractedRoot, targetDir); err != nil {
		return nil, err
	}

	j, err := probeHome(targetDir, "larajava cache")
	if err != nil {
		return nil, fmt.Errorf("installed JDK failed verification: %w", err)
	}
	fmt.Fprintf(stderr, "Installed JDK %d at %s\n", j.Major, j.Home)
	return j, nil
}

func probeHome(home, source string) (*JDK, error) {
	resolved := resolveHomeLayout(home)
	javaBin := filepath.Join(resolved, "bin", javaExeName())
	if _, err := os.Stat(javaBin); err != nil {
		return nil, err
	}
	j, err := probeJavaBin(javaBin, source)
	if err != nil {
		return nil, err
	}
	j.Home = resolved
	return j, nil
}

func resolveHomeLayout(home string) string {
	macHome := filepath.Join(home, "Contents", "Home")
	if _, err := os.Stat(filepath.Join(macHome, "bin", javaExeName())); err == nil {
		return macHome
	}
	return home
}

func probeJavaBin(javaBin, source string) (*JDK, error) {
	cmd := exec.Command(javaBin, "-version")
	out, err := cmd.CombinedOutput()
	if err != nil {
		return nil, err
	}
	major, err := ParseMajorVersion(string(out))
	if err != nil {
		return nil, err
	}
	if major < MinJavaVersion {
		return nil, fmt.Errorf("found Java %d at %s, need %d+", major, javaBin, MinJavaVersion)
	}
	realBin, err := filepath.EvalSymlinks(javaBin)
	if err != nil {
		realBin = javaBin
	}
	home := filepath.Dir(filepath.Dir(realBin))
	return &JDK{
		Home:    home,
		JavaBin: realBin,
		Major:   major,
		Source:  source,
	}, nil
}

func javaExeName() string {
	if runtime.GOOS == "windows" {
		return "java.exe"
	}
	return "java"
}

func locateExtractedHome(stageDir string) (string, error) {
	entries, err := os.ReadDir(stageDir)
	if err != nil {
		return "", err
	}
	for _, e := range entries {
		if !e.IsDir() {
			continue
		}
		candidate := filepath.Join(stageDir, e.Name())
		resolved := resolveHomeLayout(candidate)
		if _, err := os.Stat(filepath.Join(resolved, "bin", javaExeName())); err == nil {
			return candidate, nil
		}
	}
	resolved := resolveHomeLayout(stageDir)
	if _, err := os.Stat(filepath.Join(resolved, "bin", javaExeName())); err == nil {
		return stageDir, nil
	}
	return "", errors.New("extracted archive did not contain bin/java")
}

func extractTarGz(archivePath, destDir string) error {
	f, err := os.Open(archivePath)
	if err != nil {
		return err
	}
	defer f.Close()
	gz, err := gzip.NewReader(f)
	if err != nil {
		return err
	}
	defer gz.Close()
	tr := tar.NewReader(gz)
	cleanDest := filepath.Clean(destDir) + string(os.PathSeparator)

	for {
		hdr, err := tr.Next()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return err
		}
		target := filepath.Clean(filepath.Join(destDir, hdr.Name))
		if !strings.HasPrefix(target, cleanDest) && target != filepath.Clean(destDir) {
			return fmt.Errorf("archive entry escapes target dir: %s", hdr.Name)
		}
		switch hdr.Typeflag {
		case tar.TypeDir:
			if err := os.MkdirAll(target, os.FileMode(hdr.Mode)&0o777); err != nil {
				return err
			}
		case tar.TypeReg:
			if err := os.MkdirAll(filepath.Dir(target), 0o755); err != nil {
				return err
			}
			out, err := os.OpenFile(target, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, os.FileMode(hdr.Mode)&0o777)
			if err != nil {
				return err
			}
			if _, err := io.Copy(out, tr); err != nil {
				out.Close()
				return err
			}
			if err := out.Close(); err != nil {
				return err
			}
		case tar.TypeSymlink:
			if err := os.MkdirAll(filepath.Dir(target), 0o755); err != nil {
				return err
			}
			if err := os.Symlink(hdr.Linkname, target); err != nil {
				return err
			}
		}
	}
	return nil
}

func extractZip(archivePath, destDir string) error {
	zr, err := zip.OpenReader(archivePath)
	if err != nil {
		return err
	}
	defer zr.Close()
	cleanDest := filepath.Clean(destDir) + string(os.PathSeparator)

	for _, f := range zr.File {
		target := filepath.Clean(filepath.Join(destDir, f.Name))
		if !strings.HasPrefix(target, cleanDest) && target != filepath.Clean(destDir) {
			return fmt.Errorf("zip entry escapes target dir: %s", f.Name)
		}
		if f.FileInfo().IsDir() {
			if err := os.MkdirAll(target, 0o755); err != nil {
				return err
			}
			continue
		}
		if err := os.MkdirAll(filepath.Dir(target), 0o755); err != nil {
			return err
		}
		rc, err := f.Open()
		if err != nil {
			return err
		}
		out, err := os.OpenFile(target, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, f.Mode())
		if err != nil {
			rc.Close()
			return err
		}
		if _, err := io.Copy(out, rc); err != nil {
			out.Close()
			rc.Close()
			return err
		}
		out.Close()
		rc.Close()
	}
	return nil
}
