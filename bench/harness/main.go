// The cross-framework benchmark harness. See docs/design/benchmarks.md.
//
//	go build -C bench/harness -o bench-harness .
//	bench/harness/bench-harness bench/apps/larajava/bench.json bench/apps/laravel-go/bench.json ...
package main

import (
	"embed"
	"encoding/json"
	"flag"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

const container = "larajava-bench-pg"

//go:embed scripts/*.lua
var scripts embed.FS

func main() {
	rounds := flag.Int("rounds", 3, "start-measure-stop cycles per app")
	duration := flag.Duration("duration", 15*time.Second, "measured wrk run per endpoint")
	warmup := flag.Duration("warmup", 5*time.Second, "discarded wrk run per endpoint")
	settle := flag.Duration("settle", 5*time.Second, "idle time before reading idle memory")
	threads := flag.Int("threads", 4, "wrk threads")
	connections := flag.Int("connections", 64, "wrk connections")
	out := flag.String("out", "bench/results", "directory for results.json, results.md and server logs")
	skipBuild := flag.Bool("skip-build", false, "reuse existing build outputs (build time is not measured)")
	render := flag.String("render", "", "rewrite results.md from this results.json and exit")
	flag.Parse()
	if *render != "" {
		raw, err := os.ReadFile(*render)
		must(err)
		var results Results
		must(json.Unmarshal(raw, &results))
		must(os.WriteFile(filepath.Join(filepath.Dir(*render), "results.md"), []byte(results.markdown()), 0o644))
		return
	}
	if flag.NArg() == 0 {
		fmt.Fprintln(os.Stderr, "usage: harness [flags] <bench.json>...")
		os.Exit(2)
	}

	scriptDir, err := unpackScripts()
	must(err)
	defer os.RemoveAll(scriptDir)
	must(os.MkdirAll(filepath.Join(*out, "logs"), 0o755))
	opts := wrkOptions{threads: *threads, connections: *connections, scriptDir: scriptDir}

	results := &Results{
		When:        time.Now().Format("2006-01-02 15:04"),
		Machine:     machine(),
		Threads:     *threads,
		Connections: *connections,
		Duration:    duration.String(),
		Warmup:      warmup.String(),
	}

	var manifests []*Manifest
	for _, path := range flag.Args() {
		m, err := loadManifest(path)
		must(err)
		manifests = append(manifests, m)
		results.Apps = append(results.Apps, &AppResult{
			Name: m.Name, Versions: m.Versions, Notes: m.Notes, Start: m.Start, Env: m.publicEnv(),
		})
	}

	for i, m := range manifests {
		app := results.Apps[i]
		if *skipBuild {
			fmt.Printf("[%s] build skipped\n", m.Name)
		} else {
			fmt.Printf("[%s] clean + build\n", m.Name)
			if err := build(m, app); err != nil {
				app.Error = err.Error()
				fmt.Printf("[%s] FAILED: %v\n", m.Name, err)
				continue
			}
		}
		size, err := m.artifactBytes()
		if err != nil {
			app.Error = err.Error()
			fmt.Printf("[%s] FAILED: %v\n", m.Name, err)
			continue
		}
		app.ArtifactBytes = size
		fmt.Printf("[%s] built in %.1fs, %s\n", m.Name, app.BuildSeconds, mb(float64(size)))
	}

	// Rounds are interleaved across apps so heat and background noise fall on all of them alike.
	for round := 1; round <= *rounds; round++ {
		for i, m := range manifests {
			app := results.Apps[i]
			if app.Error != "" {
				continue
			}
			logPath := filepath.Join(*out, "logs", fmt.Sprintf("%s-round%d.log", m.Name, round))
			r, err := measure(m, logPath, *settle, *warmup, *duration, opts)
			if err != nil {
				app.Error = fmt.Sprintf("round %d: %v", round, err)
				fmt.Printf("[%s] round %d FAILED: %v\n", m.Name, round, err)
				continue
			}
			app.Rounds = append(app.Rounds, r)
		}
		write(results, *out)
	}
	write(results, *out)
	fmt.Printf("\nwrote %s/results.json and %s/results.md\n", *out, *out)
}

func build(m *Manifest, app *AppResult) error {
	for _, argv := range m.Clean {
		if err := run(m, argv); err != nil {
			return err
		}
	}
	began := time.Now()
	for _, argv := range m.Build {
		if err := run(m, argv); err != nil {
			return err
		}
	}
	app.BuildSeconds = time.Since(began).Seconds()
	return nil
}

func measure(m *Manifest, logPath string, settle, warmup, duration time.Duration, opts wrkOptions) (Round, error) {
	round := Round{Endpoints: map[string]Measure{}}
	if err := resetDatabase(m); err != nil {
		return round, err
	}
	server, startup, err := start(m, logPath)
	if err != nil {
		return round, err
	}
	defer server.stop(m.Port)
	round.StartupMillis = float64(startup.Microseconds()) / 1000

	time.Sleep(settle)
	idle, err := server.usage()
	if err != nil {
		return round, err
	}
	round.IdleRSSBytes = idle.RSSBytes
	round.Processes = idle.Processes
	fmt.Printf("[%s] up in %.0f ms, idle %s in %d process(es)\n",
		m.Name, round.StartupMillis, mb(float64(idle.RSSBytes)), idle.Processes)

	if failures := conform(m.baseURL()); len(failures) > 0 {
		return round, fmt.Errorf("does not conform to the contract:\n  %s", strings.Join(failures, "\n  "))
	}

	for _, e := range endpoints {
		if _, err := runWrk(m.baseURL(), e, warmup, opts); err != nil {
			return round, err
		}
		before, err := server.usage()
		if err != nil {
			return round, err
		}
		sampler := sample(server)
		began := time.Now()
		load, err := runWrk(m.baseURL(), e, duration, opts)
		elapsed := time.Since(began).Seconds()
		peak := sampler.stop()
		if err != nil {
			return round, err
		}
		after, err := server.usage()
		if err != nil {
			return round, err
		}
		measured := Measure{Load: load, PeakRSSBytes: peak, CPUCores: (after.CPUSeconds - before.CPUSeconds) / elapsed}
		if before.Processes > 1 || after.Processes > 1 {
			// Worker processes that are recycled take their CPU time with them, so the sum is not
			// a measurement. Reported as unknown.
			measured.CPUCores = -1
		}
		round.Endpoints[e.Key] = measured
		fmt.Printf("[%s] %-8s %10s req/s  p50 %-9s p99 %-9s peak %s  %s cores  errors %d\n",
			m.Name, e.Key, thousands(load.RequestsPerSec), latency(load.P50Micros), latency(load.P99Micros),
			mb(float64(peak)), cores(measured.CPUCores), load.Non2xx+load.SocketErrors)
	}
	return round, nil
}

// resetDatabase recreates the app's database from the seeded template, then runs the app's own
// setup commands, if it has any.
func resetDatabase(m *Manifest) error {
	for _, sql := range []string{
		fmt.Sprintf(`DROP DATABASE IF EXISTS %s WITH (FORCE)`, m.Database),
		fmt.Sprintf(`CREATE DATABASE %s TEMPLATE bench_template`, m.Database),
	} {
		out, err := exec.Command("docker", "exec", container, "psql", "-U", "postgres", "-q", "-c", sql).CombinedOutput()
		if err != nil {
			return fmt.Errorf("%s: %w: %s", sql, err, out)
		}
	}
	for _, argv := range m.Setup {
		if err := run(m, argv); err != nil {
			return err
		}
	}
	return nil
}

func write(results *Results, dir string) {
	raw, err := json.MarshalIndent(results, "", "  ")
	must(err)
	must(os.WriteFile(filepath.Join(dir, "results.json"), append(raw, '\n'), 0o644))
	for _, a := range results.Apps {
		if a.Error == "" && len(a.Rounds) > 0 {
			must(os.WriteFile(filepath.Join(dir, "results.md"), []byte(results.markdown()), 0o644))
			return
		}
	}
}

func machine() map[string]string {
	sysctl := func(key string) string {
		out, _ := exec.Command("sysctl", "-n", key).Output()
		return strings.TrimSpace(string(out))
	}
	command := func(name string, args ...string) string {
		out, _ := exec.Command(name, args...).CombinedOutput()
		return strings.TrimSpace(strings.SplitN(string(out), "\n", 2)[0])
	}
	memory := sysctl("hw.memsize")
	var bytes float64
	fmt.Sscanf(memory, "%g", &bytes)
	return map[string]string{
		"cpu":      sysctl("machdep.cpu.brand_string"),
		"cores":    sysctl("hw.ncpu"),
		"memory":   fmt.Sprintf("%.0f GB", bytes/(1<<30)),
		"os":       command("sw_vers", "-productName") + " " + command("sw_vers", "-productVersion"),
		"postgres": command("docker", "exec", container, "psql", "-U", "postgres", "-At", "-c", "show server_version"),
		"wrk":      command("wrk", "--version"),
	}
}

// unpackScripts writes the embedded wrk scripts to a temporary directory, so the harness runs
// from anywhere.
func unpackScripts() (string, error) {
	dir, err := os.MkdirTemp("", "larajava-bench-wrk")
	if err != nil {
		return "", err
	}
	entries, err := scripts.ReadDir("scripts")
	if err != nil {
		return "", err
	}
	for _, entry := range entries {
		raw, err := scripts.ReadFile("scripts/" + entry.Name())
		if err != nil {
			return "", err
		}
		if err := os.WriteFile(filepath.Join(dir, entry.Name()), raw, 0o644); err != nil {
			return "", err
		}
	}
	return dir, nil
}

func must(err error) {
	if err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		os.Exit(1)
	}
}
