package buildpkg

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
)

func TestWriteClasspathArgsIsDeterministicAndSorted(t *testing.T) {
	dir := t.TempDir()
	libDir := filepath.Join(dir, "lib")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"zeta.jar", "alpha.jar", "mid.jar", "README.txt"} {
		if err := os.WriteFile(filepath.Join(libDir, name), []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}

	argFile := filepath.Join(dir, "classpath.args")
	jars, err := WriteClasspathArgs(libDir, argFile)
	if err != nil {
		t.Fatalf("WriteClasspathArgs: %v", err)
	}
	if len(jars) != 3 {
		t.Fatalf("expected 3 jars, got %d", len(jars))
	}
	raw, err := os.ReadFile(argFile)
	if err != nil {
		t.Fatal(err)
	}
	want := "-cp\nlib/alpha.jar" + string(os.PathListSeparator) + "lib/mid.jar" + string(os.PathListSeparator) + "lib/zeta.jar\n"
	if string(raw) != want {
		t.Fatalf("unexpected classpath.args:\ngot:  %q\nwant: %q", string(raw), want)
	}
}

func TestMergeModulesDeduplicatesAndIncludesBaseline(t *testing.T) {
	mods := MergeModules("Warning: something\njava.base,java.instrument,java.sql,java.desktop\n", BaselineModules)
	joined := strings.Join(mods, ",")
	for _, expected := range []string{"java.base", "java.desktop", "java.instrument", "java.net.http", "jdk.crypto.ec", "jdk.unsupported"} {
		if !strings.Contains(joined, expected) {
			t.Errorf("expected module %q in %v", expected, mods)
		}
	}
	// Ensure sorted order.
	for i := 1; i < len(mods); i++ {
		if mods[i-1] >= mods[i] {
			t.Fatalf("modules not strictly sorted: %v", mods)
		}
	}
}

func TestRenderLauncherScriptIncludesJlinkLeanFlagsAndAOT(t *testing.T) {
	script := RenderLauncherScript(LauncherConfig{
		AppName:    "myapp",
		MainClass:  "app.Main",
		HasRuntime: true,
		HasAOT:     true,
	})
	checks := []string{
		`JAVA_BIN="$APP_HOME/runtime/bin/java"`,
		`-XX:+UseSerialGC`,
		`-XX:NewSize=32m`,
		`-XX:+UseCompactObjectHeaders`,
		`-XX:CICompilerCount=2`,
		`--enable-native-access=ALL-UNNAMED`,
		`MALLOC_ARENA_MAX`,
		`-XX:TrimNativeHeapInterval=1000`,
		`MallocSpaceEfficient`,
		`-XX:AOTCache=$APP_HOME/app.aot`,
		`@"$APP_HOME/classpath.args" app.Main "$@"`,
	}
	for _, c := range checks {
		if !strings.Contains(script, c) {
			t.Errorf("launcher script missing %q", c)
		}
	}

	noJlink := RenderLauncherScript(LauncherConfig{
		AppName:    "myapp",
		MainClass:  "app.Main",
		HasRuntime: false,
	})
	if strings.Contains(noJlink, `runtime/bin/java`) {
		t.Errorf("expected launcher without jlink not to reference runtime/bin/java")
	}
	if strings.Contains(script, `ArchiveRelocationMode=0`) {
		t.Errorf("expected default AOT launcher not to disable ASLR")
	}

	fixed := RenderLauncherScript(LauncherConfig{
		AppName:         "myapp",
		MainClass:       "app.Main",
		HasRuntime:      true,
		HasAOT:          true,
		FixedAOTAddress: true,
	})
	if !strings.Contains(fixed, `-XX:ArchiveRelocationMode=0`) {
		t.Errorf("expected fixed-aot-address launcher to include -XX:ArchiveRelocationMode=0")
	}
}

func TestNativeImageArgsPlainAndPGO(t *testing.T) {
	plain := NativeImageArgs(NativeConfig{
		ClasspathGlob: "lib/*",
		MainClass:     "app.Main",
		OutputPath:    "dist/myapp/myapp",
		ConfigDir:     "native",
	})
	joined := strings.Join(plain, " ")
	for _, want := range []string{"--no-fallback", "-H:+SharedArenaSupport", "-H:ConfigurationFileDirectories=native", "-cp lib/*", "-o dist/myapp/myapp", "app.Main"} {
		if !strings.Contains(joined, want) {
			t.Errorf("plain native args missing %q: %s", want, joined)
		}
	}

	inst := NativeImageArgs(NativeConfig{
		ClasspathGlob: "lib/*",
		MainClass:     "app.Main",
		OutputPath:    "dist/myapp/myapp-instrumented",
		PGOInstrument: true,
	})
	if !strings.Contains(strings.Join(inst, " "), "--pgo-instrument") {
		t.Errorf("instrumented args missing --pgo-instrument: %v", inst)
	}

	pgo := NativeImageArgs(NativeConfig{
		ClasspathGlob: "lib/*",
		MainClass:     "app.Main",
		OutputPath:    "dist/myapp/myapp",
		PGOProfile:    "dist/myapp/default.iprof",
		MarchNative:   true,
	})
	pgoJoined := strings.Join(pgo, " ")
	if !strings.Contains(pgoJoined, "--pgo=dist/myapp/default.iprof") || !strings.Contains(pgoJoined, "-march=native") {
		t.Errorf("pgo args missing profile or -march=native: %s", pgoJoined)
	}
}

func TestBuiltInExerciseProbesServerRoutes(t *testing.T) {
	var hits atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits.Add(1)
		w.WriteHeader(http.StatusOK)
	}))
	defer srv.Close()

	if err := BuiltInExercise(context.Background(), srv.URL); err != nil {
		t.Fatalf("BuiltInExercise failed: %v", err)
	}
	if hits.Load() < 10 {
		t.Fatalf("expected warm-up burst of requests, got %d", hits.Load())
	}
}
