package main

import (
	"fmt"
	"sort"
	"strings"
)

// Round is one start-measure-stop cycle of one app.
type Round struct {
	// StartupMillis is the median of the round's launches after the first; FirstStartupMillis is
	// the first, which also pays for file pages the system dropped since the app last ran.
	StartupMillis      float64 `json:"startup_ms"`
	FirstStartupMillis float64 `json:"first_startup_ms"`
	IdleRSSBytes       int64   `json:"idle_rss_bytes"`
	IdleFootprintBytes int64   `json:"idle_footprint_bytes"`
	IdleThreads        int     `json:"idle_threads"`
	// PeakFootprintBytes is the highest footprint the kernel recorded over the server's life.
	PeakFootprintBytes int64 `json:"peak_footprint_bytes"`
	// CgroupPeakBytes is the container's own peak, page cache and kernel memory included; zero
	// for an app that did not run in a container.
	CgroupPeakBytes int64              `json:"cgroup_peak_bytes,omitempty"`
	Processes       int                `json:"processes"`
	Endpoints       map[string]Measure `json:"endpoints"`
}

// Measure is one endpoint in one round. ContextSwitches and Syscalls are per request, and
// negative when they could not be measured.
type Measure struct {
	Load
	ColdRequestsPerSec float64 `json:"cold_requests_per_sec"`
	PeakRSSBytes       int64   `json:"peak_rss_bytes"`
	PeakFootprintBytes int64   `json:"peak_footprint_bytes"`
	PeakThreads        int     `json:"peak_threads"`
	CPUCores           float64 `json:"cpu_cores"`
	ContextSwitches    float64 `json:"context_switches_per_request"`
	Syscalls           float64 `json:"syscalls_per_request"`
	// DBConnections is the most connections seen open to the app's database during the run.
	DBConnections int `json:"db_connections"`
}

// AppResult is everything measured for one app.
type AppResult struct {
	Name          string            `json:"name"`
	Versions      string            `json:"versions"`
	Notes         string            `json:"notes,omitempty"`
	Start         []string          `json:"start"`
	Env           map[string]string `json:"env"`
	Runtime       map[string]string `json:"runtime,omitempty"`
	BuildSeconds  float64           `json:"build_seconds"`
	ArtifactBytes int64             `json:"artifact_bytes"`
	Image         string            `json:"image,omitempty"`
	ImageBytes    int64             `json:"image_bytes,omitempty"`
	Rounds        []Round           `json:"rounds"`
	Error         string            `json:"error,omitempty"`
}

// Results is the file written to bench/results.
type Results struct {
	When        string            `json:"when"`
	Machine     map[string]string `json:"machine"`
	Threads     int               `json:"wrk_threads"`
	Connections int               `json:"wrk_connections"`
	Duration    string            `json:"duration"`
	Cold        string            `json:"cold"`
	Warmup      string            `json:"warmup"`
	Apps        []*AppResult      `json:"apps"`
}

func median(values []float64) float64 {
	if len(values) == 0 {
		return 0
	}
	sorted := append([]float64(nil), values...)
	sort.Float64s(sorted)
	mid := len(sorted) / 2
	if len(sorted)%2 == 1 {
		return sorted[mid]
	}
	return (sorted[mid-1] + sorted[mid]) / 2
}

func (a *AppResult) over(pick func(Round) float64) float64 {
	values := make([]float64, 0, len(a.Rounds))
	for _, r := range a.Rounds {
		values = append(values, pick(r))
	}
	return median(values)
}

func (a *AppResult) endpoint(key string, pick func(Measure) float64) float64 {
	return a.over(func(r Round) float64 { return pick(r.Endpoints[key]) })
}

func (a *AppResult) peakRSS() float64 {
	return a.over(func(r Round) float64 {
		var peak int64
		for _, m := range r.Endpoints {
			if m.PeakRSSBytes > peak {
				peak = m.PeakRSSBytes
			}
		}
		return float64(peak)
	})
}

func mb(bytes float64) string {
	return fmt.Sprintf("%.0f MB", bytes/(1024*1024))
}

func latency(micros float64) string {
	if micros >= 1000 {
		return fmt.Sprintf("%.2f ms", micros/1000)
	}
	return fmt.Sprintf("%.0f µs", micros)
}

// cores renders CPU use; a negative value means it could not be measured.
func cores(v float64) string {
	if v < 0 {
		return "—"
	}
	return fmt.Sprintf("%.1f", v)
}

// perRequest renders a per-request count; a negative value means it could not be measured.
func perRequest(v float64) string {
	if v < 0 {
		return "—"
	}
	return fmt.Sprintf("%.1f", v)
}

func (a *AppResult) peakOf(pick func(Measure) float64) float64 {
	return a.over(func(r Round) float64 {
		var peak float64
		for _, m := range r.Endpoints {
			peak = max(peak, pick(m))
		}
		return peak
	})
}

// runtime renders the settings a JVM reported, in a fixed order.
func (a *AppResult) runtime() string {
	var parts []string
	for _, name := range []string{"UseCompactObjectHeaders", "UseSerialGC", "UseG1GC", "UseParallelGC", "UseZGC",
		"MaxHeapSize", "CICompilerCount", "TieredStopAtLevel", "ActiveProcessorCount", "AOTCache"} {
		value, ok := a.Runtime[name]
		if !ok || value == "" {
			continue
		}
		switch name {
		case "MaxHeapSize":
			var bytes float64
			fmt.Sscanf(value, "%g", &bytes)
			value = mb(bytes)
		case "AOTCache":
			value = "on"
		case "ActiveProcessorCount":
			if value == "-1" {
				continue
			}
		case "TieredStopAtLevel":
			if value == "4" {
				continue
			}
		}
		parts = append(parts, name+"="+value)
	}
	return strings.Join(parts, ", ")
}

func thousands(v float64) string {
	s := fmt.Sprintf("%.0f", v)
	var out []byte
	for i, c := range []byte(s) {
		if i > 0 && (len(s)-i)%3 == 0 {
			out = append(out, ',')
		}
		out = append(out, c)
	}
	return string(out)
}

// markdown renders the medians as the tables that go into docs/performance.md.
func (r *Results) markdown() string {
	var b strings.Builder
	var ok []*AppResult
	for _, a := range r.Apps {
		if a.Error == "" && len(a.Rounds) > 0 {
			ok = append(ok, a)
		}
	}

	fmt.Fprintf(&b, "# Cross-framework benchmark results\n\n")
	fmt.Fprintf(&b, "Run %s on %s (%s cores, %s, %s). PostgreSQL %s in Docker. ",
		r.When, r.Machine["cpu"], r.Machine["cores"], r.Machine["memory"], r.Machine["os"], r.Machine["postgres"])
	if containers := r.Machine["containers"]; containers != "" {
		fmt.Fprintf(&b, "Apps with an image ran in Linux containers (%s). ", containers)
	}
	if swap := r.Machine["swap"]; swap != "" {
		fmt.Fprintf(&b, "Swap when the run began: %s. ", swap)
	}
	fmt.Fprintf(&b, "Load: `wrk -t%d -c%d -d%s --latency`", r.Threads, r.Connections, r.Duration)
	if r.Cold != "" && r.Cold != "0s" {
		fmt.Fprintf(&b, " after a %s cold run (reported as \"First %s\") and a %s warm-up", r.Cold, r.Cold, r.Warmup)
	} else {
		fmt.Fprintf(&b, " after a %s warm-up", r.Warmup)
	}
	fmt.Fprintf(&b, "; every figure is the median of %d rounds.\n\n", len(ok[0].Rounds))
	fmt.Fprintf(&b, "Memory is the physical footprint: the dirty and compressed pages the process is charged for, ")
	fmt.Fprintf(&b, "summed over its process tree. Resident size is given beside it; it also counts file-backed pages ")
	fmt.Fprintf(&b, "and falls when the system compresses memory. For an app in a Linux container the footprint is its proportional ")
	fmt.Fprintf(&b, "share of anonymous and shared memory plus what is swapped out, the peak is the highest of samples taken twice a second, and the ")
	fmt.Fprintf(&b, "container peak is what its cgroup was charged, page cache and kernel memory included.\n\n")
	fmt.Fprintf(&b, "Start-up is from launching the process to its first `200`, as the median of each round's launches ")
	fmt.Fprintf(&b, "after the first. The first launch of a round is given beside it: it also pays for reading the ")
	fmt.Fprintf(&b, "program back from disk after the other apps have run.\n\n")

	fmt.Fprintf(&b, "## Footprint\n\n")
	fmt.Fprintf(&b, "| App | Build | Package | Start-up | First launch | Idle memory | Idle resident | Peak memory under load | Peak resident | Threads idle / peak | Processes | Database connections | Image | Container peak |\n")
	fmt.Fprintf(&b, "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n")
	for _, a := range ok {
		fmt.Fprintf(&b, "| %s | %.1f s | %s | %.0f ms | %s | %s | %s | %s | %s | %.0f / %.0f | %.0f | %s | %s | %s |\n",
			a.Name, a.BuildSeconds, mb(float64(a.ArtifactBytes)),
			a.over(func(r Round) float64 { return r.StartupMillis }),
			firstLaunch(a.over(func(r Round) float64 { return r.FirstStartupMillis })),
			mb(a.over(func(r Round) float64 { return float64(r.IdleFootprintBytes) })),
			mb(a.over(func(r Round) float64 { return float64(r.IdleRSSBytes) })),
			mb(a.peakOf(func(m Measure) float64 { return float64(m.PeakFootprintBytes) })),
			mb(a.peakRSS()),
			a.over(func(r Round) float64 { return float64(r.IdleThreads) }),
			a.peakOf(func(m Measure) float64 { return float64(m.PeakThreads) }),
			a.over(func(r Round) float64 { return float64(r.Processes) }),
			count(a.peakOf(func(m Measure) float64 { return float64(m.DBConnections) })),
			size(float64(a.ImageBytes)),
			size(a.over(func(r Round) float64 { return float64(r.CgroupPeakBytes) })))
	}

	for _, e := range endpoints {
		fmt.Fprintf(&b, "\n## `%s`\n\n", e.Title)
		fmt.Fprintf(&b, "| App | Requests/s | First %s | p50 | p90 | p99 | Peak memory | CPU cores | Context switches / request | System calls / request | Errors |\n", r.Cold)
		fmt.Fprintf(&b, "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n")
		for _, a := range ok {
			fmt.Fprintf(&b, "| %s | %s | %s | %s | %s | %s | %s | %s | %s | %s | %.0f |\n",
				a.Name,
				thousands(a.endpoint(e.Key, func(m Measure) float64 { return m.RequestsPerSec })),
				thousands(a.endpoint(e.Key, func(m Measure) float64 { return m.ColdRequestsPerSec })),
				latency(a.endpoint(e.Key, func(m Measure) float64 { return m.P50Micros })),
				latency(a.endpoint(e.Key, func(m Measure) float64 { return m.P90Micros })),
				latency(a.endpoint(e.Key, func(m Measure) float64 { return m.P99Micros })),
				mb(a.endpoint(e.Key, func(m Measure) float64 { return float64(m.PeakFootprintBytes) })),
				cores(a.endpoint(e.Key, func(m Measure) float64 { return m.CPUCores })),
				perRequest(a.endpoint(e.Key, func(m Measure) float64 { return m.ContextSwitches })),
				perRequest(a.endpoint(e.Key, func(m Measure) float64 { return m.Syscalls })),
				a.endpoint(e.Key, func(m Measure) float64 { return float64(m.Non2xx + m.SocketErrors) }))
		}
	}

	fmt.Fprintf(&b, "\n## What was run\n\n")
	fmt.Fprintf(&b, "| App | Versions | Start command | What the JVM reported | Notes |\n|---|---|---|---|---|\n")
	for _, a := range r.Apps {
		notes := a.Notes
		if a.Error != "" {
			notes = "**Failed:** " + a.Error
		}
		fmt.Fprintf(&b, "| %s | %s | `%s` | %s | %s |\n", a.Name, a.Versions, strings.Join(a.Start, " "),
			a.runtime(), strings.ReplaceAll(notes, "\n", " "))
	}
	return b.String()
}

// firstLaunch prints a first-launch time, or a dash for results recorded before it was measured.
func firstLaunch(millis float64) string {
	if millis <= 0 {
		return "—"
	}
	return fmt.Sprintf("%.0f ms", millis)
}

// count prints a whole number, or a dash when it was not measured.
func count(v float64) string {
	if v <= 0 {
		return "—"
	}
	return fmt.Sprintf("%.0f", v)
}

// size prints megabytes, or a dash when there is nothing to report.
func size(bytes float64) string {
	if bytes <= 0 {
		return "—"
	}
	return mb(bytes)
}
