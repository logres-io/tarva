package main

import (
	"fmt"
	"net"
	"net/http"
	"os"
	"os/exec"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
)

// Server is one running app: a process group the harness started and will stop.
type Server struct {
	cmd  *exec.Cmd
	pgid int
	log  *os.File
	// container is true when the process group is a `docker run` and the app is in appContainer.
	container bool
}

// run executes a build-style command in the app's directory and fails on a non-zero exit.
func run(m *Manifest, argv []string) error {
	cmd := exec.Command(argv[0], argv[1:]...)
	cmd.Dir = m.dir
	cmd.Env = m.environ()
	out, err := cmd.CombinedOutput()
	if err != nil {
		return fmt.Errorf("%s: %w\n%s", strings.Join(argv, " "), err, tail(string(out), 40))
	}
	return nil
}

func tail(s string, lines int) string {
	parts := strings.Split(strings.TrimRight(s, "\n"), "\n")
	if len(parts) > lines {
		parts = parts[len(parts)-lines:]
	}
	return strings.Join(parts, "\n")
}

// start launches the app in its own process group and returns once GET /api/text answers 200,
// with the time that took.
func start(m *Manifest, logPath string) (*Server, time.Duration, error) {
	if m.Image != "" {
		return startContainer(m, logPath)
	}
	if portOpen(m.Port) {
		return nil, 0, fmt.Errorf("port %d is already in use", m.Port)
	}
	logFile, err := os.Create(logPath)
	if err != nil {
		return nil, 0, err
	}
	cmd := exec.Command(m.Start[0], m.Start[1:]...)
	cmd.Dir = m.dir
	cmd.Env = m.environ()
	cmd.Stdout = logFile
	cmd.Stderr = logFile
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}

	began := time.Now()
	if err := cmd.Start(); err != nil {
		logFile.Close()
		return nil, 0, err
	}
	server := &Server{cmd: cmd, pgid: cmd.Process.Pid, log: logFile}
	exited := make(chan error, 1)
	go func() { exited <- cmd.Wait() }()

	client := &http.Client{Timeout: 2 * time.Second, Transport: &http.Transport{DisableKeepAlives: true}}
	url := m.baseURL() + "/api/text"
	deadline := began.Add(90 * time.Second)
	for time.Now().Before(deadline) {
		select {
		case err := <-exited:
			logFile.Close()
			return nil, 0, fmt.Errorf("server exited during start-up: %v (see %s)", err, logPath)
		default:
		}
		resp, err := client.Get(url)
		if err == nil {
			resp.Body.Close()
			if resp.StatusCode == http.StatusOK {
				return server, time.Since(began), nil
			}
		}
		time.Sleep(2 * time.Millisecond)
	}
	server.stop(m.Port)
	return nil, 0, fmt.Errorf("server did not answer within 90s (see %s)", logPath)
}

// stop sends SIGTERM to the process group, then SIGKILL if it lingers, and waits for the port.
func (s *Server) stop(port int) {
	if s.container {
		exec.Command("docker", "stop", "-t", "10", appContainer).Run()
		defer exec.Command("docker", "rm", "-f", appContainer).Run()
	}
	syscall.Kill(-s.pgid, syscall.SIGTERM)
	for i := 0; i < 100 && (groupAlive(s.pgid) || portOpen(port)); i++ {
		time.Sleep(100 * time.Millisecond)
	}
	if groupAlive(s.pgid) {
		syscall.Kill(-s.pgid, syscall.SIGKILL)
		time.Sleep(500 * time.Millisecond)
	}
	s.log.Close()
}

func groupAlive(pgid int) bool {
	return syscall.Kill(-pgid, 0) == nil
}

func portOpen(port int) bool {
	conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", port), 200*time.Millisecond)
	if err != nil {
		return false
	}
	conn.Close()
	return true
}

// ProcInfo is what the kernel counts for one process beyond what ps reports.
type ProcInfo struct {
	// FootprintBytes is the memory the process is charged for: its dirty and compressed pages,
	// but not file-backed pages the system can drop and reload. It is what Activity Monitor
	// shows, and unlike resident size it does not fall when the system compresses idle pages.
	FootprintBytes     int64
	PeakFootprintBytes int64
	ContextSwitches    int64
	Syscalls           int64
	Threads            int
}

// Usage is the memory, accumulated CPU time and kernel counters of a whole process group.
type Usage struct {
	RSSBytes           int64
	FootprintBytes     int64
	PeakFootprintBytes int64
	CPUSeconds         float64
	ContextSwitches    int64
	Syscalls           int64
	Threads            int
	Processes          int
	// DBConnections is filled only by a Sampler: the most connections seen open to the database.
	DBConnections int
}

// usage sums every process in the server's group, so worker processes count too.
func (s *Server) usage() (Usage, error) {
	if s.container {
		return containerUsage()
	}
	out, err := exec.Command("ps", "-axo", "pid=,pgid=,rss=,time=").Output()
	if err != nil {
		return Usage{}, err
	}
	var u Usage
	for _, line := range strings.Split(string(out), "\n") {
		f := strings.Fields(line)
		if len(f) != 4 {
			continue
		}
		if pgid, _ := strconv.Atoi(f[1]); pgid != s.pgid {
			continue
		}
		rssKB, _ := strconv.ParseInt(f[2], 10, 64)
		u.RSSBytes += rssKB * 1024
		u.CPUSeconds += cpuSeconds(f[3])
		u.Processes++
		pid, _ := strconv.Atoi(f[0])
		if info, ok := readProc(pid); ok {
			u.FootprintBytes += info.FootprintBytes
			u.PeakFootprintBytes += info.PeakFootprintBytes
			u.ContextSwitches += info.ContextSwitches
			u.Syscalls += info.Syscalls
			u.Threads += info.Threads
		}
	}
	if u.Processes == 0 {
		return u, fmt.Errorf("no processes left in group %d", s.pgid)
	}
	return u, nil
}

// cpuSeconds parses ps's `[[dd-]hh:]mm:ss.ss`.
func cpuSeconds(s string) float64 {
	days := 0.0
	if i := strings.IndexByte(s, '-'); i >= 0 {
		days, _ = strconv.ParseFloat(s[:i], 64)
		s = s[i+1:]
	}
	total := 0.0
	for _, part := range strings.Split(s, ":") {
		v, _ := strconv.ParseFloat(part, 64)
		total = total*60 + v
	}
	return total + days*86400
}

// Sampler tracks the peak memory and thread count of a server while a load run is in flight.
type Sampler struct {
	server *Server
	stopCh chan struct{}
	wg     sync.WaitGroup
	peak   Usage
}

func sample(server *Server, database string) *Sampler {
	s := &Sampler{server: server, stopCh: make(chan struct{})}
	s.wg.Add(1)
	go func() {
		defer s.wg.Done()
		ticker := time.NewTicker(500 * time.Millisecond)
		defer ticker.Stop()
		for tick := 0; ; tick++ {
			if tick%4 == 2 {
				s.peak.DBConnections = max(s.peak.DBConnections, dbConnections(database))
			}
			if u, err := server.usage(); err == nil {
				s.peak.RSSBytes = max(s.peak.RSSBytes, u.RSSBytes)
				s.peak.FootprintBytes = max(s.peak.FootprintBytes, u.FootprintBytes)
				s.peak.Threads = max(s.peak.Threads, u.Threads)
			}
			select {
			case <-s.stopCh:
				return
			case <-ticker.C:
			}
		}
	}()
	return s
}

// stop returns the highest resident size, footprint and thread count seen.
func (s *Sampler) stop() Usage {
	close(s.stopCh)
	s.wg.Wait()
	return s.peak
}
