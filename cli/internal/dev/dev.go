package dev

import (
	"bufio"
	"context"
	"fmt"
	"io"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/belac/larajava/cli/internal/jdk"
	"github.com/belac/larajava/cli/internal/project"
	"github.com/belac/larajava/cli/internal/runner"
)

// Options configures `lj dev`.
type Options struct {
	Host         string
	Port         int
	WithQueue    bool
	WithSchedule bool
	PollInterval time.Duration
	Debounce     time.Duration
}

// WatchSnapshot walks dirs and records size+mtime fingerprints for watched source/config files.
func WatchSnapshot(dirs []string) (map[string]int64, error) {
	snap := make(map[string]int64)
	for _, root := range dirs {
		info, err := os.Stat(root)
		if err != nil {
			continue
		}
		if !info.IsDir() {
			snap[root] = fingerprint(info)
			continue
		}
		err = filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
			if err != nil {
				return nil
			}
			if d.IsDir() {
				name := d.Name()
				if name == "build" || name == ".gradle" || name == ".larajava" || name == ".git" {
					return filepath.SkipDir
				}
				return nil
			}
			if !isWatchedFile(path) {
				return nil
			}
			fi, err := d.Info()
			if err != nil {
				return nil
			}
			snap[path] = fingerprint(fi)
			return nil
		})
		if err != nil {
			return nil, err
		}
	}
	return snap, nil
}

// DiffSnapshots returns sorted paths that were added, modified, or deleted between prev and curr.
func DiffSnapshots(prev, curr map[string]int64) []string {
	var changed []string
	for k, v := range curr {
		if pv, ok := prev[k]; !ok || pv != v {
			changed = append(changed, k)
		}
	}
	for k := range prev {
		if _, ok := curr[k]; !ok {
			changed = append(changed, k)
		}
	}
	sort.Strings(changed)
	return changed
}

func isWatchedFile(path string) bool {
	base := filepath.Base(path)
	if base == ".env" || base == "build.gradle.kts" || base == "build.gradle" {
		return true
	}
	switch strings.ToLower(filepath.Ext(base)) {
	case ".java", ".jte", ".xml", ".properties", ".sql":
		return true
	default:
		return false
	}
}

func fingerprint(info fs.FileInfo) int64 {
	return info.ModTime().UnixNano() ^ (info.Size() << 16)
}

// Run starts `serve` (and optional queue/schedule workers), watches sources, incrementally
// recompiles, and restarts processes on changes until ctx is cancelled. When the project has
// a package.json with a dev script, it also runs Vite's development server.
func Run(ctx context.Context, proj *project.Project, j *jdk.JDK, opts Options, stdout, stderr io.Writer) error {
	poll := opts.PollInterval
	if poll <= 0 {
		poll = 350 * time.Millisecond
	}
	debounce := opts.Debounce
	if debounce <= 0 {
		debounce = 200 * time.Millisecond
	}

	rt, err := runner.ResolveRuntime(ctx, proj, j, stderr)
	if err != nil {
		return err
	}

	watchTargets := []string{
		filepath.Join(proj.Dir, "src", "main"),
		filepath.Join(proj.Dir, ".env"),
		filepath.Join(proj.Dir, "build.gradle.kts"),
	}
	prevSnap, err := WatchSnapshot(watchTargets)
	if err != nil {
		return err
	}

	var outMu sync.Mutex
	vite := startVite(ctx, proj.Dir, &outMu, stdout, stderr)
	defer stopVite(vite, proj.Dir)

	procs := startProcesses(ctx, proj, j, rt, opts, &outMu, stdout, stderr)
	// The slice is replaced on every restart, so stop whichever processes are current.
	defer func() { stopProcesses(procs) }()

	ticker := time.NewTicker(poll)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return nil
		case <-ticker.C:
			currSnap, err := WatchSnapshot(watchTargets)
			if err != nil {
				continue
			}
			changed := DiffSnapshots(prevSnap, currSnap)
			if len(changed) == 0 {
				continue
			}

			// Brief debounce so multi-file saves trigger one compile.
			select {
			case <-ctx.Done():
				return nil
			case <-time.After(debounce):
			}
			if settled, err := WatchSnapshot(watchTargets); err == nil {
				currSnap = settled
				changed = DiffSnapshots(prevSnap, currSnap)
			}
			prevSnap = currSnap

			relChanged := make([]string, 0, len(changed))
			buildChanged := false
			for _, p := range changed {
				if filepath.Base(p) == "build.gradle.kts" || filepath.Base(p) == "build.gradle" {
					buildChanged = true
				}
				if rel, err := filepath.Rel(proj.Dir, p); err == nil {
					relChanged = append(relChanged, rel)
				} else {
					relChanged = append(relChanged, p)
				}
			}
			writePrefixed(&outMu, stderr, "dev", fmt.Sprintf("Change detected (%s), rebuilding...", strings.Join(relChanged, ", ")))

			var nextRt *runner.CachedRuntime
			if buildChanged {
				nextRt, err = runner.ResolveRuntime(ctx, proj, j, stderr)
			} else {
				err = runner.CompileClasses(ctx, proj, j, stderr)
				nextRt = rt
			}
			if err != nil {
				writePrefixed(&outMu, stderr, "dev", fmt.Sprintf("Build failed: %v (waiting for next change)", err))
				continue
			}

			rt = nextRt
			writePrefixed(&outMu, stderr, "dev", "Restarting...")
			stopProcesses(procs)
			procs = startProcesses(ctx, proj, j, rt, opts, &outMu, stdout, stderr)
		}
	}
}

type managedProc struct {
	name string
	cmd  *exec.Cmd
	done chan struct{}
}

func startProcesses(ctx context.Context, proj *project.Project, j *jdk.JDK, rt *runner.CachedRuntime, opts Options, mu *sync.Mutex, stdout, stderr io.Writer) []*managedProc {
	var specs []struct {
		name string
		args []string
	}
	serveArgs := []string{"serve"}
	if opts.Host != "" {
		serveArgs = append(serveArgs, "--host", opts.Host)
	}
	if opts.Port > 0 {
		serveArgs = append(serveArgs, "--port", fmt.Sprintf("%d", opts.Port))
	}
	specs = append(specs, struct {
		name string
		args []string
	}{name: "web", args: serveArgs})

	if opts.WithQueue {
		specs = append(specs, struct {
			name string
			args []string
		}{name: "queue", args: []string{"queue:work"}})
	}
	if opts.WithSchedule {
		specs = append(specs, struct {
			name string
			args []string
		}{name: "schedule", args: []string{"schedule:work"}})
	}

	var procs []*managedProc
	for _, s := range specs {
		cmd := runner.BuildJavaCommand(ctx, proj, j, rt, s.args)
		outPipe, _ := cmd.StdoutPipe()
		errPipe, _ := cmd.StderrPipe()
		if err := cmd.Start(); err != nil {
			writePrefixed(mu, stderr, s.name, fmt.Sprintf("failed to start: %v", err))
			continue
		}
		mp := &managedProc{name: s.name, cmd: cmd, done: make(chan struct{})}
		if outPipe != nil {
			go streamPrefixed(mu, stdout, s.name, outPipe)
		}
		if errPipe != nil {
			go streamPrefixed(mu, stderr, s.name, errPipe)
		}
		go func(p *managedProc) {
			_ = p.cmd.Wait()
			close(p.done)
		}(mp)
		procs = append(procs, mp)
	}
	return procs
}

func stopProcesses(procs []*managedProc) {
	for _, p := range procs {
		if p.cmd.Process != nil {
			_ = p.cmd.Process.Signal(syscall.SIGTERM)
		}
	}
	deadline := time.NewTimer(3 * time.Second)
	defer deadline.Stop()
	for _, p := range procs {
		select {
		case <-p.done:
		case <-deadline.C:
			if p.cmd.Process != nil {
				_ = p.cmd.Process.Kill()
			}
			<-p.done
		}
	}
}

func streamPrefixed(mu *sync.Mutex, dst io.Writer, label string, src io.Reader) {
	sc := bufio.NewScanner(src)
	sc.Buffer(make([]byte, 0, 64*1024), 1024*1024)
	for sc.Scan() {
		writePrefixed(mu, dst, label, sc.Text())
	}
}

func writePrefixed(mu *sync.Mutex, dst io.Writer, label, line string) {
	mu.Lock()
	defer mu.Unlock()
	fmt.Fprintf(dst, "[%s] %s\n", label, line)
}
