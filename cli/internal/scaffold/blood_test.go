package scaffold

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestBloodStarterMatchesTheNotesExample(t *testing.T) {
	example := filepath.Join("..", "..", "..", "blood", "apps", "notes")
	entries, err := os.ReadDir(example)
	if err != nil {
		t.Skipf("no Blood example beside this module: %v", err)
	}
	for _, entry := range entries {
		if entry.Name() == "package.blood" || filepath.Ext(entry.Name()) != ".blood" {
			continue
		}
		want, err := os.ReadFile(filepath.Join(example, entry.Name()))
		if err != nil {
			t.Fatal(err)
		}
		got, err := bloodApp.ReadFile("blood/" + entry.Name())
		if err != nil || string(got) != string(want) {
			t.Errorf("%s is out of date: cp blood/apps/notes/%s cli/internal/scaffold/blood/", entry.Name(), entry.Name())
		}
	}
}

func TestCreateScaffoldsBloodStarter(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "blood-demo")
	res, err := CreateBlood(Options{Name: "blood-demo", TargetDir: dir, Database: "sqlite"})
	if err != nil {
		t.Fatal(err)
	}
	if len(res.Files) != 8 {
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

	if _, err := CreateBlood(Options{Name: "blood-demo", TargetDir: dir}); err == nil {
		t.Error("wrote into a directory that is not empty")
	}
	if _, err := CreateBlood(Options{Name: "x", TargetDir: t.TempDir(), Database: "postgres"}); err == nil {
		t.Error("accepted a database the starter does not support")
	}
}
