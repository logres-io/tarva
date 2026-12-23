package scaffold

import (
	"io/fs"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestBloodStarterMatchesTheNotesExample(t *testing.T) {
	example := filepath.Join("..", "..", "..", "blood", "apps", "notes")
	if _, err := os.Stat(example); err != nil {
		t.Skipf("no Blood example beside this module: %v", err)
	}
	const fix = "rsync -a --delete --include='*/' --exclude=package.blood --include='*.blood' --exclude='*' blood/apps/notes/ cli/internal/scaffold/blood/"
	want, got := bloodFiles(t, os.DirFS(example)), bloodFiles(t, bloodCopy(t))
	delete(want, "package.blood")
	for name := range want {
		if got[name] != want[name] {
			t.Errorf("%s is out of date: %s", name, fix)
		}
	}
	for name := range got {
		if _, ok := want[name]; !ok {
			t.Errorf("%s is not in the example: %s", name, fix)
		}
	}
}

func bloodCopy(t *testing.T) fs.FS {
	t.Helper()
	sub, err := fs.Sub(bloodApp, "blood")
	if err != nil {
		t.Fatal(err)
	}
	return sub
}

func bloodFiles(t *testing.T, dir fs.FS) map[string]string {
	t.Helper()
	files := map[string]string{}
	err := fs.WalkDir(dir, ".", func(path string, entry fs.DirEntry, err error) error {
		if err != nil || entry.IsDir() || filepath.Ext(path) != ".blood" {
			return err
		}
		raw, err := fs.ReadFile(dir, path)
		files[path] = string(raw)
		return err
	})
	if err != nil {
		t.Fatal(err)
	}
	return files
}

func TestCreateScaffoldsBloodStarter(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "blood-demo")
	res, err := CreateBlood(Options{Name: "blood-demo", TargetDir: dir, Database: "sqlite"})
	if err != nil {
		t.Fatal(err)
	}
	if len(res.Files) != 13 {
		t.Errorf("wrote %d files: %v", len(res.Files), res.Files)
	}
	for _, rel := range res.Files {
		raw, err := os.ReadFile(filepath.Join(dir, rel))
		if err != nil {
			t.Fatal(err)
		}
		if strings.Contains(string(raw), "namespace notes") || strings.Contains(string(raw), "notes.db") {
			t.Errorf("%s still names the example", rel)
		}
		if strings.HasSuffix(rel, ".blood") && rel != "package.blood" && !strings.Contains(string(raw), "namespace app\n") {
			t.Errorf("%s has no app namespace", rel)
		}
	}
	pkg, _ := os.ReadFile(filepath.Join(dir, "package.blood"))
	if !strings.Contains(string(pkg), bloodFrameworkRev) {
		t.Errorf("package.blood does not pin the framework:\n%s", pkg)
	}

	skill := filepath.Join(dir, ".agents", "skills", "tarva", "SKILL.md")
	if err := os.WriteFile(skill, []byte("old"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := InstallBloodSkill(dir); err != nil {
		t.Fatal(err)
	}
	if raw, _ := os.ReadFile(skill); !strings.HasPrefix(string(raw), "---\nname: tarva\n") {
		t.Errorf("the skill was not updated: %.40s", raw)
	}

	if _, err := CreateBlood(Options{Name: "blood-demo", TargetDir: dir}); err == nil {
		t.Error("wrote into a directory that is not empty")
	}
	if _, err := CreateBlood(Options{Name: "x", TargetDir: t.TempDir(), Database: "postgres"}); err == nil {
		t.Error("accepted a database the starter does not support")
	}
}
