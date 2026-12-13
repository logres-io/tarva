package dev

import (
	"context"
	"encoding/json"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"sync"
	"time"
)

// HasScript reports whether dir has a package.json with the named npm script.
func HasScript(dir, script string) bool {
	raw, err := os.ReadFile(filepath.Join(dir, "package.json"))
	if err != nil {
		return false
	}
	var pkg struct {
		Scripts map[string]string `json:"scripts"`
	}
	if err := json.Unmarshal(raw, &pkg); err != nil {
		return false
	}
	_, ok := pkg.Scripts[script]
	return ok
}

// HasNodeModules reports whether the project's npm packages are installed.
func HasNodeModules(dir string) bool {
	info, err := os.Stat(filepath.Join(dir, "node_modules"))
	return err == nil && info.IsDir()
}

// startVite runs `npm run dev` beside the server when the project has a frontend. Vite serves
// the assets and reloads the browser itself, so it keeps running while the Java side restarts.
// It returns nil when there is nothing to run.
func startVite(ctx context.Context, dir string, mu *sync.Mutex, stdout, stderr io.Writer) *managedProc {
	if !HasScript(dir, "dev") {
		return nil
	}
	if !HasNodeModules(dir) {
		writePrefixed(mu, stderr, "vite", "package.json has a dev script but node_modules is missing: run `npm install`, then start `seroni dev` again")
		return nil
	}
	npm, err := exec.LookPath("npm")
	if err != nil {
		writePrefixed(mu, stderr, "vite", "npm was not found on PATH, so the frontend is not served: install Node.js")
		return nil
	}

	cmd := exec.CommandContext(ctx, npm, "run", "dev")
	cmd.Dir = dir
	// Stopping it must also stop the node process npm starts.
	ownProcessGroup(cmd)
	cmd.Cancel = func() error { return terminateTree(cmd) }
	cmd.WaitDelay = 3 * time.Second
	outPipe, _ := cmd.StdoutPipe()
	errPipe, _ := cmd.StderrPipe()
	if err := cmd.Start(); err != nil {
		writePrefixed(mu, stderr, "vite", "failed to start: "+err.Error())
		return nil
	}
	mp := &managedProc{name: "vite", cmd: cmd, done: make(chan struct{})}
	if outPipe != nil {
		go streamPrefixed(mu, stdout, "vite", outPipe)
	}
	if errPipe != nil {
		go streamPrefixed(mu, stderr, "vite", errPipe)
	}
	go func() {
		_ = cmd.Wait()
		close(mp.done)
	}()
	return mp
}

// stopVite stops the development server and everything it started, then removes the hot
// file if the server left it behind, so the application goes back to the built assets.
func stopVite(p *managedProc, dir string) {
	if p == nil {
		return
	}
	_ = terminateTree(p.cmd)
	select {
	case <-p.done:
	case <-time.After(3 * time.Second):
		_ = killTree(p.cmd)
		<-p.done
	}
	_ = os.Remove(filepath.Join(dir, "public", "hot"))
}
