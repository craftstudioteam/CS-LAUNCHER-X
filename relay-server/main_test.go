package main

import (
	"bufio"
	"bytes"
	"context"
	"fmt"
	"io"
	"net"
	"os"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/hashicorp/yamux"
)

func TestSanitizeAndReserved(t *testing.T) {
	for in, want := range map[string]string{"ROHIT_45": "rohit-45", "  a__ B  ": "a-b", "ADMIN": "admin", "abcdefghijklmnopqrstuvwx0123": "abcdefghijklmnopqrstuvwx", "__": ""} {
		if got := sanitize(in); got != want {
			t.Errorf("%q got %q, want %q", in, got, want)
		}
	}
	r := newRelay(context.Background(), config{}, noDNS{})
	for name := range reserved {
		if _, err := r.reserve(name, "127.0.0.1"); err == nil {
			t.Errorf("reserved %s accepted", name)
		}
	}
}
func TestConcurrentDuplicateAndReuse(t *testing.T) {
	r := newRelay(context.Background(), config{}, noDNS{})
	var wg sync.WaitGroup
	names := make(chan string, 20)
	for i := 0; i < 20; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			h, e := r.reserve("ROHIT_45", fmt.Sprintf("ip-%d", i))
			if e != nil {
				t.Error(e)
				return
			}
			names <- h.name
		}(i)
	}
	wg.Wait()
	close(names)
	seen := map[string]bool{}
	for n := range names {
		if seen[n] {
			t.Fatalf("duplicate allocation %s", n)
		}
		seen[n] = true
	}
	for _, n := range []string{"rohit-45", "rohit-452", "rohit-453"} {
		if !seen[n] {
			t.Errorf("missing %s", n)
		}
	}
	h := r.hosts["rohit-45"]
	r.release(h)
	h, e := r.reserve("ROHIT_45", "another")
	if e != nil || h.name != "rohit-45" {
		t.Fatalf("reuse: %#v %v", h, e)
	}
	r2 := newRelay(context.Background(), config{}, noDNS{})
	a, _ := r2.reserve("abcdefghijklmnopqrstuvwx", "ip1")
	b, _ := r2.reserve("abcdefghijklmnopqrstuvwx", "ip2")
	if len(a.name) > 24 || len(b.name) > 24 || b.name != "abcdefghijklmnopqrstuvw2" {
		t.Fatalf("long suffix: %s %s", a.name, b.name)
	}
}
func testConfig() config {
	return config{domain: "cscloud.cyou", relayHost: "relay.cscloud.cyou", port: 25565, owner: "test"}
}
func startTestRelay(t *testing.T) (string, *relay, context.CancelFunc) {
	t.Helper()
	ctx, cancel := context.WithCancel(context.Background())
	r := newRelay(ctx, testConfig(), noDNS{})
	ln, e := net.Listen("tcp", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	go func() { <-ctx.Done(); ln.Close(); r.closeHosts() }()
	done := make(chan struct{})
	go func() { defer close(done); r.serve(ln) }()
	t.Cleanup(func() { cancel(); ln.Close(); <-done; r.closeHosts(); r.wg.Wait() })
	return ln.Addr().String(), r, cancel
}
func connectHost(t *testing.T, addr, line, want string) (net.Conn, *yamux.Session) {
	t.Helper()
	c, e := net.DialTimeout("tcp", addr, 3*time.Second)
	if e != nil {
		t.Fatal(e)
	}
	c.SetDeadline(time.Now().Add(20 * time.Second))
	fmt.Fprint(c, line)
	br := bufio.NewReader(c)
	s, e := br.ReadString('\n')
	if e != nil || s != want {
		t.Fatalf("host reply %q err %v, want %q", s, e, want)
	}
	c.SetDeadline(time.Time{})
	yc := yamux.DefaultConfig()
	yc.EnableKeepAlive = false
	yc.LogOutput = io.Discard
	sess, e := yamux.Server(&bufferedConn{Conn: c, r: br}, yc)
	if e != nil {
		t.Fatal(e)
	}
	t.Cleanup(func() { sess.Close(); c.Close() })
	return c, sess
}
func vi(n int) []byte {
	var b []byte
	for {
		v := byte(n & 127)
		n >>= 7
		if n != 0 {
			v |= 128
		}
		b = append(b, v)
		if n == 0 {
			return b
		}
	}
}
func handshake(name string) []byte {
	p := []byte{0}
	p = append(p, vi(765)...)
	p = append(p, vi(len(name))...)
	p = append(p, []byte(name)...)
	p = append(p, 0x63, 0xdd, 2)
	return append(vi(len(p)), p...)
}
func TestHostDuplicateReuseAndYamuxTraffic(t *testing.T) {
	addr, r, _ := startTestRelay(t)
	c1, sess := connectHost(t, addr, "HOST ROHIT_45\n", "OK rohit-45.cscloud.cyou\n")
	_, _ = connectHost(t, addr, "HOST ROHIT_45\n", "OK rohit-452.cscloud.cyou\n")
	guest, e := net.DialTimeout("tcp", addr, 3*time.Second)
	if e != nil {
		t.Fatal(e)
	}
	defer guest.Close()
	guest.SetDeadline(time.Now().Add(5 * time.Second))
	packet := handshake("rohit-45.cscloud.cyou")
	payload := []byte("client-to-host")
	guest.Write(append(packet, payload...))
	stream, e := sess.AcceptStream()
	if e != nil {
		t.Fatal(e)
	}
	defer stream.Close()
	stream.SetDeadline(time.Now().Add(5 * time.Second))
	got := make([]byte, len(packet)+len(payload))
	if _, e = io.ReadFull(stream, got); e != nil || !bytes.Equal(got, append(packet, payload...)) {
		t.Fatalf("handshake replay got %x err %v", got, e)
	}
	stream.Write([]byte("host-to-client"))
	reply := make([]byte, len("host-to-client"))
	if _, e = io.ReadFull(guest, reply); e != nil || string(reply) != "host-to-client" {
		t.Fatalf("return traffic %q %v", reply, e)
	}
	sess.Close()
	c1.Close()
	end := time.Now().Add(3 * time.Second)
	for time.Now().Before(end) {
		r.mu.Lock()
		_, exists := r.hosts["rohit-45"]
		r.mu.Unlock()
		if !exists {
			break
		}
		time.Sleep(10 * time.Millisecond)
	}
	_, _ = connectHost(t, addr, "HOST ROHIT_45\n", "OK rohit-45.cscloud.cyou\n")
}
func TestHostAlternateFormAndInvalidHandshake(t *testing.T) {
	addr, _, _ := startTestRelay(t)
	_, _ = connectHost(t, addr, "HOST\nTest User\n", "OK test-user.cscloud.cyou\n")
	for _, s := range []string{"relay.cscloud.cyou", "bad.other.example", "x.cscloud.cyou\x00evil"} {
		_, _, e := readHandshake(bufio.NewReader(bytes.NewReader(handshake(s))), "cscloud.cyou", "relay.cscloud.cyou")
		if strings.HasPrefix(s, "relay.") {
			if e != nil {
				t.Fatal(e)
			}
		} else if e == nil {
			t.Fatalf("accepted hostname %q", s)
		}
	}
	for _, b := range [][]byte{{255, 255, 255, 255, 255}, {0}, vi(5000)} {
		if _, _, e := readHandshake(bufio.NewReader(bytes.NewReader(b)), "cscloud.cyou", "relay.cscloud.cyou"); e == nil {
			t.Fatalf("accepted malformed %x", b)
		}
	}
}

// Opt-in test against a deployed relay. It does not depend on DNS and uses a disposable name.
func TestDeployedRelaySmoke(t *testing.T) {
	addr := os.Getenv("RELAY_SMOKE_ADDR")
	if addr == "" {
		t.Skip("set RELAY_SMOKE_ADDR to test a deployed relay")
	}
	label := fmt.Sprintf("smoke-%d", time.Now().UnixNano()%100000000000)
	_, host := connectHost(t, addr, "HOST "+label+"\n", "OK "+label+".cscloud.cyou\n")
	guest, err := net.DialTimeout("tcp", addr, 8*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer guest.Close()
	guest.SetDeadline(time.Now().Add(10 * time.Second))
	pkt := handshake(label + ".cscloud.cyou")
	if _, err = guest.Write(append(pkt, []byte("ping")...)); err != nil {
		t.Fatal(err)
	}
	stream, err := host.AcceptStream()
	if err != nil {
		t.Fatal(err)
	}
	defer stream.Close()
	stream.SetDeadline(time.Now().Add(10 * time.Second))
	want := append(pkt, []byte("ping")...)
	got := make([]byte, len(want))
	if _, err = io.ReadFull(stream, got); err != nil || !bytes.Equal(got, want) {
		t.Fatalf("host received %x: %v", got, err)
	}
	if _, err = stream.Write([]byte("pong")); err != nil {
		t.Fatal(err)
	}
	reply := make([]byte, 4)
	if _, err = io.ReadFull(guest, reply); err != nil || string(reply) != "pong" {
		t.Fatalf("guest received %q: %v", reply, err)
	}
}

// End-to-end live DNS test: a real temporary Cloudflare SRV record, relay target,
// and a simulated Yamux host/guest exchange. It does not require a Minecraft client.
func TestDeployedRelayDNS(t *testing.T) {
	addr := os.Getenv("RELAY_SMOKE_ADDR")
	if addr == "" {
		t.Skip("set RELAY_SMOKE_ADDR for live DNS")
	}
	label := fmt.Sprintf("dns-%d", time.Now().UnixNano()%100000000000)
	_, host := connectHost(t, addr, "HOST "+label+"\n", "OK "+label+".cscloud.cyou\n")
	var records []*net.SRV
	var err error
	for attempt := 0; attempt < 8; attempt++ {
		_, records, err = net.LookupSRV("minecraft", "tcp", label+".cscloud.cyou")
		if err == nil && len(records) > 0 {
			break
		}
		time.Sleep(2 * time.Second)
	}
	if err != nil || len(records) == 0 {
		t.Fatalf("SRV lookup failed: %v", err)
	}
	srv := records[0]
	if strings.TrimSuffix(srv.Target, ".") != label+".relay.cscloud.cyou" || srv.Port != 25565 {
		t.Fatalf("wrong SRV: %#v", srv)
	}
	ips, err := net.LookupHost(srv.Target)
	if err != nil {
		t.Fatal(err)
	}
	found := false
	for _, ip := range ips {
		if ip == "32.236.158.0" {
			found = true
		}
	}
	if !found {
		t.Fatalf("DNS target resolved to unexpected addresses: %v", ips)
	}
	t.Logf("SRV %s -> %s:%d (%v)", label+".cscloud.cyou", srv.Target, srv.Port, ips)
	guest, err := net.DialTimeout("tcp", net.JoinHostPort(srv.Target, fmt.Sprint(srv.Port)), 10*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer guest.Close()
	guest.SetDeadline(time.Now().Add(12 * time.Second))
	pkt := handshake(label + ".cscloud.cyou")
	if _, err = guest.Write(append(pkt, []byte("ping")...)); err != nil {
		t.Fatal(err)
	}
	stream, err := host.AcceptStream()
	if err != nil {
		t.Fatal(err)
	}
	defer stream.Close()
	stream.SetDeadline(time.Now().Add(12 * time.Second))
	want := append(pkt, []byte("ping")...)
	got := make([]byte, len(want))
	if _, err = io.ReadFull(stream, got); err != nil || !bytes.Equal(got, want) {
		t.Fatalf("host received %x: %v", got, err)
	}
	if _, err = stream.Write([]byte("pong")); err != nil {
		t.Fatal(err)
	}
	reply := make([]byte, 4)
	if _, err = io.ReadFull(guest, reply); err != nil || string(reply) != "pong" {
		t.Fatalf("guest received %q: %v", reply, err)
	}
}

func TestHandshakeRoutesTypedAndSRVTargetNames(t *testing.T) {
	for _, name := range []string{"alice.cscloud.cyou", "alice.relay.cscloud.cyou", "ALICE.RELAY.CSCLOUD.CYOU."} {
		got, raw, err := readHandshake(bufio.NewReader(bytes.NewReader(handshake(name))), "cscloud.cyou", "relay.cscloud.cyou")
		if err != nil || got != "alice" || !bytes.Equal(raw, handshake(name)) {
			t.Fatalf("%s: got %q, err %v", name, got, err)
		}
	}
	for _, name := range []string{"alice.evil.relay.cscloud.cyou", "alice-relay.cscloud.cyou.evil.test"} {
		if _, _, err := readHandshake(bufio.NewReader(bytes.NewReader(handshake(name))), "cscloud.cyou", "relay.cscloud.cyou"); err == nil {
			t.Fatalf("accepted %q", name)
		}
	}
}
