package runner

import (
	"path/filepath"
	"strings"
	"testing"
)

func TestCacheRoundTripAndParseExportOutput(t *testing.T) {
	cachePath := filepath.Join(t.TempDir(), ".larajava", "classpath.json")
	orig := &CachedRuntime{
		BuildHash:       "abc123",
		MainClass:       "app.Main",
		Classpath:       []string{"/tmp/classes", "/tmp/core.jar"},
		BuiltAtUnixNano: 123456789,
	}
	if err := SaveCache(cachePath, orig); err != nil {
		t.Fatal(err)
	}
	loaded, err := LoadCache(cachePath)
	if err != nil {
		t.Fatal(err)
	}
	if loaded.BuildHash != orig.BuildHash || loaded.MainClass != orig.MainClass || len(loaded.Classpath) != 2 {
		t.Fatalf("loaded mismatch: %+v vs %+v", loaded, orig)
	}

	out := "some gradle noise\nLARAJAVA_MAIN_CLASS=app.Main\nLARAJAVA_CLASSPATH=/a:/b\n"
	mainCls, cp := parseExportOutput(out)
	if mainCls != "app.Main" || cp != "/a:/b" {
		t.Fatalf("parseExportOutput = (%q, %q)", mainCls, cp)
	}
}

func TestWithLeanMallocKeepsWhatTheEnvironmentAlreadySays(t *testing.T) {
	for goos, setting := range map[string]string{"darwin": "MallocSpaceEfficient", "linux": "MALLOC_ARENA_MAX"} {
		set := leanMalloc([]string{"HOME=/h", setting + "=0"}, goos)
		if len(set) != 2 {
			t.Fatalf("%s: an existing setting must be left alone, got %v", goos, set)
		}
		added := leanMalloc([]string{"HOME=/h"}, goos)
		if len(added) != 2 || !strings.HasPrefix(added[1], setting+"=") {
			t.Fatalf("%s: got %v, want %s added", goos, added, setting)
		}
	}
	if other := leanMalloc([]string{"HOME=/h"}, "windows"); len(other) != 1 {
		t.Fatalf("windows has no such setting, got %v", other)
	}
}

func TestNativeHeapTrimmingIsOnlyAskedForOnLinux(t *testing.T) {
	const flag = "-XX:TrimNativeHeapInterval=1000"
	if !strings.Contains(strings.Join(defaultJVMArgs("linux"), " "), flag) {
		t.Fatalf("linux should get %s", flag)
	}
	if strings.Contains(strings.Join(defaultJVMArgs("darwin"), " "), flag) {
		t.Fatalf("macOS should not get %s", flag)
	}
}

func TestDefaultJVMArgsKeepCompactHeadersAndTwoCompilerThreads(t *testing.T) {
	t.Setenv("JAVA_OPTS", "")
	args := strings.Join(resolveJVMArgs(), " ")
	for _, want := range []string{"-XX:+UseSerialGC", "-XX:NewSize=32m", "-XX:+UseCompactObjectHeaders", "-XX:CICompilerCount=2", "--enable-native-access=ALL-UNNAMED"} {
		if !strings.Contains(args, want) {
			t.Fatalf("default JVM arguments %q lack %s", args, want)
		}
	}
}
