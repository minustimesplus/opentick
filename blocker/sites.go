package main

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
)

const (
	hostsBegin = "# BEGIN OpenTick blocker (managed, do not edit)"
	hostsEnd   = "# END OpenTick blocker"
	nftTable   = "opentick_blocker"
)

var hostname = regexp.MustCompile(`^([a-z0-9_]([a-z0-9_-]{0,61}[a-z0-9_])?\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]$`)

// The hosts file knows no wildcards, so the usual subdomains are spelled out.
var subdomains = []string{"www", "m", "mobile", "web", "app", "api", "old", "new", "i"}

// Names that belong to a site but are not below it, or not guessable.
var relatedHosts = map[string][]string{
	"youtube.com":   {"youtu.be", "music.youtube.com", "studio.youtube.com", "tv.youtube.com", "kids.youtube.com", "gaming.youtube.com", "youtube-nocookie.com", "www.youtube-nocookie.com", "youtubei.googleapis.com", "youtube.googleapis.com"},
	"reddit.com":    {"redd.it", "www.redd.it", "v.redd.it", "i.redd.it", "preview.redd.it", "np.reddit.com", "sh.reddit.com", "gateway.reddit.com", "oauth.reddit.com", "gql.reddit.com", "gql-fed.reddit.com"},
	"twitter.com":   {"x.com", "www.x.com", "mobile.x.com", "api.x.com", "t.co", "pro.x.com", "tweetdeck.twitter.com"},
	"x.com":         {"twitter.com", "www.twitter.com", "mobile.twitter.com", "api.twitter.com", "t.co", "pro.x.com", "tweetdeck.twitter.com"},
	"facebook.com":  {"fb.com", "www.fb.com", "fb.watch", "touch.facebook.com", "mbasic.facebook.com", "graph.facebook.com", "web.facebook.com"},
	"instagram.com": {"instagr.am", "graph.instagram.com", "help.instagram.com"},
	"tiktok.com":    {"vm.tiktok.com", "vt.tiktok.com", "webcast.tiktok.com"},
	"twitch.tv":     {"gql.twitch.tv", "clips.twitch.tv", "player.twitch.tv", "passport.twitch.tv", "usher.ttvnw.net"},
	"discord.com":   {"discord.gg", "discordapp.com", "www.discordapp.com", "gateway.discord.gg", "ptb.discord.com", "canary.discord.com"},
	"netflix.com":   {"api-global.netflix.com"},
	"linkedin.com":  {"lnkd.in", "de.linkedin.com", "uk.linkedin.com", "fr.linkedin.com"},
	"wikipedia.org": {"en.wikipedia.org", "de.wikipedia.org", "fr.wikipedia.org", "es.wikipedia.org", "en.m.wikipedia.org", "de.m.wikipedia.org"},
}

func normalizeSite(raw string) (string, error) {
	site := strings.TrimSuffix(strings.ToLower(strings.TrimSpace(raw)), ".")
	site = strings.TrimPrefix(site, "www.")
	if len(site) > 240 || !hostname.MatchString(site) {
		return "", fmt.Errorf("invalid website %q", raw)
	}
	for _, local := range []string{"localhost", "localdomain", "local", "internal", "arpa"} {
		if strings.HasSuffix(site, "."+local) {
			return "", codeError("protected")
		}
	}
	return site, nil
}

func expandSites(sites []string) []string {
	var out []string
	for _, site := range sites {
		out = append(out, site)
		for _, sub := range subdomains {
			out = append(out, sub+"."+site)
		}
		out = append(out, relatedHosts[site]...)
	}
	slices.Sort(out)
	return slices.Compact(out)
}

// renderHosts replaces our section of a hosts file and leaves the rest alone.
func renderHosts(current []byte, hosts []string) []byte {
	var out bytes.Buffer
	skipping := false
	for line := range bytes.Lines(current) {
		switch trimmed := string(bytes.TrimSpace(line)); {
		case trimmed == hostsBegin:
			skipping = true
		case trimmed == hostsEnd:
			skipping = false
		case !skipping:
			out.Write(line)
		}
	}
	// An end marker someone deleted must not swallow the lines after it.
	if skipping {
		out.Reset()
		for line := range bytes.Lines(current) {
			trimmed := string(bytes.TrimSpace(line))
			if trimmed != hostsBegin && !strings.HasSuffix(trimmed, "# opentick") {
				out.Write(line)
			}
		}
	}
	if len(hosts) == 0 {
		return out.Bytes()
	}
	if b := out.Bytes(); len(b) > 0 && b[len(b)-1] != '\n' {
		out.WriteByte('\n')
	}
	out.WriteString(hostsBegin + "\n")
	for _, h := range hosts {
		fmt.Fprintf(&out, "0.0.0.0 %s # opentick\n:: %s # opentick\n", h, h)
	}
	out.WriteString(hostsEnd + "\n")
	return out.Bytes()
}

func updateHosts(path string, hosts []string) error {
	info, err := os.Lstat(path)
	if err != nil {
		return err
	}
	if !info.Mode().IsRegular() {
		return errors.New(path + " is not a regular file")
	}
	current, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	next := renderHosts(current, hosts)
	if bytes.Equal(current, next) {
		return nil
	}
	return writeFile(path, next, info.Mode().Perm())
}

// writeFile replaces a file in one step, so a crash never leaves half of it.
func writeFile(path string, data []byte, perm os.FileMode) error {
	f, err := os.CreateTemp(filepath.Dir(path), ".opentick-*")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	_, err = f.Write(data)
	err = errors.Join(err, f.Chmod(perm), f.Sync(), f.Close())
	if err != nil {
		return err
	}
	if err := os.Rename(f.Name(), path); err != nil {
		// Without the random name, so that a repeated error reads the same.
		return fmt.Errorf("replacing %s: %w", path, errors.Unwrap(err))
	}
	return nil
}

// Browsers with secure DNS never look at the hosts file. While websites are
// blocked, the owner cannot reach the well-known secure DNS servers, and
// browsers fall back to the system's name lookup.
var (
	secureDNS4 = []string{
		"1.1.1.1", "1.0.0.1", "1.1.1.2", "1.0.0.2", "1.1.1.3", "1.0.0.3", "162.159.36.1", "162.159.46.1", "162.159.61.4", "172.64.41.4", "162.159.61.3", "172.64.41.3",
		"8.8.8.8", "8.8.4.4", "9.9.9.9", "9.9.9.10", "9.9.9.11", "149.112.112.112", "149.112.112.10", "149.112.112.11",
		"208.67.222.222", "208.67.220.220", "146.112.41.2", "146.112.41.3", "94.140.14.0/24", "94.140.15.0/24",
		"45.90.28.0/24", "45.90.30.0/24", "194.242.2.0/24", "185.228.168.0/24", "185.228.169.0/24", "76.76.2.0/24", "76.76.10.0/24",
		"193.110.81.0/24", "185.253.5.0/24",
	}
	secureDNS6 = []string{
		"2606:4700:4700::/48", "2803:f800:53::4", "2a06:98c1:52::4", "2001:4860:4860::/48", "2620:fe::/48", "2620:119:35::/48", "2620:119:53::/48", "2620:119:fc::/48",
		"2a10:50c0::/32", "2a07:a8c0::/32", "2a07:a8c1::/32", "2a07:e340::/32", "2606:1a40::/32",
	}
	secureDNSHosts = []string{
		"cloudflare-dns.com", "mozilla.cloudflare-dns.com", "chrome.cloudflare-dns.com", "security.cloudflare-dns.com", "family.cloudflare-dns.com", "one.one.one.one",
		"dns.google", "dns.google.com", "dns.quad9.net", "dns9.quad9.net", "dns10.quad9.net", "dns11.quad9.net", "doh.opendns.com", "doh.familyshield.opendns.com",
		"dns.nextdns.io", "chromium.dns.nextdns.io", "firefox.dns.nextdns.io", "dns.adguard-dns.com", "dns.adguard.com", "unfiltered.adguard-dns.com",
		"dns.mullvad.net", "adblock.dns.mullvad.net", "base.dns.mullvad.net", "doh.cleanbrowsing.org", "freedns.controld.com", "dns.controld.com", "zero.dns0.eu", "dns0.eu",
		"doh.dns.sb", "doh.libredns.gr", "dns.njal.la", "doh.applied-privacy.net", "private.canadianshield.cira.ca",
	}
)

func nftRules(owner uint32) string {
	return fmt.Sprintf(`table inet %[1]s {}
delete table inet %[1]s
table inet %[1]s {
	set dns4 { type ipv4_addr; flags interval; elements = { %[3]s } }
	set dns6 { type ipv6_addr; flags interval; elements = { %[4]s } }
	chain output {
		type filter hook output priority 0; policy accept;
		meta skuid != %[2]d accept
		ip daddr @dns4 tcp dport { 443, 853 } reject with tcp reset
		ip6 daddr @dns6 tcp dport { 443, 853 } reject with tcp reset
		ip daddr @dns4 udp dport { 443, 853 } reject
		ip6 daddr @dns6 udp dport { 443, 853 } reject
	}
}
`, nftTable, owner, strings.Join(secureDNS4, ", "), strings.Join(secureDNS6, ", "))
}

const nftRemove = "table inet " + nftTable + " {}\ndelete table inet " + nftTable + "\n"

// command runs a system tool by its fixed path, with nothing inherited.
func command(input string, name string, args ...string) error {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, name, args...)
	cmd.Env = []string{"PATH=/usr/sbin:/usr/bin:/sbin:/bin", "LC_ALL=C"}
	cmd.Dir = "/"
	cmd.Stdin = strings.NewReader(input)
	out, err := cmd.CombinedOutput()
	if err != nil {
		return fmt.Errorf("%s: %w: %s", filepath.Base(name), err, bytes.TrimSpace(out[:min(len(out), 500)]))
	}
	return nil
}

func nft(rules string) error { return command(rules, "/usr/sbin/nft", "-f", "-") }

// siteBlocker keeps the system in line with the blocked websites.
type siteBlocker struct {
	hostsPath string
	owner     uint32

	sites     []string
	active    bool
	lastNft   time.Time
	stale     []netip.Addr
	dropAgain time.Time
	lastErr   string
}

func (b *siteBlocker) apply(sites []string) {
	now := time.Now()
	// Open tabs would keep using their connections. Look the addresses up
	// before the hosts file hides them.
	added := slices.DeleteFunc(slices.Clone(sites), func(s string) bool { return slices.Contains(b.sites, s) })
	if len(added) > 0 {
		for _, a := range resolve(expandSites(added[:min(len(added), 50)])) {
			if !slices.Contains(b.stale, a) && len(b.stale) < 2000 {
				b.stale = append(b.stale, a)
			}
		}
	}
	b.sites = slices.Clone(sites)

	var hosts []string
	if len(sites) > 0 {
		hosts = append(expandSites(sites), secureDNSHosts...)
		slices.Sort(hosts)
		hosts = slices.Compact(hosts)
	}
	err := updateHosts(b.hostsPath, hosts)

	switch {
	// Also from time to time: a firewall reload can drop our table.
	case len(sites) > 0 && (!b.active || now.Sub(b.lastNft) > 30*time.Second):
		err = errors.Join(err, nft(nftRules(b.owner)))
		b.lastNft = now
	case len(sites) == 0 && b.active:
		err = errors.Join(err, nft(nftRemove))
	}
	// Try again next time if the table could not be removed.
	b.active = len(sites) > 0 || err != nil

	if len(added) > 0 {
		dropConnections(b.owner, b.stale)
		// Once more after browsers have forgotten the old addresses.
		if b.dropAgain.IsZero() {
			b.dropAgain = now.Add(65 * time.Second)
		}
	} else if !b.dropAgain.IsZero() && now.After(b.dropAgain) {
		if b.active {
			dropConnections(b.owner, b.stale)
		}
		b.stale = nil
		b.dropAgain = time.Time{}
	}

	// This runs every second: say each problem once.
	msg := ""
	if err != nil {
		msg = err.Error()
	}
	if msg != "" && msg != b.lastErr {
		logf("blocking websites: %s", msg)
	}
	b.lastErr = msg
}

func resolve(hosts []string) []netip.Addr {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	var (
		mu    sync.Mutex
		out   []netip.Addr
		wg    sync.WaitGroup
		slots = make(chan struct{}, 32)
	)
	for _, host := range hosts {
		wg.Go(func() {
			slots <- struct{}{}
			defer func() { <-slots }()
			addrs, err := net.DefaultResolver.LookupNetIP(ctx, "ip", host+".")
			if err != nil {
				return
			}
			mu.Lock()
			defer mu.Unlock()
			for _, a := range addrs {
				a = a.Unmap().WithZone("")
				if a.IsGlobalUnicast() && !a.IsPrivate() && !slices.Contains(out, a) {
					out = append(out, a)
				}
			}
		})
	}
	wg.Wait()
	return out
}

type connection struct {
	proto  string
	local  netip.AddrPort
	remote netip.AddrPort
}

// ownedConnections reads the owner's connections to these addresses from a
// /proc/net table. Other accounts keep theirs.
func ownedConnections(proto, table string, owner uint32, addrs []netip.Addr) []connection {
	var out []connection
	for line := range strings.Lines(table) {
		f := strings.Fields(line)
		if len(f) < 8 || f[7] != strconv.FormatUint(uint64(owner), 10) {
			continue
		}
		local, ok1 := parseProcAddr(f[1])
		remote, ok2 := parseProcAddr(f[2])
		if ok1 && ok2 && slices.Contains(addrs, remote.Addr().Unmap()) {
			out = append(out, connection{proto, local, remote})
		}
	}
	return out
}

// parseProcAddr reads "0100007F:1F90": 32-bit words in host order, port in hex.
func parseProcAddr(s string) (netip.AddrPort, bool) {
	host, port, _ := strings.Cut(s, ":")
	raw, err1 := hex.DecodeString(host)
	p, err2 := strconv.ParseUint(port, 16, 16)
	if err1 != nil || err2 != nil || (len(raw) != 4 && len(raw) != 16) {
		return netip.AddrPort{}, false
	}
	for i := 0; i < len(raw); i += 4 {
		binary.NativeEndian.PutUint32(raw[i:], binary.BigEndian.Uint32(raw[i:]))
	}
	addr, ok := netip.AddrFromSlice(raw)
	return netip.AddrPortFrom(addr, uint16(p)), ok
}

func dropConnections(owner uint32, addrs []netip.Addr) {
	if len(addrs) == 0 {
		return
	}
	for _, proto := range []string{"tcp", "udp"} {
		var found []connection
		for _, suffix := range []string{"", "6"} {
			table := readSome("/proc/net/"+proto+suffix, 16<<20)
			found = append(found, ownedConnections(proto, string(table), owner, addrs)...)
		}
		for chunk := range slices.Chunk(found, 50) {
			args := []string{"-K", "-n", "--" + proto}
			for i, c := range chunk {
				if i > 0 {
					args = append(args, "or")
				}
				args = append(args, "(", "src", c.local.String(), "and", "dst", c.remote.String(), ")")
			}
			// Best effort: not every kernel can close sockets from outside.
			_ = command("", "/usr/bin/ss", args...)
		}
	}
}

// removeSiteBlocks undoes everything apply may have done.
func removeSiteBlocks(hostsPath string) error {
	err := updateHosts(hostsPath, nil)
	if _, statErr := os.Stat("/usr/sbin/nft"); errors.Is(statErr, syscall.ENOENT) {
		return err
	}
	return errors.Join(err, nft(nftRemove))
}
