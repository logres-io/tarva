//go:build windows

package dev

import (
	"os/exec"
	"strconv"
)

// ownProcessGroup does nothing on Windows: taskkill finds the child processes by parent.
func ownProcessGroup(cmd *exec.Cmd) {}

// terminateTree stops cmd and everything it started. Windows has no signal to ask a console
// process tree to stop, so this ends it.
func terminateTree(cmd *exec.Cmd) error {
	return killTree(cmd)
}

// killTree stops cmd and everything it started.
func killTree(cmd *exec.Cmd) error {
	if cmd.Process == nil {
		return nil
	}
	return exec.Command("taskkill", "/T", "/F", "/PID", strconv.Itoa(cmd.Process.Pid)).Run()
}
