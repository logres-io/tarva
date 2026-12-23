package dev

import (
	"context"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"tarva.dev/cli/internal/project"
)

// RunBlood builds and starts a Blood app, then rebuilds and restarts it whenever a source file
// changes, until ctx is cancelled. A build that fails leaves the running app alone.
func RunBlood(ctx context.Context, proj *project.Project, blood string, opts Options, stdout, stderr io.Writer) error {
	poll, debounce := opts.PollInterval, opts.Debounce
	if poll <= 0 {
		poll = 350 * time.Millisecond
	}
	if debounce <= 0 {
		debounce = 200 * time.Millisecond
	}
	out, err := os.MkdirTemp("", "tarva-blood-dev-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(out)
	binary := filepath.Join(out, "app")

	build := func() bool {
		// Built beside the running binary: replacing a running program's file can kill it.
		next := binary + ".next"
		cmd := exec.CommandContext(ctx, blood, "build", "--dev", proj.BloodEntry, "-o", next)
		cmd.Dir, cmd.Stdout, cmd.Stderr = proj.Dir, stdout, stderr
		if err := cmd.Run(); err != nil {
			if ctx.Err() == nil {
				fmt.Fprintln(stderr, "[dev] Build failed, waiting for the next change")
			}
			return false
		}
		return true
	}
	start := func() []*managedProc {
		if err := os.Rename(binary+".next", binary); err != nil {
			fmt.Fprintf(stderr, "[dev] %v\n", err)
			return nil
		}
		cmd := exec.Command(binary)
		cmd.Dir, cmd.Stdout, cmd.Stderr = proj.Dir, stdout, stderr
		cmd.Env = append(os.Environ(), bloodEnv(opts)...)
		if err := cmd.Start(); err != nil {
			fmt.Fprintf(stderr, "[dev] cannot start the app: %v\n", err)
			return nil
		}
		p := &managedProc{name: "web", cmd: cmd, done: make(chan struct{})}
		go func() {
			err := cmd.Wait()
			if err != nil && !stoppedBySignal(err) {
				fmt.Fprintf(stderr, "[dev] The app stopped (%v), waiting for the next change\n", err)
			}
			close(p.done)
		}()
		return []*managedProc{p}
	}

	seen := bloodSnapshot(proj.Dir)
	var procs []*managedProc
	defer func() { stopProcesses(procs) }()
	if build() {
		procs = start()
	}
	ticker := time.NewTicker(poll)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return nil
		case <-ticker.C:
		}
		if len(DiffSnapshots(seen, bloodSnapshot(proj.Dir))) == 0 {
			continue
		}
		// Let a save of several files finish.
		select {
		case <-ctx.Done():
			return nil
		case <-time.After(debounce):
		}
		now := bloodSnapshot(proj.Dir)
		changed := DiffSnapshots(seen, now)
		for i, path := range changed {
			if rel, err := filepath.Rel(proj.Dir, path); err == nil {
				changed[i] = rel
			}
		}
		seen = now
		fmt.Fprintf(stderr, "[dev] Rebuilding (%s)\n", strings.Join(changed, ", "))
		if build() {
			stopProcesses(procs)
			procs = start()
		}
	}
}

func bloodEnv(opts Options) []string {
	var env []string
	if opts.Host != "" {
		env = append(env, "HTTP_HOST="+opts.Host)
	}
	if opts.Port > 0 {
		env = append(env, fmt.Sprintf("HTTP_PORT=%d", opts.Port))
	}
	return env
}

func stoppedBySignal(err error) bool {
	exit, ok := err.(*exec.ExitError)
	if !ok {
		return false
	}
	status, ok := exit.Sys().(syscall.WaitStatus)
	return ok && status.Signaled()
}

// bloodSnapshot fingerprints the project's sources, and not Blood's own cache.
func bloodSnapshot(dir string) map[string]int64 {
	snap := make(map[string]int64)
	_ = filepath.WalkDir(dir, func(path string, d os.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if d.IsDir() {
			if path != dir && (strings.HasPrefix(d.Name(), ".") || d.Name() == "dist" || d.Name() == "storage") {
				return filepath.SkipDir
			}
			return nil
		}
		if filepath.Ext(path) != ".blood" && d.Name() != "package.lock" {
			return nil
		}
		if info, err := d.Info(); err == nil {
			snap[path] = fingerprint(info)
		}
		return nil
	})
	return snap
}
