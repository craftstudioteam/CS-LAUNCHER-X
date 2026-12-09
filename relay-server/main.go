package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/hashicorp/yamux"
)

const maxHandshake = 4096

var reserved = map[string]bool{"relay": true, "www": true, "api": true, "panel": true, "admin": true}

type config struct {
	listen, domain, relayHost string
	port                      int
	token, zone, owner        string
	keepSRV                   bool
}

func env(key, fallback string) string {
	if s := strings.TrimSpace(os.Getenv(key)); s != "" {
		return s
	}
	return fallback
}
func readConfig() (config, error) {
	p, e := strconv.Atoi(env("PUBLIC_PORT", "25565"))
	if e != nil || p < 1 || p > 65535 {
		return config{}, errors.New("invalid PUBLIC_PORT")
	}
	c := config{listen: env("LISTEN_ADDR", ":25565"), domain: strings.ToLower(strings.TrimSuffix(env("DOMAIN", "cscloud.cyou"), ".")), relayHost: strings.ToLower(strings.TrimSuffix(env("RELAY_HOST", "relay.cscloud.cyou"), ".")), port: p, token: os.Getenv("CF_API_TOKEN"), zone: strings.TrimSpace(os.Getenv("CF_ZONE_ID")), owner: env("CF_OWNER_TAG", "csrelay-vps1"), keepSRV: strings.EqualFold(env("KEEP_SRV_RECORDS", "false"), "true")}
	if !validDomain(c.domain) || !validDomain(c.relayHost) {
		return c, errors.New("invalid DOMAIN or RELAY_HOST")
	}
	if (c.token == "") != (c.zone == "") {
		return c, errors.New("set both CF_API_TOKEN and CF_ZONE_ID, or neither")
	}
	if c.zone != "" && !zonePattern.MatchString(c.zone) {
		return c, errors.New("invalid CF_ZONE_ID")
	}
	if !ownerPattern.MatchString(c.owner) {
		return c, errors.New("invalid CF_OWNER_TAG")
	}
	return c, nil
}
func validDomain(d string) bool {
	if len(d) > 253 || !strings.Contains(d, ".") {
		return false
	}
	for _, s := range strings.Split(d, ".") {
		if len(s) == 0 || len(s) > 63 || s[0] == '-' || s[len(s)-1] == '-' {
			return false
		}
		for _, r := range s {
			if !(r >= 'a' && r <= 'z' || r >= '0' && r <= '9' || r == '-') {
				return false
			}
		}
	}
	return true
}
func sanitize(raw string) string {
	var out strings.Builder
	dash := false
	for _, r := range strings.ToLower(raw) {
		switch {
		case r >= 'a' && r <= 'z' || r >= '0' && r <= '9':
			out.WriteRune(r)
			dash = false
		default:
			if !dash {
				out.WriteByte('-')
				dash = true
			}
		}
	}
	s := strings.Trim(out.String(), "-")
	if len(s) > 24 {
		s = strings.TrimRight(s[:24], "-")
	}
	return s
}

type dnsProvider interface {
	Create(context.Context, string) error
	Delete(context.Context, string) error
	Cleanup(context.Context) error
}
type noDNS struct{}

func (noDNS) Create(context.Context, string) error { return nil }
func (noDNS) Delete(context.Context, string) error { return nil }
func (noDNS) Cleanup(context.Context) error        { return nil }

type host struct {
	name, ip   string
	owner      string
	session    *yamux.Session
	guestSlots chan struct{}
}
type relay struct {
	cfg         config
	dns         dnsProvider
	mu          sync.Mutex
	hosts       map[string]*host
	byIP        map[string]int
	connections map[string]int
	all         chan struct{}
	wg          sync.WaitGroup
	ctx         context.Context
	locks       *lockStore
	tlsConfig   *tls.Config
	auth        accountVerifier
}

func newRelay(ctx context.Context, c config, d dnsProvider) *relay {
	return &relay{cfg: c, dns: d, hosts: map[string]*host{}, byIP: map[string]int{}, connections: map[string]int{}, all: make(chan struct{}, 1024), ctx: ctx}
}
func (r *relay) reserve(raw, ip string) (*host, error) { return r.reserveFor(raw, ip, "") }
func (r *relay) reserveFor(raw, ip, owner string) (*host, error) {
	base := sanitize(raw)
	if base == "" || reserved[base] {
		return nil, errors.New("invalid or reserved name")
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.locks != nil && r.locks.ownerOf(base) != "" && r.locks.ownerOf(base) != owner {
		return nil, errors.New("subdomain already in use")
	}
	if len(r.hosts) >= 512 || r.byIP[ip] >= 3 {
		return nil, errors.New("host limit reached")
	}
	if r.locks != nil && r.locks.ownerOf(base) == owner && owner != "" && r.hosts[base] != nil {
		return nil, errors.New("subdomain already in use")
	}
	for n := 1; n <= 10000; n++ {
		suffix := ""
		if n > 1 {
			suffix = strconv.Itoa(n)
		}
		b := base
		if len(b)+len(suffix) > 24 {
			b = strings.TrimRight(b[:24-len(suffix)], "-")
		}
		name := b + suffix
		if name != "" && !reserved[name] && r.hosts[name] == nil && (r.locks == nil || r.locks.ownerOf(name) == "" || r.locks.ownerOf(name) == owner) {
			h := &host{name: name, ip: ip, owner: owner, guestSlots: make(chan struct{}, 32)}
			r.hosts[name] = h
			r.byIP[ip]++
			return h, nil
		}
	}
	return nil, errors.New("no available name")
}
func (r *relay) release(h *host) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.hosts[h.name] == h {
		delete(r.hosts, h.name)
		r.byIP[h.ip]--
		if r.byIP[h.ip] == 0 {
			delete(r.byIP, h.ip)
		}
	}
}
func (r *relay) get(name string) *host {
	r.mu.Lock()
	defer r.mu.Unlock()
	h := r.hosts[name]
	if h != nil && h.session != nil && !h.session.IsClosed() {
		return h
	}
	return nil
}
func (r *relay) admit(ip string) bool {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.connections[ip] >= 64 {
		return false
	}
	r.connections[ip]++
	return true
}
func (r *relay) unadmit(ip string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.connections[ip]--
	if r.connections[ip] <= 0 {
		delete(r.connections, ip)
	}
}
func (r *relay) setSession(h *host, s *yamux.Session) { r.mu.Lock(); h.session = s; r.mu.Unlock() }
func (r *relay) closeHosts() {
	r.mu.Lock()
	sessions := make([]*yamux.Session, 0, len(r.hosts))
	for _, h := range r.hosts {
		if h.session != nil {
			sessions = append(sessions, h.session)
		}
	}
	r.mu.Unlock()
	for _, s := range sessions {
		s.Close()
	}
}

type bufferedConn struct {
	net.Conn
	r *bufio.Reader
}

func (c *bufferedConn) Read(b []byte) (int, error) { return c.r.Read(b) }
func (r *relay) serve(ln net.Listener) error {
	for {
		c, err := ln.Accept()
		if err != nil {
			if r.ctx.Err() != nil {
				return nil
			}
			return err
		}
		ip, _, err := net.SplitHostPort(c.RemoteAddr().String())
		if err != nil || !r.admit(ip) {
			c.Close()
			continue
		}
		select {
		case r.all <- struct{}{}:
			r.wg.Add(1)
			go func() { defer r.wg.Done(); defer func() { <-r.all; r.unadmit(ip) }(); r.handle(c) }()
		default:
			r.unadmit(ip)
			c.Close()
		}
	}
}
func (r *relay) handle(c net.Conn) {
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(15 * time.Second))
	br := bufio.NewReaderSize(c, 8192)
	header, e := br.Peek(5)
	if e != nil {
		return
	}
	// A Minecraft packet can also be 22 bytes long (0x16); recognize a TLS
	// handshake record and version, not just its first byte.
	if header[0] == 0x16 && header[1] == 0x03 && header[2] >= 0x01 && header[2] <= 0x04 && r.tlsConfig != nil {
		r.handleSecure(&bufferedConn{Conn: c, r: br})
		return
	}
	if bytes.Equal(header, []byte("HOST ")) || bytes.Equal(header, []byte("HOST\n")) {
		r.handleHostFor(c, br, "")
		return
	}
	r.handleGuest(c, br)
}
func readLine(br *bufio.Reader, limit int) (string, error) {
	b := make([]byte, 0, limit)
	for len(b) <= limit {
		x, e := br.ReadByte()
		if e != nil {
			return "", e
		}
		if x == '\n' {
			return strings.TrimSuffix(string(b), "\r"), nil
		}
		b = append(b, x)
	}
	return "", errors.New("line too long")
}
func (r *relay) handleHostFor(c net.Conn, br *bufio.Reader, owner string) {
	line, e := readLine(br, 128)
	if e != nil {
		return
	}
	var raw string
	if line == "HOST" {
		raw, e = readLine(br, 128)
		if e != nil {
			return
		}
	} else if strings.HasPrefix(line, "HOST ") {
		raw = strings.TrimSpace(strings.TrimPrefix(line, "HOST "))
	} else {
		return
	}
	ip, _, e := net.SplitHostPort(c.RemoteAddr().String())
	if e != nil {
		return
	}
	h, e := r.reserveFor(raw, ip, owner)
	if e != nil {
		fmt.Fprint(c, "ERR "+e.Error()+"\n")
		return
	}
	defer func() {
		if r.cfg.keepSRV {
			r.release(h)
			return
		}
		// Keep the name reserved while a managed DNS record is being deleted; retry transient failures.
		for {
			ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
			err := r.dns.Delete(ctx, h.name)
			cancel()
			if err == nil {
				r.release(h)
				break
			}
			log.Printf("DNS cleanup failed for %s: %v", h.name, err)
			select {
			case <-r.ctx.Done():
				return
			case <-time.After(15 * time.Second):
			}
		}
	}()
	ctx, cancel := context.WithTimeout(r.ctx, 12*time.Second)
	e = r.dns.Create(ctx, h.name)
	cancel()
	if e != nil {
		log.Printf("DNS setup failed for %s: %v", h.name, e)
		fmt.Fprint(c, "ERR DNS unavailable\n")
		return
	}
	_ = c.SetDeadline(time.Time{})
	yc := yamux.DefaultConfig()
	yc.MaxStreamWindowSize = 256 * 1024
	yc.EnableKeepAlive = true
	yc.KeepAliveInterval = 30 * time.Second
	yc.LogOutput = io.Discard
	sess, e := yamux.Client(&bufferedConn{Conn: c, r: br}, yc)
	if e != nil {
		return
	}
	defer sess.Close()
	r.setSession(h, sess)
	if _, e = fmt.Fprintf(c, "OK %s.%s\n", h.name, r.cfg.domain); e != nil {
		return
	}
	log.Printf("host online: %s", h.name)
	select {
	case <-sess.CloseChan():
	case <-r.ctx.Done():
		sess.Close()
	}
	sess.Close()
	log.Printf("host offline: %s", h.name)
}
func varint(rd io.ByteReader) (int, error) {
	n := 0
	for i := 0; i < 5; i++ {
		b, e := rd.ReadByte()
		if e != nil {
			return 0, e
		}
		n |= int(b&127) << (7 * i)
		if b&128 == 0 {
			return n, nil
		}
	}
	return 0, errors.New("invalid VarInt")
}
func readHandshake(br *bufio.Reader, domain, relayHost string) (string, []byte, error) {
	var prefix []byte
	length := 0
	for i := 0; i < 5; i++ {
		b, e := br.ReadByte()
		if e != nil {
			return "", nil, e
		}
		prefix = append(prefix, b)
		length |= int(b&127) << (7 * i)
		if b&128 == 0 {
			break
		}
		if i == 4 {
			return "", nil, errors.New("invalid length")
		}
	}
	if length < 1 || length > maxHandshake {
		return "", nil, errors.New("invalid packet size")
	}
	payload := make([]byte, length)
	if _, e := io.ReadFull(br, payload); e != nil {
		return "", nil, e
	}
	rd := bytes.NewReader(payload)
	id, e := varint(rd)
	if e != nil || id != 0 {
		return "", nil, errors.New("not a handshake")
	}
	if _, e = varint(rd); e != nil {
		return "", nil, e
	}
	n, e := varint(rd)
	if e != nil || n < 1 || n > 255 || n > rd.Len() {
		return "", nil, errors.New("invalid hostname")
	}
	b := make([]byte, n)
	io.ReadFull(rd, b)
	hostname := strings.ToLower(strings.TrimSuffix(string(b), "."))
	if strings.ContainsAny(hostname, "\x00/\\ ") {
		return "", nil, errors.New("invalid hostname")
	}
	var port [2]byte
	if _, e = io.ReadFull(rd, port[:]); e != nil {
		return "", nil, e
	}
	state, e := varint(rd)
	if e != nil || (state != 1 && state != 2 && state != 3) {
		return "", nil, errors.New("invalid handshake state")
	}
	// Some Minecraft clients send the SRV target, others retain the typed address.
	// Accept both, checking the more specific relay suffix first.
	var slug string
	if strings.HasSuffix(hostname, "."+relayHost) {
		slug = strings.TrimSuffix(hostname, "."+relayHost)
	} else if strings.HasSuffix(hostname, "."+domain) {
		slug = strings.TrimSuffix(hostname, "."+domain)
	} else {
		return "", nil, errors.New("unknown domain")
	}
	if sanitize(slug) != slug || slug == "" || strings.Contains(slug, ".") {
		return "", nil, errors.New("invalid host label")
	}
	return slug, append(prefix, payload...), nil
}
func (r *relay) handleGuest(c net.Conn, br *bufio.Reader) {
	name, packet, e := readHandshake(br, r.cfg.domain, r.cfg.relayHost)
	if e != nil {
		return
	}
	h := r.get(name)
	state, e := handshakeState(packet)
	if e != nil {
		return
	}
	if state == 1 {
		r.handleStatus(c, br, h, packet)
		return
	}
	if h == nil {
		if state == 2 {
			offlineDisconnect(c, br)
		}
		return
	}
	select {
	case h.guestSlots <- struct{}{}:
		defer func() { <-h.guestSlots }()
	default:
		return
	}
	stream, e := h.session.OpenStream()
	if e != nil {
		return
	}
	defer stream.Close()
	if _, e = stream.Write(packet); e != nil {
		return
	}
	_ = c.SetDeadline(time.Time{})
	done := make(chan struct{}, 2)
	go func() { _, _ = io.Copy(stream, br); _ = stream.Close(); done <- struct{}{} }()
	go func() {
		_, _ = io.Copy(c, stream)
		if tcp, ok := c.(*net.TCPConn); ok {
			_ = tcp.CloseWrite()
		}
		done <- struct{}{}
	}()
	select {
	case <-done:
	case <-r.ctx.Done():
	}
	_ = c.Close()
	_ = stream.Close()
	<-done
}
func main() {
	c, e := readConfig()
	if e != nil {
		log.Fatal(e)
	}
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGTERM, syscall.SIGINT)
	defer stop()
	var dns dnsProvider = noDNS{}
	if c.token != "" {
		dns = newCloudflare(c)
		if !c.keepSRV {
			start, cancel := context.WithTimeout(ctx, 2*time.Minute)
			e = dns.Cleanup(start)
			cancel()
			if e != nil {
				log.Fatalf("DNS reconciliation failed: %v", e)
			}
		}
		log.Print("Cloudflare SRV management enabled")
	} else {
		log.Print("Cloudflare disabled: DNS records will not be created")
	}
	ln, e := net.Listen("tcp", c.listen)
	if e != nil {
		log.Fatal(e)
	}
	r := newRelay(ctx, c, dns)
	cert, certErr := tls.LoadX509KeyPair("relay-tls-cert.pem", "relay-tls-key.pem")
	if certErr != nil {
		log.Fatalf("Cannot load required relay TLS key: %v", certErr)
	}
	r.tlsConfig = &tls.Config{Certificates: []tls.Certificate{cert}, MinVersion: tls.VersionTLS12}
	r.locks, e = openLocks("relay-locks.json")
	if e != nil {
		log.Fatalf("Cannot load subdomain lock database: %v", e)
	}
	r.auth = verifyCSAccount
	go func() { <-ctx.Done(); ln.Close(); r.closeHosts() }()
	log.Printf("relay listening on %s, domain %s, advertised port %d", c.listen, c.domain, c.port)
	if e = r.serve(ln); e != nil {
		log.Printf("listener error: %v", e)
		stop()
		r.closeHosts()
	}
	r.wg.Wait()
}
