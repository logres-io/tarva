package project

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"time"
)

// Project describes a discovered Larajava Gradle application (standalone or inside a multi-project
// build such as `examples/hello`).
type Project struct {
	// Dir is the module directory containing the app's build.gradle(.kts) and src/.
	Dir string
	// GradleRoot is the directory containing settings.gradle(.kts) and ./gradlew.
	GradleRoot string
	// ModulePath is "" for a root project, or ":examples:hello" for a Gradle subproject.
	ModulePath string
}

// Discover walks upward from startDir to locate the nearest Larajava application directory and
// its enclosing Gradle root.
func Discover(startDir string) (*Project, error) {
	abs, err := filepath.Abs(startDir)
	if err != nil {
		return nil, err
	}

	appDir := findBuildDir(abs)
	if appDir == "" {
		return nil, fmt.Errorf("not inside a Larajava Gradle project (no build.gradle.kts found above %s)", abs)
	}

	gradleRoot := findSettingsDir(appDir)
	if gradleRoot == "" {
		gradleRoot = appDir
	}

	modulePath := ""
	if gradleRoot != appDir {
		rel, err := filepath.Rel(gradleRoot, appDir)
		if err == nil && rel != "." {
			parts := strings.Split(filepath.ToSlash(rel), "/")
			modulePath = ":" + strings.Join(parts, ":")
		}
	}

	return &Project{
		Dir:        appDir,
		GradleRoot: gradleRoot,
		ModulePath: modulePath,
	}, nil
}

func findBuildDir(start string) string {
	dir := start
	for {
		if exists(filepath.Join(dir, "build.gradle.kts")) || exists(filepath.Join(dir, "build.gradle")) {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			return ""
		}
		dir = parent
	}
}

func findSettingsDir(start string) string {
	dir := start
	for {
		if exists(filepath.Join(dir, "settings.gradle.kts")) || exists(filepath.Join(dir, "settings.gradle")) {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			return ""
		}
		dir = parent
	}
}

// Task qualifies a Gradle task name with ModulePath when running inside a subproject.
func (p *Project) Task(name string) string {
	if p.ModulePath == "" {
		return ":" + name
	}
	return p.ModulePath + ":" + name
}

// WrapperCommand returns the path to gradlew (or gradlew.bat on Windows), falling back to `gradle`
// on PATH.
func (p *Project) WrapperCommand() (string, error) {
	name := "gradlew"
	if runtime.GOOS == "windows" {
		name = "gradlew.bat"
	}
	candidate := filepath.Join(p.GradleRoot, name)
	if exists(candidate) {
		return candidate, nil
	}
	if p.Dir != p.GradleRoot {
		local := filepath.Join(p.Dir, name)
		if exists(local) {
			return local, nil
		}
	}
	if path, err := exec.LookPath("gradle"); err == nil {
		return path, nil
	}
	return "", errors.New("neither ./gradlew nor gradle on PATH was found")
}

// CacheFile returns the path to `.larajava/classpath.json` for this project.
func (p *Project) CacheFile() string {
	return filepath.Join(p.Dir, ".larajava", "classpath.json")
}

// BuildHash hashes the Gradle build definition files that affect runtime classpath or mainClass.
func (p *Project) BuildHash() (string, error) {
	h := sha256.New()
	files := []string{
		filepath.Join(p.Dir, "build.gradle.kts"),
		filepath.Join(p.Dir, "build.gradle"),
		filepath.Join(p.GradleRoot, "build.gradle.kts"),
		filepath.Join(p.GradleRoot, "build.gradle"),
		filepath.Join(p.GradleRoot, "settings.gradle.kts"),
		filepath.Join(p.GradleRoot, "settings.gradle"),
		filepath.Join(p.GradleRoot, "gradle.properties"),
		filepath.Join(p.GradleRoot, "gradle", "libs.versions.toml"),
	}
	seen := make(map[string]bool, len(files))
	for _, f := range files {
		clean := filepath.Clean(f)
		if seen[clean] {
			continue
		}
		seen[clean] = true
		data, err := os.ReadFile(clean)
		if err != nil {
			if errors.Is(err, os.ErrNotExist) {
				continue
			}
			return "", err
		}
		h.Write([]byte(clean))
		h.Write([]byte{0})
		h.Write(data)
		h.Write([]byte{0})
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

// LatestSourceMtime returns the newest modification timestamp across `src/main`.
func (p *Project) LatestSourceMtime() (time.Time, error) {
	var newest time.Time
	srcMain := filepath.Join(p.Dir, "src", "main")
	if !exists(srcMain) {
		return newest, nil
	}
	err := filepath.WalkDir(srcMain, func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if d.IsDir() {
			return nil
		}
		info, err := d.Info()
		if err != nil {
			return err
		}
		if info.ModTime().After(newest) {
			newest = info.ModTime()
		}
		return nil
	})
	return newest, err
}

func exists(path string) bool {
	_, err := os.Stat(path)
	return err == nil
}
