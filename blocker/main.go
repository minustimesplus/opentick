// Command opentick-blockerd is OpenTick's app and website blocker for Linux.
//
// It runs as root because blocking has to survive the person it is blocking:
// it edits /etc/hosts, refuses to launch blocked programs and closes running
// ones. Everything a lock promises is decided here, never in the app that
// talks to it. README.md describes the threat model.
package main

import (
	"fmt"
	"os"
	"strconv"
)

// Version is compared by the desktop app to offer an update. Bump it with
// every change to this module: releases rebuild the binary each time, and
// each update costs the user a password prompt.
const Version = 1

func main() {
	if err := run(os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, "opentick-blockerd:", err)
		os.Exit(1)
	}
}

func run(args []string) error {
	if len(args) == 0 {
		return usage()
	}
	switch args[0] {
	case "version":
		fmt.Println(Version)
		return nil
	case "install":
		return install()
	case "uninstall":
		return uninstall()
	case "daemon":
		if len(args) != 3 || args[1] != "--owner" {
			return usage()
		}
		uid, err := strconv.ParseUint(args[2], 10, 32)
		if err != nil || uid < minOwnerUID {
			return fmt.Errorf("invalid owner %q", args[2])
		}
		return runDaemon(uint32(uid))
	}
	return usage()
}

func usage() error {
	return fmt.Errorf("usage: opentick-blockerd install | uninstall | version | daemon --owner UID")
}
