package main

import (
	"fmt"
	"sort"
	"strings"
)

// Round is one start-measure-stop cycle of one app.
type Round struct {
	StartupMillis float64            `json:"startup_ms"`
	IdleRSSBytes  int64              `json:"idle_rss_bytes"`
	Processes     int                `json:"processes"`
	Endpoints     map[string]Measure `json:"endpoints"`
}

// Measure is one endpoint in one round.
type Measure struct {
	Load
	PeakRSSBytes int64   `json:"peak_rss_bytes"`
	CPUCores     float64 `json:"cpu_cores"`
}

// AppResult is everything measured for one app.
type AppResult struct {
	Name          string            `json:"name"`
	Versions      string            `json:"versions"`
	Notes         string            `json:"notes,omitempty"`
	Start         []string          `json:"start"`
	Env           map[string]string `json:"env"`
	BuildSeconds  float64           `json:"build_seconds"`
	ArtifactBytes int64             `json:"artifact_bytes"`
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
	fmt.Fprintf(&b, "Load: `wrk -t%d -c%d -d%s --latency` after a %s warm-up; every figure is the median of %d rounds.\n\n",
		r.Threads, r.Connections, r.Duration, r.Warmup, len(ok[0].Rounds))

	fmt.Fprintf(&b, "## Footprint\n\n")
	fmt.Fprintf(&b, "| App | Build | Package | Start-up | Idle memory | Peak memory under load | Processes |\n")
	fmt.Fprintf(&b, "|---|---:|---:|---:|---:|---:|---:|\n")
	for _, a := range ok {
		fmt.Fprintf(&b, "| %s | %.1f s | %s | %.0f ms | %s | %s | %.0f |\n",
			a.Name, a.BuildSeconds, mb(float64(a.ArtifactBytes)),
			a.over(func(r Round) float64 { return r.StartupMillis }),
			mb(a.over(func(r Round) float64 { return float64(r.IdleRSSBytes) })),
			mb(a.peakRSS()),
			a.over(func(r Round) float64 { return float64(r.Processes) }))
	}

	for _, e := range endpoints {
		fmt.Fprintf(&b, "\n## `%s`\n\n", e.Title)
		fmt.Fprintf(&b, "| App | Requests/s | p50 | p90 | p99 | Peak memory | CPU cores used | Errors |\n")
		fmt.Fprintf(&b, "|---|---:|---:|---:|---:|---:|---:|---:|\n")
		for _, a := range ok {
			fmt.Fprintf(&b, "| %s | %s | %s | %s | %s | %s | %s | %.0f |\n",
				a.Name,
				thousands(a.endpoint(e.Key, func(m Measure) float64 { return m.RequestsPerSec })),
				latency(a.endpoint(e.Key, func(m Measure) float64 { return m.P50Micros })),
				latency(a.endpoint(e.Key, func(m Measure) float64 { return m.P90Micros })),
				latency(a.endpoint(e.Key, func(m Measure) float64 { return m.P99Micros })),
				mb(a.endpoint(e.Key, func(m Measure) float64 { return float64(m.PeakRSSBytes) })),
				cores(a.endpoint(e.Key, func(m Measure) float64 { return m.CPUCores })),
				a.endpoint(e.Key, func(m Measure) float64 { return float64(m.Non2xx + m.SocketErrors) }))
		}
	}

	fmt.Fprintf(&b, "\n## What was run\n\n")
	fmt.Fprintf(&b, "| App | Versions | Start command | Notes |\n|---|---|---|---|\n")
	for _, a := range r.Apps {
		notes := a.Notes
		if a.Error != "" {
			notes = "**Failed:** " + a.Error
		}
		fmt.Fprintf(&b, "| %s | %s | `%s` | %s |\n", a.Name, a.Versions, strings.Join(a.Start, " "),
			strings.ReplaceAll(notes, "\n", " "))
	}
	return b.String()
}
