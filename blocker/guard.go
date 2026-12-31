package main

import (
	"encoding/binary"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
	"unsafe"
)

// Constants from linux/fanotify.h.
const (
	fanCloexec      = 0x1
	fanNonblock     = 0x2
	fanClassContent = 0x4
	fanMarkAdd      = 0x1
	fanMarkRemove   = 0x2
	fanOpenExecPerm = 0x40000
	fanAllow        = 0x1
	fanDeny         = 0x2
	fanMetadataVers = 3
	fanMetadataSize = 24
	atFdcwd         = -100
	maxGuardedFiles = 4000
	maxGuardedDepth = 4
	// Shared fairly by all folders, so a huge one cannot crowd out the others.
	maxVisited = 40000
)

// guard refuses to launch blocked programs through fanotify permission
// events. Only the blocked files themselves are marked, so nothing else on
// the system ever waits for this process, and if it dies the kernel allows
// everything again.
type guard struct {
	fd     int
	owner  uint32
	report func(kind, app string)

	mu    sync.Mutex
	files map[fileID]guardedFile
	// alive is when serve last came around, for the systemd watchdog.
	alive atomic.Int64
}

type guardedFile struct {
	app  string
	path string
}

func newGuard(owner uint32, report func(kind, app string)) (*guard, error) {
	fd, _, errno := syscall.Syscall(
		syscall.SYS_FANOTIFY_INIT,
		fanCloexec|fanNonblock|fanClassContent,
		// Without O_NONBLOCK, a lease on a blocked file would hold up every other launch.
		syscall.O_RDONLY|syscall.O_CLOEXEC|syscall.O_LARGEFILE|syscall.O_NONBLOCK,
		0,
	)
	if errno != 0 {
		return nil, fmt.Errorf("fanotify_init: %w", errno)
	}
	g := &guard{
		fd:     int(fd),
		owner:  owner,
		report: report,
		files:  map[fileID]guardedFile{},
	}
	// Find out now whether this kernel supports permission events at all.
	if err := g.mark("/proc/self/exe"); err != nil {
		syscall.Close(g.fd)
		return nil, err
	}
	g.unmark("/proc/self/exe")
	g.alive.Store(time.Now().Unix())
	go g.serve()
	return g, nil
}

func (g *guard) call(flags, mask uintptr, path string) error {
	p, err := syscall.BytePtrFromString(path)
	if err != nil {
		return err
	}
	cwd := atFdcwd
	_, _, errno := syscall.Syscall6(
		syscall.SYS_FANOTIFY_MARK,
		uintptr(g.fd),
		flags,
		mask,
		uintptr(cwd),
		uintptr(unsafe.Pointer(p)),
		0,
	)
	if errno != 0 {
		return fmt.Errorf("fanotify_mark: %w", errno)
	}
	return nil
}

func (g *guard) mark(path string) error { return g.call(fanMarkAdd, fanOpenExecPerm, path) }

func (g *guard) unmark(path string) { _ = g.call(fanMarkRemove, fanOpenExecPerm, path) }

// update guards the files of these apps and no others.
func (g *guard) update(matchers []*matcher) {
	files := map[fileID]guardedFile{}
	add := func(path, app string) {
		if len(files) >= maxGuardedFiles {
			return
		}
		f, real, id, err := openTarget(path, false)
		if err != nil {
			return
		}
		defer f.Close()
		if _, ok := files[id]; ok {
			return
		}
		files[id] = guardedFile{app, real}
		g.mu.Lock()
		g.files[id] = files[id]
		g.mu.Unlock()
		// Through the descriptor, so it is the very file that was checked.
		_ = g.mark(fmt.Sprintf("/proc/self/fd/%d", f.Fd()))
	}
	// Named programs first: looking through folders can take a while.
	dirs := map[string]string{}
	for _, m := range matchers {
		for path := range m.paths {
			add(path, m.Name)
		}
		for _, dir := range append(flatpakDirs(m.flatpaks, g.owner), m.dirs...) {
			dirs[dir] = m.Name
		}
	}
	for dir, app := range dirs {
		left := max(20, maxGuardedFiles/len(dirs))
		executables(dir, maxVisited/len(dirs), func(path string) {
			if left--; left >= 0 {
				add(path, app)
			}
		})
	}

	g.mu.Lock()
	old := g.files
	g.files = files
	g.mu.Unlock()
	for id, file := range old {
		if _, ok := files[id]; ok {
			continue
		}
		// A mark on a file that is gone or replaced does no harm: serve allows what it does not know.
		if f, _, now, err := openTarget(file.path, false); err == nil {
			if now == id {
				g.unmark(fmt.Sprintf("/proc/self/fd/%d", f.Fd()))
			}
			f.Close()
		}
	}
}

func executables(root string, budget int, visit func(path string)) {
	visited := 0
	_ = filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
		visited++
		if visited > budget {
			return filepath.SkipAll
		}
		if err != nil {
			return nil
		}
		if d.IsDir() {
			if strings.Count(strings.TrimPrefix(path, root), "/") > maxGuardedDepth {
				return filepath.SkipDir
			}
			return nil
		}
		if d.Type().IsRegular() {
			if info, err := d.Info(); err == nil && info.Mode()&0o111 != 0 {
				visit(path)
			}
		}
		return nil
	})
}

// flatpakDirs finds the installed files of Flatpak apps, system-wide and the owner's own.
func flatpakDirs(ids map[string]bool, owner uint32) []string {
	var out []string
	bases := []string{"/var/lib/flatpak"}
	if home := homeOf(owner); home != "" {
		bases = append(bases, filepath.Join(home, ".local/share/flatpak"))
	}
	for id := range ids {
		for _, base := range bases {
			// current/active are links into the installed version.
			base, err := filepath.EvalSymlinks(base)
			if err != nil {
				continue
			}
			real, err := filepath.EvalSymlinks(filepath.Join(base, "app", id, "current/active/files"))
			if err == nil && under(real, base) {
				out = append(out, real)
			}
		}
	}
	return out
}

func (g *guard) serve() {
	buf := make([]byte, 4096)
	for {
		g.alive.Store(time.Now().Unix())
		waitReadable(g.fd, time.Second)
		n, err := syscall.Read(g.fd, buf)
		if errors.Is(err, syscall.EINTR) || errors.Is(err, syscall.EAGAIN) {
			continue
		}
		if err != nil {
			// Closing the descriptor allows whatever is waiting; systemd restarts us with a new one.
			logf("launch guard stopped: %v", err)
			syscall.Close(g.fd)
			os.Exit(1)
		}
		for rest := buf[:n]; len(rest) >= fanMetadataSize; {
			size := int(binary.NativeEndian.Uint32(rest))
			if size < fanMetadataSize || size > len(rest) || rest[4] != fanMetadataVers {
				break
			}
			mask := binary.NativeEndian.Uint64(rest[8:])
			fd := int32(binary.NativeEndian.Uint32(rest[16:]))
			pid := int32(binary.NativeEndian.Uint32(rest[20:]))
			rest = rest[size:]
			if fd < 0 {
				continue
			}
			if mask&fanOpenExecPerm != 0 {
				g.answer(int(fd), int(pid))
			}
			syscall.Close(int(fd))
		}
	}
}

func (g *guard) answer(fd, pid int) {
	response := uint32(fanAllow)
	var st syscall.Stat_t
	app := ""
	if syscall.Fstat(fd, &st) == nil {
		g.mu.Lock()
		app = g.files[fileID{uint64(st.Dev), st.Ino}].app
		g.mu.Unlock()
	}
	// Root keeps working, so package updates can run the programs they install.
	if uid, err := processOwner(pid); app != "" && err == nil && uid == g.owner {
		response = fanDeny
	}
	var out [8]byte
	binary.NativeEndian.PutUint32(out[:], uint32(int32(fd)))
	binary.NativeEndian.PutUint32(out[4:], response)
	_, _ = syscall.Write(g.fd, out[:])
	if response == fanDeny {
		go g.report("denied", app)
	}
}
