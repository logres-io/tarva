package runner

import (
	"path/filepath"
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
