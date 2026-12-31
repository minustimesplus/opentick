package main

import (
	"syscall"
	"time"
	"unsafe"
)

func clockGettime(id int, ts *syscall.Timespec) error {
	_, _, errno := syscall.Syscall(syscall.SYS_CLOCK_GETTIME, uintptr(id), uintptr(unsafe.Pointer(ts)), 0)
	if errno != 0 {
		return errno
	}
	return nil
}

// waitReadable returns when fd has something to read, or after the timeout.
func waitReadable(fd int, timeout time.Duration) {
	p := struct {
		fd      int32
		events  int16
		revents int16
	}{int32(fd), 1, 0}
	ts := syscall.NsecToTimespec(int64(timeout))
	_, _, _ = syscall.Syscall6(syscall.SYS_PPOLL, uintptr(unsafe.Pointer(&p)), 1, uintptr(unsafe.Pointer(&ts)), 0, 0, 0)
}
