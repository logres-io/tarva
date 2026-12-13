package main

import (
	"fmt"
	"os"
	"os/exec"
	"sort"
	"strconv"
	"strings"
	"syscall"
	"time"
)

// Apps whose manifest names an image run in a Linux container pinned to fixed CPUs, with wrk in
// a second container on CPUs of its own and PostgreSQL on a third set. macOS cannot bind a
// process to cores; a cpuset can, and it is also what a small server looks like to a runtime
// that sizes itself from the cores it sees.
const (
	appContainer   = "lb-app"
	loadContainer  = "lb-load"
	probeContainer = "lb-probe"
	toolsImage     = "larajava-bench-tools"
)

// Pinning is which CPUs each part of a containerised run may use.
type Pinning struct {
	App   string
	Load  string
	DB    string
	Probe string
}

var (
	pin Pinning
	// pgHost is PostgreSQL's address on Docker's bridge, so apps reach it without a port proxy.
	pgHost string
)

func docker(args ...string) (string, error) {
	out, err := exec.Command("docker", args...).CombinedOutput()
	if err != nil {
		return "", fmt.Errorf("docker %s: %w: %s", strings.Join(args, " "), err, strings.TrimSpace(string(out)))
	}
	return strings.TrimSpace(string(out)), nil
}

// dockerSetup starts the two helper containers and pins PostgreSQL. The probe container owns
// the PID namespace that every app container joins: reading /proc from it shows the app's
// processes and threads, and costs the app's CPUs nothing.
func dockerSetup(scriptDir string) error {
	if _, err := docker("image", "inspect", "-f", "{{.Id}}", toolsImage); err != nil {
		return fmt.Errorf("the %s image is missing; build it with `docker build -t %s bench/docker/tools`", toolsImage, toolsImage)
	}
	dockerTeardown()
	if _, err := docker("run", "-d", "--name", loadContainer, "--network", "host", "--cpuset-cpus", pin.Load,
		"--ulimit", "nofile=65536:65536", toolsImage, "sleep", "infinity"); err != nil {
		return err
	}
	if _, err := docker("cp", scriptDir+"/.", loadContainer+":/scripts"); err != nil {
		return err
	}
	// --init reaps what an app leaves behind when it stops (its orphans become children of this
	// namespace's first process); SYS_PTRACE lets the probe read another user's smaps_rollup.
	if _, err := docker("run", "-d", "--name", probeContainer, "--init", "--cap-add", "SYS_PTRACE", "--network", "none",
		"--cpuset-cpus", pin.Probe, toolsImage, "sleep", "infinity"); err != nil {
		return err
	}
	if _, err := docker("update", "--cpuset-cpus", pin.DB, container); err != nil {
		return err
	}
	host, err := docker("inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", container)
	if err != nil || host == "" {
		return fmt.Errorf("could not find %s's address: %v", container, err)
	}
	pgHost = host
	return nil
}

// dockerTeardown removes the helper containers and gives PostgreSQL every CPU back.
func dockerTeardown() {
	exec.Command("docker", "rm", "-f", appContainer, loadContainer, probeContainer).Run()
	if cpus, err := docker("info", "--format", "{{.NCPU}}"); err == nil {
		if n, _ := strconv.Atoi(cpus); n > 0 {
			exec.Command("docker", "update", "--cpuset-cpus", fmt.Sprintf("0-%d", n-1), container).Run()
		}
	}
}

// expand fills in where PostgreSQL is for an app inside a container.
func expand(value string) string {
	value = strings.ReplaceAll(value, "${PG_HOST}", pgHost)
	return strings.ReplaceAll(value, "${PG_PORT}", "5432")
}

// startContainer runs the app's image on the app CPUs and returns once it answers. Start-up is
// counted from the moment Docker started the container's process to the first `200` seen from
// inside the VM, so creating the container is not part of it.
func startContainer(m *Manifest, logPath string) (*Server, time.Duration, error) {
	exec.Command("docker", "rm", "-f", appContainer).Run()
	if portOpen(m.Port) {
		return nil, 0, fmt.Errorf("port %d is already in use", m.Port)
	}
	logFile, err := os.Create(logPath)
	if err != nil {
		return nil, 0, err
	}
	args := []string{"run", "--rm", "--name", appContainer, "--network", "host", "--pid", "container:" + probeContainer,
		"--cpuset-cpus", pin.App, "--ulimit", "nofile=65536:65536"}
	names := make([]string, 0, len(m.Env))
	for name := range m.Env {
		names = append(names, name)
	}
	sort.Strings(names)
	for _, name := range names {
		args = append(args, "-e", name+"="+expand(m.Env[name]))
	}
	args = append(args, m.DockerArgs...)
	args = append(args, m.Image)
	args = append(args, m.Start...)
	cmd := exec.Command("docker", args...)
	cmd.Dir = m.dir
	cmd.Stdout = logFile
	cmd.Stderr = logFile
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	began := time.Now()
	if err := cmd.Start(); err != nil {
		logFile.Close()
		return nil, 0, err
	}
	server := &Server{cmd: cmd, pgid: cmd.Process.Pid, log: logFile, container: true}
	exited := make(chan error, 1)
	go func() { exited <- cmd.Wait() }()

	// Polled from the load container: the Mac reaches the port through a forwarder, which
	// would add its own delay to every start-up.
	ready := make(chan string, 1)
	go func() {
		script := fmt.Sprintf(`i=0; until curl -fs -o /dev/null -m 1 http://127.0.0.1:%d/api/text; do `+
			`i=$((i+1)); [ $i -gt 30000 ] && exit 1; sleep 0.002; done; date +%%s.%%N`, m.Port)
		out, err := exec.Command("docker", "exec", loadContainer, "sh", "-c", script).Output()
		if err != nil {
			ready <- ""
			return
		}
		ready <- strings.TrimSpace(string(out))
	}()

	select {
	case err := <-exited:
		logFile.Close()
		return nil, 0, fmt.Errorf("server exited during start-up: %v (see %s)", err, logPath)
	case stamp := <-ready:
		if stamp == "" {
			server.stop(m.Port)
			return nil, 0, fmt.Errorf("server did not answer (see %s)", logPath)
		}
		startup := time.Since(began)
		if started, err := docker("inspect", "-f", "{{.State.StartedAt}}", appContainer); err == nil {
			if at, err := time.Parse(time.RFC3339Nano, started); err == nil {
				if answered, ok := unixStamp(stamp); ok && answered.After(at) {
					startup = answered.Sub(at)
				}
			}
		}
		return server, startup, nil
	case <-time.After(90 * time.Second):
		server.stop(m.Port)
		return nil, 0, fmt.Errorf("server did not answer within 90s (see %s)", logPath)
	}
}

// unixStamp parses `date +%s.%N`.
func unixStamp(stamp string) (time.Time, bool) {
	whole, fraction, found := strings.Cut(stamp, ".")
	seconds, err := strconv.ParseInt(whole, 10, 64)
	if err != nil || !found {
		return time.Time{}, false
	}
	nanos, err := strconv.ParseInt(fraction, 10, 64)
	if err != nil {
		return time.Time{}, false
	}
	return time.Unix(seconds, nanos), true
}

// probeScript prints /proc for every process that is not the probe's own: the status, the
// memory roll-up, the stat line and every thread's status.
const probeScript = `own=$(cat /proc/self/cgroup)
for p in /proc/[0-9]*; do
  [ "$(cat $p/cgroup 2>/dev/null)" = "$own" ] && continue
  echo "@P"; cat $p/status $p/smaps_rollup 2>/dev/null
  echo "@S"; cat $p/stat 2>/dev/null
  echo "@T"; cat $p/task/*/status 2>/dev/null
done`

// containerUsage is usage() for an app in a container, read through the probe container.
func containerUsage() (Usage, error) {
	out, err := exec.Command("docker", "exec", probeContainer, "sh", "-c", probeScript).Output()
	if err != nil {
		return Usage{}, fmt.Errorf("reading /proc through %s: %w", probeContainer, err)
	}
	u := parseProcDump(string(out))
	if u.Processes == 0 {
		return u, fmt.Errorf("no app processes in %s", appContainer)
	}
	return u, nil
}

// parseProcDump sums what probeScript printed. The footprint is each process's proportional
// share of anonymous and shared memory plus what has been swapped out: the nearest thing Linux
// has to macOS's physical footprint, and unlike resident size it counts a page that forked
// workers share once, not once per worker. Linux does not count system calls per process.
func parseProcDump(dump string) Usage {
	var u Usage
	for _, process := range strings.Split(dump, "@P\n")[1:] {
		status, rest, _ := strings.Cut(process, "@S\n")
		stat, tasks, _ := strings.Cut(rest, "@T\n")
		fields := statusFields(status)
		if _, ok := fields["VmRSS"]; !ok {
			continue // a kernel thread, or a process that has exited and not been reaped
		}
		u.Processes++
		u.Threads += int(fields["Threads"])
		u.RSSBytes += fields["VmRSS"] * 1024
		if _, ok := fields["Pss_Anon"]; ok {
			u.FootprintBytes += (fields["Pss_Anon"] + fields["Pss_Shmem"] + fields["SwapPss"]) * 1024
		} else {
			u.FootprintBytes += (fields["RssAnon"] + fields["RssShmem"] + fields["VmSwap"]) * 1024
		}
		u.CPUSeconds += statCPUSeconds(stat)
		for _, line := range strings.Split(tasks, "\n") {
			name, value, found := strings.Cut(line, ":")
			if found && strings.HasSuffix(name, "voluntary_ctxt_switches") {
				n, _ := strconv.ParseInt(strings.TrimSpace(value), 10, 64)
				u.ContextSwitches += n
			}
		}
	}
	return u
}

// statCPUSeconds reads user plus system time from a /proc/<pid>/stat line, in clock ticks of
// 10 ms. The command name can hold spaces and brackets, so fields are counted from its end.
func statCPUSeconds(stat string) float64 {
	end := strings.LastIndexByte(stat, ')')
	if end < 0 {
		return 0
	}
	f := strings.Fields(stat[end+1:])
	if len(f) < 13 {
		return 0
	}
	user, _ := strconv.ParseFloat(f[11], 64)
	system, _ := strconv.ParseFloat(f[12], 64)
	return (user + system) / 100
}

func statusFields(status string) map[string]int64 {
	fields := map[string]int64{}
	for _, line := range strings.Split(status, "\n") {
		name, rest, found := strings.Cut(line, ":")
		if !found {
			continue
		}
		parts := strings.Fields(rest)
		if len(parts) == 0 {
			continue
		}
		if v, err := strconv.ParseInt(parts[0], 10, 64); err == nil {
			fields[name] = v
		}
	}
	return fields
}

// cgroupCPUSeconds is the CPU time the container's cgroup has used, which unlike a sum over
// live processes keeps the time of worker processes that have exited.
func cgroupCPUSeconds() (float64, bool) {
	out, err := exec.Command("docker", "exec", appContainer, "cat", "/sys/fs/cgroup/cpu.stat").Output()
	if err != nil {
		return 0, false
	}
	micros, ok := statusFields(strings.ReplaceAll(string(out), " ", ": "))["usage_usec"]
	return float64(micros) / 1e6, ok
}

// cgroupPeakBytes is the most memory the container's cgroup has been charged for, page cache
// and kernel memory included: what `docker stats` and an orchestrator's limit count.
func cgroupPeakBytes() int64 {
	out, err := exec.Command("docker", "exec", appContainer, "cat", "/sys/fs/cgroup/memory.peak").Output()
	if err != nil {
		return 0
	}
	n, _ := strconv.ParseInt(strings.TrimSpace(string(out)), 10, 64)
	return n
}

// imageBytes is the size of an image as Docker reports it.
func imageBytes(image string) int64 {
	out, err := docker("image", "inspect", "-f", "{{.Size}}", image)
	if err != nil {
		return 0
	}
	n, _ := strconv.ParseInt(out, 10, 64)
	return n
}

// dbConnections counts the connections open to an app's database, so that every app can be
// seen to use the pool size it was given.
func dbConnections(database string) int {
	sql := fmt.Sprintf(`select count(*) from pg_stat_activity where datname = '%s'`, database)
	out, err := exec.Command("docker", "exec", container, "psql", "-U", "postgres", "-At", "-c", sql).Output()
	if err != nil {
		return 0
	}
	n, _ := strconv.Atoi(strings.TrimSpace(string(out)))
	return n
}
