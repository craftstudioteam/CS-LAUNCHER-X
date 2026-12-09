package main

import (
	"bufio"
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestLocksPersistProtectRenameAndUnlock(t *testing.T) {
	p := filepath.Join(t.TempDir(), "locks.json")
	l, e := openLocks(p)
	if e != nil {
		t.Fatal(e)
	}
	r := newRelay(context.Background(), testConfig(), noDNS{})
	r.locks = l
	if _, e = r.lockAction("owner1", "lock", "home"); e != nil {
		t.Fatal(e)
	}
	if _, e = r.reserve("home", "legacy"); e == nil {
		t.Fatal("legacy client used locked name")
	}
	if _, e = r.reserveFor("home", "wrong", "owner2"); e == nil {
		t.Fatal("other account used locked name")
	}
	if _, e = r.lockAction("owner2", "lock", "home"); e == nil {
		t.Fatal("second owner stole name")
	}
	h, e := r.reserveFor("home", "owner-ip", "owner1")
	if e != nil || h.name != "home" {
		t.Fatal("owner rejected", e)
	}
	if _, e = r.lockAction("owner1", "lock", "newhome"); e == nil {
		t.Fatal("rename while hosting must fail")
	}
	r.release(h)
	if _, e = r.lockAction("owner1", "lock", "newhome"); e != nil {
		t.Fatal(e)
	}
	l2, e := openLocks(p)
	if e != nil || l2.ownerOf("newhome") != "owner1" || l2.ownerOf("home") != "" {
		t.Fatal("rename persistence", e)
	}
	if _, e = r.lockAction("owner1", "unlock", ""); e != nil {
		t.Fatal(e)
	}
	l2, e = openLocks(p)
	if e != nil || len(l2.names) != 0 {
		t.Fatal("unlock persistence", e)
	}
}
func TestLockRacesAndCorruption(t *testing.T) {
	p := filepath.Join(t.TempDir(), "locks.json")
	l, _ := openLocks(p)
	r := newRelay(context.Background(), testConfig(), noDNS{})
	r.locks = l
	var wg sync.WaitGroup
	wins := make(chan bool, 2)
	for _, owner := range []string{"one", "two"} {
		wg.Add(1)
		go func(o string) { defer wg.Done(); _, e := r.lockAction(o, "lock", "same"); wins <- e == nil }(owner)
	}
	wg.Wait()
	close(wins)
	n := 0
	for v := range wins {
		if v {
			n++
		}
	}
	if n != 1 {
		t.Fatalf("got %d winners", n)
	}
	if e := os.WriteFile(p, []byte("garbage"), 0600); e != nil {
		t.Fatal(e)
	}
	if _, e := openLocks(p); e == nil {
		t.Fatal("corruption accepted")
	}
}
func TestLockedSuffixIsSkipped(t *testing.T) {
	p := filepath.Join(t.TempDir(), "locks.json")
	l, _ := openLocks(p)
	r := newRelay(context.Background(), testConfig(), noDNS{})
	r.locks = l
	if _, e := r.lockAction("one", "lock", "home2"); e != nil {
		t.Fatal(e)
	}
	if _, e := r.reserve("home", "ip1"); e != nil {
		t.Fatal(e)
	}
	h, e := r.reserve("home", "ip2")
	if e != nil || h.name != "home3" {
		t.Fatal(h, e)
	}
}

func TestSecureChannelAndLegacyCannotBypassLock(t *testing.T) {
	key, e := rsa.GenerateKey(rand.Reader, 2048)
	if e != nil {
		t.Fatal(e)
	}
	tmpl := &x509.Certificate{SerialNumber: big.NewInt(1), DNSNames: []string{"relay.cscloud.cyou"}, NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour), KeyUsage: x509.KeyUsageDigitalSignature | x509.KeyUsageCertSign, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}, IsCA: true, BasicConstraintsValid: true}
	der, e := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if e != nil {
		t.Fatal(e)
	}
	parsed, e := x509.ParseCertificate(der)
	if e != nil {
		t.Fatal(e)
	}
	cert := tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	r := newRelay(ctx, testConfig(), noDNS{})
	r.locks, e = openLocks(filepath.Join(t.TempDir(), "locks.json"))
	if e != nil {
		t.Fatal(e)
	}
	r.tlsConfig = &tls.Config{Certificates: []tls.Certificate{cert}, MinVersion: tls.VersionTLS12}
	r.auth = func(ctx context.Context, token string) (string, error) {
		if token == "valid-owner-token" {
			return "owner1", nil
		}
		return "", errors.New("invalid account session")
	}
	ln, e := net.Listen("tcp", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	defer ln.Close()
	go r.serve(ln)
	root := x509.NewCertPool()
	root.AddCert(parsed)
	control := func(action, name, token string) controlReply {
		c, e := tls.Dial("tcp", ln.Addr().String(), &tls.Config{RootCAs: root, ServerName: "relay.cscloud.cyou", MinVersion: tls.VersionTLS12})
		if e != nil {
			t.Fatal(e)
		}
		defer c.Close()
		b, _ := json.Marshal(controlRequest{Token: token, Action: action, Name: name})
		fmt.Fprintf(c, "%s\n", b)
		var out controlReply
		if e = json.NewDecoder(c).Decode(&out); e != nil {
			t.Fatal(e)
		}
		return out
	}
	if res := control("lock", "wonder", "valid-owner-token"); !res.OK {
		t.Fatal(res)
	}
	if res := control("status", "", "invalid-token-here"); res.OK {
		t.Fatal("unauthorized")
	}
	legacy, e := net.Dial("tcp", ln.Addr().String())
	if e != nil {
		t.Fatal(e)
	}
	fmt.Fprint(legacy, "HOST wonder\n")
	line, e := bufio.NewReader(legacy).ReadString('\n')
	legacy.Close()
	if e != nil || !strings.Contains(line, "already in use") {
		t.Fatal("legacy bypass", line, e)
	}
	c, e := tls.Dial("tcp", ln.Addr().String(), &tls.Config{RootCAs: root, ServerName: "relay.cscloud.cyou", MinVersion: tls.VersionTLS12})
	if e != nil {
		t.Fatal(e)
	}
	defer c.Close()
	fmt.Fprint(c, `{"token":"valid-owner-token","action":"host"}`+"\n")
	br := bufio.NewReader(c)
	reply, e := br.ReadString('\n')
	if e != nil || !strings.Contains(reply, `"ok":true`) {
		t.Fatal(reply, e)
	}
	fmt.Fprint(c, "HOST wonder\n")
	reply, e = br.ReadString('\n')
	if e != nil || reply != "OK wonder.cscloud.cyou\n" {
		t.Fatal(reply, e)
	}
}

func TestMinecraftPacketLength22IsNotMistakenForTLS(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	r := newRelay(ctx, testConfig(), noDNS{})
	r.tlsConfig = &tls.Config{}
	ln, e := net.Listen("tcp", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	defer ln.Close()
	go r.serve(ln)
	packet := handshake("ab.cscloud.cyou")
	if packet[0] != 0x16 {
		t.Fatalf("test needs packet length 0x16: %x", packet)
	}
	packet[len(packet)-1] = 1 // server-list status
	c, e := net.DialTimeout("tcp", ln.Addr().String(), 3*time.Second)
	if e != nil {
		t.Fatal(e)
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(5 * time.Second))
	if _, e = c.Write(append(packet, 1, 0)); e != nil {
		t.Fatal(e)
	}
	first := make([]byte, 1)
	if _, e = io.ReadFull(c, first); e != nil {
		t.Fatalf("Minecraft status was treated as TLS: %v", e)
	}
}
