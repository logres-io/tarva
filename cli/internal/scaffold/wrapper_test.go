package scaffold

import (
	"bytes"
	"os"
	"path/filepath"
	"testing"
)

func TestJavaProjectsIncludeTheGradleWrapper(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "demo")
	if _, err := Create(Options{Name: "demo", TargetDir: dir}); err != nil {
		t.Fatal(err)
	}
	for _, rel := range []string{
		"gradlew",
		"gradlew.bat",
		"gradle/wrapper/gradle-wrapper.jar",
		"gradle/wrapper/gradle-wrapper.properties",
	} {
		got, err := os.ReadFile(filepath.Join(dir, rel))
		if err != nil {
			t.Fatal(err)
		}
		want, err := os.ReadFile(filepath.Join("../../../java", rel))
		if err != nil {
			t.Fatal(err)
		}
		if !bytes.Equal(got, want) {
			t.Errorf("%s differs from java/%s: copy it to cli/internal/scaffold/wrapper", rel, rel)
		}
	}
	info, err := os.Stat(filepath.Join(dir, "gradlew"))
	if err != nil {
		t.Fatal(err)
	}
	if info.Mode()&0o111 == 0 {
		t.Errorf("gradlew is not executable: mode=%o", info.Mode())
	}
}
