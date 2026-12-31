package main

import (
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"
)

// Below /usr, only programs from the applications menu can be blocked. A list
// of what the system needs would always miss something; what it offers to
// people is known. Only folders that root controls are read, or anyone could
// add an entry.
var menuDirs = []string{"/usr/share/applications", "/usr/local/share/applications"}

var (
	programDirs   = []string{"/usr/local/bin", "/usr/bin", "/usr/games"}
	appFolder     = regexp.MustCompile(`^/usr/(?:lib|lib64|share)/[^/]+`)
	mentionedPath = regexp.MustCompile(`/usr/(?:lib|lib64|share)/[A-Za-z0-9_.+@/-]+`)
)

type menu struct {
	files map[string]bool
	dirs  map[string]bool
}

var menuCache struct {
	sync.Mutex
	menu
	read time.Time
}

func blockableSystemPath(real string, dir bool) bool {
	if !under(real, "/usr") || under(real, "/usr/local") || under(real, "/usr/games") {
		return true
	}
	menuCache.Lock()
	defer menuCache.Unlock()
	if menuCache.read.IsZero() || time.Since(menuCache.read) > time.Minute {
		menuCache.menu = readMenu(menuDirs)
		menuCache.read = time.Now()
	}
	if dir {
		return menuCache.dirs[real]
	}
	return menuCache.files[real] || menuCache.dirs[appFolder.FindString(real)]
}

func readMenu(dirs []string) menu {
	m := menu{
		files: map[string]bool{},
		dirs:  map[string]bool{},
	}
	for _, dir := range dirs {
		entries, _ := filepath.Glob(filepath.Join(dir, "*.desktop"))
		for _, entry := range entries {
			m.add(string(readSome(entry, 64<<10)))
		}
	}
	return m
}

func (m menu) add(entry string) {
	var command string
	inside := false
	for line := range strings.Lines(entry) {
		line = strings.TrimSpace(line)
		switch {
		case strings.HasPrefix(line, "["):
			inside = line == "[Desktop Entry]"
		case !inside:
		case line == "NoDisplay=true" || line == "Hidden=true":
			return
		case strings.HasPrefix(line, "Exec="):
			command = strings.TrimPrefix(line, "Exec=")
		}
	}
	for _, word := range strings.Fields(command) {
		word = strings.Trim(word, `"'`)
		if word == "" || strings.ContainsAny(word, "%=") || strings.HasPrefix(word, "-") {
			continue
		}
		candidates := []string{word}
		if !filepath.IsAbs(word) {
			if strings.Contains(word, "/") {
				continue
			}
			candidates = nil
			for _, dir := range programDirs {
				candidates = append(candidates, filepath.Join(dir, word))
			}
		}
		for _, path := range candidates {
			real, err := filepath.EvalSymlinks(path)
			if err != nil {
				continue
			}
			if info, err := os.Stat(real); err != nil || !info.Mode().IsRegular() || protectedExe(real) {
				continue
			}
			m.files[real] = true
			m.addFolder(real)
			// Launch scripts name the folder of the real program.
			if head := readSome(real, 64<<10); strings.HasPrefix(string(head), "#!") {
				for _, path := range mentionedPath.FindAllString(string(head), 50) {
					if target, err := filepath.EvalSymlinks(path); err == nil {
						m.addFolder(target)
					}
				}
			}
			break
		}
	}
}

func (m menu) addFolder(path string) {
	if dir := appFolder.FindString(path); dir != "" && dir != path && !protectedDir(dir) {
		m.dirs[dir] = true
	}
}
