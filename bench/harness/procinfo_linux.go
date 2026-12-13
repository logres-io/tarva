//go:build linux

package main

import (
	"fmt"
	"os"
	"path/filepath"
)

// readProc reads the same counters from /proc. The footprint is anonymous resident memory plus
// what has been swapped out, the nearest thing Linux has to macOS's physical footprint; the
// kernel does not count system calls per process, so that stays zero.
//
// Used when the harness itself runs on Linux; it compiles but has not been run there. Apps in
// containers are read through the probe container instead (docker.go).
func readProc(pid int) (ProcInfo, bool) {
	status, err := os.ReadFile(fmt.Sprintf("/proc/%d/status", pid))
	if err != nil {
		return ProcInfo{}, false
	}
	var info ProcInfo
	fields := statusFields(string(status))
	info.Threads = int(fields["Threads"])
	info.FootprintBytes = (fields["RssAnon"] + fields["RssShmem"] + fields["VmSwap"]) * 1024
	info.PeakFootprintBytes = fields["VmHWM"] * 1024

	// /proc/<pid>/status counts the main thread only; the process's total is the sum over tasks.
	tasks, _ := filepath.Glob(fmt.Sprintf("/proc/%d/task/*/status", pid))
	for _, task := range tasks {
		raw, err := os.ReadFile(task)
		if err != nil {
			continue
		}
		f := statusFields(string(raw))
		info.ContextSwitches += f["voluntary_ctxt_switches"] + f["nonvoluntary_ctxt_switches"]
	}
	return info, true
}
