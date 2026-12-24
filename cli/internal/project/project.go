package project

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"
	"time"
)

// Project describes a discovered Tarva application (Java/Gradle or TypeScript/Node/Bun).
type Project struct {
	// Kind is "java", "typescript" or "blood".
	Kind string
	// TSRuntime is "bun" or "node" for TypeScript projects.
	TSRuntime string
	// BloodEntry is the program to build, such as "app.main", for Blood projects.
	BloodEntry string
	// Dir is the module directory containing build.gradle(.kts), package.json or package.blood.
	Dir string
	// GradleRoot is the directory containing settings.gradle(.kts) and ./gradlew (Java only).
	GradleRoot string
	// ModulePath is "" for a root project, or ":examples:hello" for a Gradle subproject.
	ModulePath string
}

// IsTypeScript reports whether this project is a Tarva TypeScript application.
func (p *Project) IsTypeScript() bool {
	return p.Kind == "typescript"
}

// IsBlood reports whether this project is a Tarva Blood application.
func (p *Project) IsBlood() bool {
	return p.Kind == "blood"
}

// Discover walks upward from startDir to locate the nearest Tarva application directory
// (Java Gradle or TypeScript package.json).
func Discover(startDir string) (*Project, error) {
	abs, err := filepath.Abs(startDir)
	if err != nil {
		return nil, err
	}

	if appDir := findBuildDir(abs); appDir != "" {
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
			Kind:       "java",
			Dir:        appDir,
			GradleRoot: gradleRoot,
			ModulePath: modulePath,
		}, nil
	}

	if tsDir, tsRuntime := findTypeScriptDir(abs); tsDir != "" {
		return &Project{
			Kind:      "typescript",
			TSRuntime: tsRuntime,
			Dir:       tsDir,
		}, nil
	}

	if bloodDir, entry := findBloodDir(abs); bloodDir != "" {
		return &Project{Kind: "blood", BloodEntry: entry, Dir: bloodDir}, nil
	}

	return nil, fmt.Errorf("not inside a Tarva project (no build.gradle.kts, @tarvajs/* package.json or Tarva package.blood found above %s)", abs)
}

var (
	bloodUsesTarvaRe = regexp.MustCompile(`Dep\s*\{\s*name:\s*"tarva"`)
	bloodEntryRe     = regexp.MustCompile(`(?m)^\s*entry:\s*"([^"]+)"`)
)

// findBloodDir returns the nearest folder whose package.blood depends on tarva and has an entry.
func findBloodDir(start string) (string, string) {
	for dir := start; ; dir = filepath.Dir(dir) {
		if raw, err := os.ReadFile(filepath.Join(dir, "package.blood")); err == nil {
			entry := bloodEntryRe.FindSubmatch(raw)
			if entry != nil && bloodUsesTarvaRe.Match(raw) {
				return dir, string(entry[1])
			}
		}
		if filepath.Dir(dir) == dir {
			return "", ""
		}
	}
}

// isTarvaPackage also accepts the scope that projects made with 0.8.0 or earlier use.
func isTarvaPackage(name string) bool {
	return strings.HasPrefix(name, "@tarvajs/") || strings.HasPrefix(name, "@tarva/")
}

func findTypeScriptDir(start string) (string, string) {
	dir := start
	for {
		pkgPath := filepath.Join(dir, "package.json")
		if raw, err := os.ReadFile(pkgPath); err == nil {
			var parsed struct {
				Dependencies    map[string]string `json:"dependencies"`
				DevDependencies map[string]string `json:"devDependencies"`
				Tarva          struct {
					Runtime string `json:"runtime"`
				} `json:"tarva"`
			}
			if json.Unmarshal(raw, &parsed) == nil {
				hasTarva := false
				for k := range parsed.Dependencies {
					if isTarvaPackage(k) {
						hasTarva = true
						break
					}
				}
				if !hasTarva {
					for k := range parsed.DevDependencies {
						if isTarvaPackage(k) {
							hasTarva = true
							break
						}
					}
				}
				if hasTarva {
					rt := strings.ToLower(strings.TrimSpace(parsed.Tarva.Runtime))
					if rt != "node" && rt != "bun" {
						rt = "bun"
					}
					return dir, rt
				}
			}
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			return "", ""
		}
		dir = parent
	}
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

// CacheFile returns the path to `.tarva/classpath.json` for this project.
func (p *Project) CacheFile() string {
	return filepath.Join(p.Dir, ".tarva", "classpath.json")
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
