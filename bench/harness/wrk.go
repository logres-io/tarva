package main

import (
	"fmt"
	"os/exec"
	"regexp"
	"strconv"
	"strings"
	"time"
)

// Endpoint is one benchmarked route: a fixed path, or a wrk Lua script that varies the request.
type Endpoint struct {
	Key    string `json:"key"`
	Title  string `json:"title"`
	Path   string `json:"-"`
	Script string `json:"-"`
}

var endpoints = []Endpoint{
	{Key: "text", Title: "GET /api/text", Path: "/api/text"},
	{Key: "json", Title: "GET /api/json", Path: "/api/json"},
	{Key: "echo", Title: "GET /api/echo/{name}/{number}", Path: "/api/echo/ada/42"},
	{Key: "post", Title: "GET /api/posts/{post}", Path: "/api/posts/1", Script: "posts_show.lua"},
	{Key: "posts", Title: "GET /api/posts?page=N", Path: "/api/posts", Script: "posts_index.lua"},
	{Key: "comment", Title: "POST /api/posts/{post}/comments", Path: "/api/posts/1/comments", Script: "comments_store.lua"},
}

// Load is what one wrk run reported.
type Load struct {
	RequestsPerSec float64 `json:"requests_per_sec"`
	Requests       int64   `json:"requests"`
	P50Micros      float64 `json:"p50_us"`
	P90Micros      float64 `json:"p90_us"`
	P99Micros      float64 `json:"p99_us"`
	Non2xx         int64   `json:"non_2xx"`
	SocketErrors   int64   `json:"socket_errors"`
}

type wrkOptions struct {
	threads     int
	connections int
	scriptDir   string
	// inContainer runs wrk in the load container, against an app that is in one too.
	inContainer bool
}

func runWrk(base string, e Endpoint, d time.Duration, o wrkOptions) (Load, error) {
	args := []string{
		"-t", strconv.Itoa(o.threads),
		"-c", strconv.Itoa(o.connections),
		"-d", fmt.Sprintf("%ds", int(d.Seconds())),
		"--latency",
	}
	scriptDir, command := o.scriptDir, "wrk"
	if o.inContainer {
		scriptDir, command = "/scripts", "docker"
		args = append([]string{"exec", loadContainer, "wrk"}, args...)
	}
	if e.Script != "" {
		args = append(args, "-s", scriptDir+"/"+e.Script)
	}
	args = append(args, base+e.Path)
	out, err := exec.Command(command, args...).CombinedOutput()
	if err != nil {
		return Load{}, fmt.Errorf("wrk %s: %w\n%s", e.Key, err, tail(string(out), 20))
	}
	return parseWrk(string(out))
}

var (
	reRate     = regexp.MustCompile(`Requests/sec:\s+([\d.]+)`)
	reRequests = regexp.MustCompile(`(\d+) requests in`)
	rePct      = regexp.MustCompile(`(?m)^\s+(50|90|99)%\s+([\d.]+)(us|ms|s|m)\s*$`)
	reNon2xx   = regexp.MustCompile(`Non-2xx or 3xx responses:\s+(\d+)`)
	reSocket   = regexp.MustCompile(`Socket errors: connect (\d+), read (\d+), write (\d+), timeout (\d+)`)
)

func parseWrk(out string) (Load, error) {
	var l Load
	m := reRate.FindStringSubmatch(out)
	if m == nil {
		return l, fmt.Errorf("no Requests/sec in wrk output:\n%s", tail(out, 20))
	}
	l.RequestsPerSec, _ = strconv.ParseFloat(m[1], 64)
	if m := reRequests.FindStringSubmatch(out); m != nil {
		l.Requests, _ = strconv.ParseInt(m[1], 10, 64)
	}
	for _, p := range rePct.FindAllStringSubmatch(out, -1) {
		v, _ := strconv.ParseFloat(p[2], 64)
		switch p[3] {
		case "ms":
			v *= 1e3
		case "s":
			v *= 1e6
		case "m":
			v *= 60e6
		}
		switch p[1] {
		case "50":
			l.P50Micros = v
		case "90":
			l.P90Micros = v
		case "99":
			l.P99Micros = v
		}
	}
	if m := reNon2xx.FindStringSubmatch(out); m != nil {
		l.Non2xx, _ = strconv.ParseInt(m[1], 10, 64)
	}
	if m := reSocket.FindStringSubmatch(out); m != nil {
		for _, s := range m[1:] {
			n, _ := strconv.ParseInt(s, 10, 64)
			l.SocketErrors += n
		}
	}
	if strings.Contains(out, "unable to connect") {
		return l, fmt.Errorf("wrk could not connect:\n%s", tail(out, 20))
	}
	return l, nil
}
