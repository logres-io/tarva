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
	cold := flag.Duration("cold", 5*time.Second, "first wrk run per endpoint, reported as the cold throughput (0 to skip)")
	warmup := flag.Duration("warmup", 20*time.Second, "discarded wrk run per endpoint, after the cold run")
	settle := flag.Duration("settle", 5*time.Second, "idle time before reading idle memory")
	launches := flag.Int("launches", 5, "times each app is started per round; start-up is the median of all but the first")
	threads := flag.Int("threads", 4, "wrk threads")
	connections := flag.Int("connections", 64, "wrk connections")
	out := flag.String("out", "bench/results", "directory for results.json, results.md and server logs")
	skipBuild := flag.Bool("skip-build", false, "reuse existing build outputs (build time is not measured)")
	flag.StringVar(&pin.App, "app-cpus", "0-3", "CPUs for an app that runs in a container (a manifest with an image)")
	flag.StringVar(&pin.Load, "load-cpus", "4-7", "CPUs for wrk when the app runs in a container")
	flag.StringVar(&pin.DB, "db-cpus", "8-12", "CPUs for PostgreSQL when the app runs in a container")
	flag.StringVar(&pin.Probe, "probe-cpus", "13", "CPU for the container that reads the app's /proc")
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
		Cold:        cold.String(),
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

	for _, m := range manifests {
		if m.Image != "" {
			must(dockerSetup(scriptDir))
			defer dockerTeardown()
			results.Machine["containers"] = machineContainers()
			break
		}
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
		if m.Image != "" {
			app.Image = m.Image
			app.ImageBytes = imageBytes(m.Image)
		}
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
			r, err := measure(m, app, logPath, *launches, *settle, *cold, *warmup, *duration, opts)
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
	// A build may need to run the app once (an AOT training run), so its database exists first.
	if err := recreateDatabase(m); err != nil {
		return err
	}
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

func measure(m *Manifest, app *AppResult, logPath string, launches int, settle, cold, warmup, duration time.Duration, opts wrkOptions) (Round, error) {
	round := Round{Endpoints: map[string]Measure{}}
	opts.inContainer = m.Image != ""
	if err := resetDatabase(m); err != nil {
		return round, err
	}
	server, startup, err := start(m, logPath)
	if err != nil {
		return round, err
	}
	defer func() { server.stop(m.Port) }()
	// The first launch of a round pays for whatever the system has dropped since the app last
	// ran: its file pages, and on macOS the check of a new binary's signature. Starting it again
	// shows what the app itself needs.
	round.FirstStartupMillis = float64(startup.Microseconds()) / 1000
	round.StartupMillis = round.FirstStartupMillis
	var again []float64
	for i := 1; i < launches; i++ {
		server.stop(m.Port)
		if server, startup, err = start(m, logPath); err != nil {
			return round, err
		}
		again = append(again, float64(startup.Microseconds())/1000)
	}
	if len(again) > 0 {
		round.StartupMillis = median(again)
	}

	time.Sleep(settle)
	idle, err := server.usage()
	if err != nil {
		return round, err
	}
	round.IdleRSSBytes = idle.RSSBytes
	round.IdleFootprintBytes = idle.FootprintBytes
	round.IdleThreads = idle.Threads
	round.Processes = idle.Processes
	if app.Runtime == nil {
		app.Runtime = runtimeFlags(m, server)
	}
	fmt.Printf("[%s] up in %.0f ms (first launch %.0f ms), idle %s resident, %s footprint, %d thread(s) in %d process(es)\n",
		m.Name, round.StartupMillis, round.FirstStartupMillis, mb(float64(idle.RSSBytes)), mb(float64(idle.FootprintBytes)),
		idle.Threads, idle.Processes)

	if failures := conform(m.baseURL()); len(failures) > 0 {
		return round, fmt.Errorf("does not conform to the contract:\n  %s", strings.Join(failures, "\n  "))
	}

	for _, e := range endpoints {
		// The first seconds of load on a route are the cold figure: what a server just started,
		// or one that has not served this route yet, delivers before it has warmed up.
		var coldRate float64
		if cold > 0 {
			first, err := runWrk(m.baseURL(), e, cold, opts)
			if err != nil {
				return round, err
			}
			coldRate = first.RequestsPerSec
		}
		if warmup > 0 {
			if _, err := runWrk(m.baseURL(), e, warmup, opts); err != nil {
				return round, err
			}
		}
		before, err := server.usage()
		if err != nil {
			return round, err
		}
		if cpu, ok := containerCPU(server); ok {
			before.CPUSeconds = cpu
		}
		sampler := sample(server, m.Database)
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
		cpu, wholeContainer := containerCPU(server)
		if wholeContainer {
			after.CPUSeconds = cpu
		}
		measured := Measure{
			DBConnections:      peak.DBConnections,
			Load:               load,
			ColdRequestsPerSec: coldRate,
			PeakRSSBytes:       peak.RSSBytes,
			PeakFootprintBytes: peak.FootprintBytes,
			PeakThreads:        peak.Threads,
			CPUCores:           (after.CPUSeconds - before.CPUSeconds) / elapsed,
			ContextSwitches:    -1,
			Syscalls:           -1,
		}
		if before.Processes > 1 || after.Processes > 1 {
			// Worker processes that are recycled take their CPU time and counters with them, so
			// the sums are not measurements. Reported as unknown, except for CPU time when a
			// container's cgroup has kept the total.
			if !wholeContainer {
				measured.CPUCores = -1
			}
		} else if load.Requests > 0 {
			measured.ContextSwitches = float64(after.ContextSwitches-before.ContextSwitches) / float64(load.Requests)
			if !server.container {
				measured.Syscalls = float64(after.Syscalls-before.Syscalls) / float64(load.Requests)
			}
		}
		round.Endpoints[e.Key] = measured
		fmt.Printf("[%s] %-8s %10s req/s (cold %s)  p50 %-9s p99 %-9s footprint %s  %s cores  %s switches/req  %s syscalls/req  errors %d\n",
			m.Name, e.Key, thousands(load.RequestsPerSec), thousands(coldRate), latency(load.P50Micros), latency(load.P99Micros),
			mb(float64(peak.FootprintBytes)), cores(measured.CPUCores), perRequest(measured.ContextSwitches),
			perRequest(measured.Syscalls), load.Non2xx+load.SocketErrors)
	}
	if last, err := server.usage(); err == nil {
		round.PeakFootprintBytes = last.PeakFootprintBytes
	}
	if server.container {
		// Linux keeps no lifetime peak of anonymous memory, so it is the highest sample.
		for _, e := range round.Endpoints {
			round.PeakFootprintBytes = max(round.PeakFootprintBytes, e.PeakFootprintBytes)
		}
		round.CgroupPeakBytes = cgroupPeakBytes()
	}
	return round, nil
}

// runtimeFlags records the settings a JVM is actually running with, as the JVM itself reports
// them, so that defaults which depend on the machine or the JDK (compact object headers, the
// collector, the heap limit, the number of compiler threads) are in the results and not assumed.
// Empty for anything that is not a JVM or that jcmd cannot reach.
func runtimeFlags(m *Manifest, server *Server) map[string]string {
	if filepath.Base(m.Start[0]) != "java" {
		return map[string]string{}
	}
	jcmd := exec.Command("jcmd", fmt.Sprint(server.cmd.Process.Pid), "VM.flags", "-all")
	if server.container {
		// Pid 0 is every JVM jcmd can see, which in the app's container is the app.
		jcmd = exec.Command("docker", "exec", appContainer, "jcmd", "0", "VM.flags", "-all")
	}
	out, err := jcmd.Output()
	if err != nil {
		return map[string]string{}
	}
	wanted := map[string]bool{
		"UseCompactObjectHeaders": true, "UseSerialGC": true, "UseG1GC": true, "UseParallelGC": true, "UseZGC": true,
		"MaxHeapSize": true, "InitialHeapSize": true, "CICompilerCount": true, "TieredStopAtLevel": true,
		"AOTCache": true, "ActiveProcessorCount": true,
	}
	flags := map[string]string{}
	for _, line := range strings.Split(string(out), "\n") {
		f := strings.Fields(line)
		// "     bool UseCompactObjectHeaders                  = true        {product} {default}"
		if len(f) < 4 || !wanted[f[1]] || f[2] != "=" {
			continue
		}
		value := f[3]
		if strings.HasPrefix(value, "{") {
			value = ""
		}
		if strings.HasPrefix(f[1], "Use") && value == "false" {
			continue
		}
		flags[f[1]] = value
	}
	return flags
}

// recreateDatabase replaces the app's database with a copy of the seeded template.
func recreateDatabase(m *Manifest) error {
	for _, sql := range []string{
		fmt.Sprintf(`DROP DATABASE IF EXISTS %s WITH (FORCE)`, m.Database),
		fmt.Sprintf(`CREATE DATABASE %s TEMPLATE bench_template`, m.Database),
	} {
		out, err := exec.Command("docker", "exec", container, "psql", "-U", "postgres", "-q", "-c", sql).CombinedOutput()
		if err != nil {
			return fmt.Errorf("%s: %w: %s", sql, err, out)
		}
	}
	return nil
}

// resetDatabase recreates the app's database from the seeded template, then runs the app's own
// setup commands, if it has any.
func resetDatabase(m *Manifest) error {
	if err := recreateDatabase(m); err != nil {
		return err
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
		"swap":     sysctl("vm.swapusage"),
		"os":       command("sw_vers", "-productName") + " " + command("sw_vers", "-productVersion"),
		"postgres": command("docker", "exec", container, "psql", "-U", "postgres", "-At", "-c", "show server_version"),
		"wrk":      command("wrk", "--version"),
	}
}

// containerCPU is the CPU time of an app's whole container, when it runs in one.
func containerCPU(server *Server) (float64, bool) {
	if !server.container {
		return 0, false
	}
	return cgroupCPUSeconds()
}

// machineContainers describes where containerised apps ran, for the results.
func machineContainers() string {
	info, _ := docker("info", "--format", "{{.OperatingSystem}}, Linux {{.KernelVersion}}, {{.NCPU}} CPUs")
	wrk, _ := docker("exec", loadContainer, "sh", "-c", "wrk --version | head -1")
	return fmt.Sprintf("%s; apps pinned to CPUs %s, wrk (%s) to %s, PostgreSQL to %s",
		info, pin.App, strings.TrimSpace(strings.SplitN(wrk, "[", 2)[0]), pin.Load, pin.DB)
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
