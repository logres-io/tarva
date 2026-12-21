package scaffold

import (
	"strings"
	"testing"
)

func TestJavaProjectsPinTheCLIReleaseOrTheLocalSnapshot(t *testing.T) {
	cases := map[string]string{
		"0.6.0":     "0.6.0",
		"1.2.3":     "1.2.3",
		"dev":       "0.1.0-SNAPSHOT",
		"":          "0.1.0-SNAPSHOT",
		"0.6.0-rc1": "0.1.0-SNAPSHOT",
	}
	for cli, want := range cases {
		if got := javaTarvaVersion(cli); got != want {
			t.Errorf("javaTarvaVersion(%q) = %q, want %q", cli, got, want)
		}
	}

	build := buildGradle("app", "sqlite", "react", "0.6.0")
	if strings.Count(build, `platform("io.logres.tarva:tarva-bom:0.6.0")`) != 3 {
		t.Errorf("every configuration should import tarva-bom 0.6.0:\n%s", build)
	}
	if strings.Contains(build, "@TARVA_VERSION@") || strings.Contains(build, "dev.tarva:") {
		t.Errorf("build.gradle.kts still has a placeholder or the old group:\n%s", build)
	}
}
