//go:build darwin

package main

import (
	"syscall"
	"unsafe"
)

// The kernel's own counters for one process, read with proc_info(2): the calls that libproc's
// proc_pidinfo and proc_pid_rusage wrap. No cgo and no subprocess, so sampling costs nothing
// that would show up in the measurement.
const (
	sysProcInfo        = 336
	procInfoPidInfo    = 2
	procInfoPidRusage  = 9
	procPidTaskInfo    = 4
	rusageInfoV4       = 4
	rusageFootprint    = 72  // ri_phys_footprint
	rusagePeakFootrint = 240 // ri_lifetime_max_phys_footprint
)

// taskInfo is struct proc_taskinfo from <sys/proc_info.h>.
type taskInfo struct {
	VirtualSize, ResidentSize, TotalUser, TotalSystem, ThreadsUser, ThreadsSystem uint64
	Policy, Faults, Pageins, CowFaults, MessagesSent, MessagesReceived            int32
	SyscallsMach, SyscallsUnix, ContextSwitches, Threads, Running, Priority       int32
}

func readProc(pid int) (ProcInfo, bool) {
	var task taskInfo
	n, _, errno := syscall.Syscall6(sysProcInfo, procInfoPidInfo, uintptr(pid), procPidTaskInfo, 0,
		uintptr(unsafe.Pointer(&task)), unsafe.Sizeof(task))
	if errno != 0 || n != unsafe.Sizeof(task) {
		return ProcInfo{}, false
	}
	info := ProcInfo{
		ContextSwitches: int64(task.ContextSwitches),
		Syscalls:        int64(task.SyscallsUnix) + int64(task.SyscallsMach),
		Threads:         int(task.Threads),
	}
	// struct rusage_info_v4 is 296 bytes; the buffer leaves room for later versions.
	var usage [512]byte
	if _, _, errno := syscall.Syscall6(sysProcInfo, procInfoPidRusage, uintptr(pid), rusageInfoV4, 0,
		uintptr(unsafe.Pointer(&usage)), 0); errno == 0 {
		info.FootprintBytes = int64(*(*uint64)(unsafe.Pointer(&usage[rusageFootprint])))
		info.PeakFootprintBytes = int64(*(*uint64)(unsafe.Pointer(&usage[rusagePeakFootrint])))
	}
	return info, true
}
