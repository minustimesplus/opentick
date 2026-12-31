package main

import (
	_ "embed"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

const (
	installDir  = "/usr/lib/opentick-blocker"
	installPath = installDir + "/opentick-blockerd"
	unitName    = "opentick-blocker.service"
	unitPath    = "/etc/systemd/system/" + unitName
	systemctl   = "/usr/bin/systemctl"
)

//go:embed opentick-blocker.service
var unitTemplate string

// ownerFromEnv is the user who typed their password into pkexec or sudo.
func ownerFromEnv() (uint32, error) {
	for _, name := range []string{"PKEXEC_UID", "SUDO_UID"} {
		if v := os.Getenv(name); v != "" {
			uid, err := strconv.ParseUint(v, 10, 32)
			if err != nil || uid < minOwnerUID || homeOf(uint32(uid)) == "" {
				return 0, fmt.Errorf("invalid %s", name)
			}
			return uint32(uid), nil
		}
	}
	return 0, errors.New("run this with pkexec or sudo, as the user to block things for")
}

// lockedList returns the name of a running block whose locks would be undone.
func lockedList() (string, error) {
	st, err := loadState(statePath)
	if err != nil {
		return "", err
	}
	for _, l := range st.Lists {
		if l.Active != nil && l.Locks.any() && (l.Active.Until == nil || time.Now().Before(*l.Active.Until)) {
			return l.Name, nil
		}
	}
	return "", nil
}

func requireRoot() error {
	if os.Geteuid() != 0 {
		return errors.New("must run as root")
	}
	return nil
}

func install() error {
	if err := requireRoot(); err != nil {
		return err
	}
	owner, err := ownerFromEnv()
	if err != nil {
		return err
	}
	unit := strings.ReplaceAll(unitTemplate, "@OWNER@", strconv.FormatUint(uint64(owner), 10))
	if old, err := os.ReadFile(unitPath); err == nil && !strings.Contains(string(old), fmt.Sprintf("--owner %d\n", owner)) {
		return errors.New("the blocker is already installed for another user")
	}

	// The running program itself, not whatever is at its path by now.
	src, err := os.Open("/proc/self/exe")
	if err != nil {
		return err
	}
	defer src.Close()
	binary, err := io.ReadAll(src)
	if err != nil {
		return err
	}
	if err := os.MkdirAll(installDir, 0o755); err != nil {
		return err
	}
	if err := writeFile(installPath, binary, 0o755); err != nil {
		return err
	}
	if err := writeFile(unitPath, []byte(unit), 0o644); err != nil {
		return err
	}
	return errors.Join(
		command("", systemctl, "daemon-reload"),
		command("", systemctl, "enable", unitName),
		command("", systemctl, "restart", unitName),
	)
}

func uninstall() error {
	if err := requireRoot(); err != nil {
		return err
	}
	name, err := lockedList()
	if err != nil {
		return err
	}
	if name != "" {
		return fmt.Errorf("the block list %q is on and locked; turn it off first", name)
	}
	stopErr := command("", systemctl, "disable", "--now", unitName)
	return errors.Join(
		stopErr,
		removeSiteBlocks(hostsPath),
		os.RemoveAll(stateDir),
		removeIfThere(unitPath),
		removeIfThere(installPath),
		removeIfThere(filepath.Dir(installPath)),
		command("", systemctl, "daemon-reload"),
	)
}

func removeIfThere(path string) error {
	if err := os.Remove(path); err != nil && !errors.Is(err, os.ErrNotExist) {
		return err
	}
	return nil
}
