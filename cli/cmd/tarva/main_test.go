package main

import (
	"bytes"
	"context"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"testing"
	"time"

	"tarva.dev/cli/internal/project"
)

// Node.js runs a watched program as a child of its own, which must not outlive `tarva dev`.
func TestTypeScriptDevLeavesNoServerBehind(t *testing.T) {
	for _, runtime := range []string{"node", "bun"} {
		t.Run(runtime, func(t *testing.T) {
			if _, err := exec.LookPath(runtime); err != nil {
				t.Skip(runtime + " is not installed")
			}
			free, err := net.Listen("tcp", "127.0.0.1:0")
			if err != nil {
				t.Fatal(err)
			}
			port := free.Addr().(*net.TCPAddr).Port
			address := free.Addr().String()
			free.Close()

			dir := t.TempDir()
			if err := os.Mkdir(filepath.Join(dir, "src"), 0o755); err != nil {
				t.Fatal(err)
			}
			source := "import { createServer } from \"node:http\";\ncreateServer((_, res) => res.end()).listen(Number(process.env.HTTP_PORT), \"127.0.0.1\");\n"
			if err := os.WriteFile(filepath.Join(dir, "src", "main.ts"), []byte(source), 0o644); err != nil {
				t.Fatal(err)
			}
			if err := os.WriteFile(filepath.Join(dir, "package.json"), []byte(`{"type":"module"}`), 0o644); err != nil {
				t.Fatal(err)
			}
			listening := func() bool {
				conn, err := net.DialTimeout("tcp", address, time.Second)
				if err == nil {
					conn.Close()
				}
				return err == nil
			}
			ctx, cancel := context.WithCancel(context.Background())
			defer cancel()
			done := make(chan struct{})
			// A file, and not a buffer: Go would wait for whoever still holds a pipe.
			log, err := os.Create(filepath.Join(dir, "log"))
			if err != nil {
				t.Fatal(err)
			}
			defer log.Close()
			go func() {
				defer close(done)
				runTypeScriptDev(ctx, &project.Project{Dir: dir, TSRuntime: runtime}, "", port, log, log)
			}()
			for deadline := time.Now().Add(20 * time.Second); !listening(); time.Sleep(50 * time.Millisecond) {
				if time.Now().After(deadline) {
					raw, _ := os.ReadFile(log.Name())
					t.Fatalf("never started:\n%s", bytes.TrimSpace(raw))
				}
			}
			cancel()
			<-done
			for deadline := time.Now().Add(3 * time.Second); listening(); time.Sleep(50 * time.Millisecond) {
				if time.Now().After(deadline) {
					t.Fatal("the server still runs")
				}
			}
		})
	}
}
