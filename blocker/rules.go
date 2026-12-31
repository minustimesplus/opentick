package main

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"syscall"
)

const (
	ruleExe     = "exe"
	ruleDir     = "dir"
	ruleFlatpak = "flatpak"
)

// Programs that would take the session, or the way out of a mistake, down
// with them. Checked again on the real file whenever a rule is enforced, so a
// symlink changed later does not get around it.
var protectedNames = map[string]bool{
	"systemd": true, "init": true, "login": true, "agetty": true, "sshd": true, "sshd-session": true,
	"dbus-daemon": true, "dbus-broker": true, "dbus-broker-launch": true,
	"polkitd": true, "pkexec": true, "sudo": true, "sudo-rs": true, "su": true,
	"lightdm": true, "gdm": true, "gdm3": true, "sddm": true, "sddm-helper": true,
	"Xorg": true, "Xwayland": true, "xinit": true, "startx": true,
	"cinnamon": true, "cinnamon-session": true, "cinnamon-session-binary": true, "cinnamon-launcher": true, "muffin": true,
	"gnome-shell": true, "gnome-session": true, "gnome-session-binary": true, "mutter": true,
	"kwin_x11": true, "kwin_wayland": true, "plasmashell": true, "startplasma-wayland": true, "startplasma-x11": true, "ksmserver": true,
	"xfce4-session": true, "xfwm4": true, "mate-session": true, "marco": true, "sway": true, "Hyprland": true,
	"pipewire": true, "wireplumber": true, "pulseaudio": true, "gnome-keyring-daemon": true,
	"xdg-desktop-portal": true, "ibus-daemon": true, "fcitx5": true,
	"flatpak": true, "bwrap": true, "xdg-dbus-proxy": true, "snap": true, "snapd": true, "snap-confine": true, "snap-exec": true,
	"opentick": true, "opentick-blockerd": true,
	// The service runs these itself. Waiting for its own permission would hang it.
	"nft": true, "ss": true, "systemctl": true,
}

// Whole families of session programs, whatever the desktop calls the next one.
var protectedFamily = regexp.MustCompile(`^(systemd|dbus|polkit|lightdm|gdm|sddm|cinnamon|csd-|gnome-session|gnome-shell|gsd-|mate-session|xfce4-session|plasma|kwin|startplasma|xdg-|pam_|ssh-agent|gpg-agent|gvfs|at-spi|snap-|Xsession|Xwayland)`)

// Login scripts and session services live here, never an app someone opens.
var systemDirs = []string{"/etc", "/usr/sbin", "/usr/libexec", "/usr/lib/systemd", "/usr/lib/polkit-1", "/usr/lib/xorg", "/usr/lib/cargo", "/usr/lib/opentick-blocker", "/opt/OpenTick", "/boot", "/proc", "/sys", "/dev", "/run"}

// Interpreters run many programs: a rule has to name the script instead.
var interpreter = regexp.MustCompile(`^(sh|bash|dash|zsh|fish|ksh|busybox|coreutils|env|python[0-9.]*|perl[0-9.]*|ruby[0-9.]*|node|nodejs|deno|bun|java|php[0-9.]*|lua[0-9.]*|gjs(-console)?|cjs(-console)?|mono|dotnet|wine(64)?(-preloader)?|electron[0-9]*|ld-.*\.so.*|ld-musl-.*)$`)

// Folders shared by many programs.
var sharedDirs = []string{
	"/usr/bin", "/usr/sbin", "/usr/lib", "/usr/lib32", "/usr/lib64", "/usr/libexec", "/usr/share", "/usr/local", "/usr/games",
	"/usr/local/bin", "/usr/local/sbin", "/usr/local/lib", "/usr/local/share", "/usr/local/games",
	"/usr/lib/dbus-1.0", "/usr/lib/x86_64-linux-gnu", "/usr/lib/aarch64-linux-gnu",
	"/var/lib", "/var/lib/flatpak", "/var/lib/snapd", "/snap/bin",
}

var flatpakID = regexp.MustCompile(`^[A-Za-z_][A-Za-z0-9_-]*(\.[A-Za-z0-9_-]+){2,}$`)

func protectedExe(path string) bool {
	return interpreter.MatchString(filepath.Base(path)) || sessionProgram(path)
}

func sessionProgram(path string) bool {
	name := filepath.Base(path)
	return protectedNames[name] ||
		protectedFamily.MatchString(name) ||
		slices.ContainsFunc(systemDirs, func(dir string) bool { return under(path, dir) })
}

func under(path, dir string) bool {
	return strings.HasPrefix(path, strings.TrimSuffix(dir, "/")+"/")
}

func protectedDir(path string) bool {
	depth := strings.Count(path, "/")
	if name := filepath.Base(path); protectedFamily.MatchString(name) || interpreter.MatchString(name) {
		return true
	}
	// "/", "/opt" and "/home/someone" hold far more than one app.
	if depth < 2 || (depth == 2 && under(path, "/home")) {
		return true
	}
	if slices.ContainsFunc(systemDirs, func(dir string) bool { return path == dir || under(path, dir) }) {
		return true
	}
	return slices.ContainsFunc(sharedDirs, func(shared string) bool { return path == shared || under(shared, path) })
}

func (r rule) validate() error {
	if r.Kind == ruleFlatpak {
		if len(r.Value) > 255 || !flatpakID.MatchString(r.Value) {
			return errors.New("invalid Flatpak app")
		}
		return nil
	}
	if r.Kind != ruleExe && r.Kind != ruleDir {
		return errors.New("invalid rule")
	}
	if len(r.Value) > 1024 || !printable(r.Value) || !filepath.IsAbs(r.Value) || filepath.Clean(r.Value) != r.Value {
		return errors.New("invalid path")
	}
	if r.Kind == ruleDir && protectedDir(r.Value) || r.Kind == ruleExe && protectedExe(r.Value) {
		return codeError("protected")
	}
	return nil
}

// checkTarget refuses a rule early if its file exists and may not be blocked.
func (r rule) checkTarget() error {
	if r.Kind == ruleFlatpak {
		return nil
	}
	f, _, _, err := openTarget(r.Value, r.Kind == ruleDir)
	if err == nil {
		f.Close()
	}
	if errors.Is(err, codeError("protected")) {
		return err
	}
	return nil
}

type fileID struct {
	dev uint64
	ino uint64
}

// openTarget opens the file or folder behind a rule without reading it, and
// checks what it really is. The caller closes the file.
func openTarget(path string, wantDir bool) (f *os.File, real string, id fileID, err error) {
	const oPath = 0x200000
	fd, err := syscall.Open(path, oPath|syscall.O_CLOEXEC, 0)
	if err != nil {
		return nil, "", id, err
	}
	f = os.NewFile(uintptr(fd), path)
	defer func() {
		if err != nil {
			f.Close()
		}
	}()
	var st syscall.Stat_t
	if err = syscall.Fstat(fd, &st); err != nil {
		return nil, "", id, err
	}
	if real, err = os.Readlink(fmt.Sprintf("/proc/self/fd/%d", fd)); err != nil {
		return nil, "", id, err
	}
	id = fileID{uint64(st.Dev), st.Ino}
	kind := st.Mode & syscall.S_IFMT
	switch {
	case wantDir && (kind != syscall.S_IFDIR || protectedDir(real)):
		err = codeError("protected")
	case !wantDir && (kind != syscall.S_IFREG || protectedExe(real) || st.Mode&(syscall.S_ISUID|syscall.S_ISGID) != 0):
		err = codeError("protected")
	// One file under several system names, like a multi-call binary.
	case !wantDir && st.Nlink > 1 && under(real, "/usr"):
		err = codeError("protected")
	case !blockableSystemPath(real, wantDir):
		err = codeError("protected")
	default:
		// The path must lead to this very file for us too: in somebody's own
		// mount namespace it can be anything.
		var again syscall.Stat_t
		if err = syscall.Lstat(real, &again); err == nil && (fileID{uint64(again.Dev), again.Ino}) != id {
			err = codeError("protected")
		}
	}
	return f, real, id, err
}

// matcher is one app's rules resolved against the file system.
type matcher struct {
	target
	files    map[fileID]bool
	paths    map[string]bool
	dirs     []string
	flatpaks map[string]bool
}

func newMatcher(t target) *matcher {
	m := &matcher{
		target:   t,
		files:    map[fileID]bool{},
		paths:    map[string]bool{},
		flatpaks: map[string]bool{},
	}
	for _, r := range t.Rules {
		switch r.Kind {
		case ruleFlatpak:
			m.flatpaks[r.Value] = true
		case ruleExe, ruleDir:
			f, real, id, err := openTarget(r.Value, r.Kind == ruleDir)
			if err != nil {
				continue
			}
			f.Close()
			if r.Kind == ruleDir {
				m.dirs = append(m.dirs, real)
				continue
			}
			m.files[id] = true
			m.paths[real] = true
			m.paths[r.Value] = true
		}
	}
	return m
}

func (m *matcher) matchesPath(path string) bool {
	return m.paths[path] || m.inDirs(path)
}

func (m *matcher) inDirs(path string) bool {
	return slices.ContainsFunc(m.dirs, func(dir string) bool { return under(path, dir) })
}

func (m *matcher) matches(p *process) bool {
	if p.flatpak != "" {
		return m.flatpaks[p.flatpak]
	}
	if sessionProgram(p.exe) {
		return false
	}
	if interpreter.MatchString(filepath.Base(p.exe)) {
		// Either the app brings its own interpreter, or the script counts.
		return m.inDirs(p.exe) || p.script != "" && m.matchesPath(p.script)
	}
	return m.files[p.id] ||
		m.matchesPath(p.exe) ||
		p.appImage != "" && m.matchesPath(p.appImage)
}
