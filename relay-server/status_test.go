package main

import (
	"bufio"
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"os"
	"testing"
	"time"
)

func statusHandshake(name string) []byte { p := handshake(name); p[len(p)-1] = 1; return p }
func expectRelayStatus(t *testing.T, rd *bufio.Reader, wantName string, online float64, secondLine, color string) {
	t.Helper()
	status, err := readHostStatus(rd)
	if err != nil {
		t.Fatal(err)
	}
	version := status["version"].(map[string]any)
	if version["name"] != wantName {
		t.Fatalf("version: %v", version)
	}
	players := status["players"].(map[string]any)
	if players["online"] != online {
		t.Fatalf("players: %v", players)
	}
	d := status["description"].(map[string]any)
	extra := d["extra"].([]any)
	l1 := extra[0].(map[string]any)
	l2 := extra[1].(map[string]any)
	if l1["text"] != "         ⚡ CS LAUNCHER ✦ CS RELAY" || l1["color"] != "green" || l1["bold"] != true {
		t.Fatalf("line1: %#v", l1)
	}
	if l2["text"] != "\n       "+secondLine || l2["color"] != color || l2["bold"] != false {
		t.Fatalf("line2: %#v", l2)
	}
}
func TestOfflineStatusAndPong(t *testing.T) {
	addr, _, _ := startTestRelay(t)
	c, err := net.DialTimeout("tcp", addr, time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(5 * time.Second))
	if _, err = c.Write(append(statusHandshake("offline.cscloud.cyou"), framed([]byte{0})...)); err != nil {
		t.Fatal(err)
	}
	rd := bufio.NewReader(c)
	expectRelayStatus(t, rd, "§cWorld Offline", 0, "WORLD OFFLINE • ASK HOST TO OPEN", "#FFAA00")
	ping := []byte{1, 0, 1, 2, 3, 4, 5, 6, 7}
	if _, err = c.Write(framed(ping)); err != nil {
		t.Fatal(err)
	}
	pong, err := readFrame(rd, 16)
	if err != nil || !bytes.Equal(pong, ping) {
		t.Fatalf("pong=%v err=%v", pong, err)
	}
}
func TestLiveStatusPreservesMetadataAndHostRouting(t *testing.T) {
	addr, _, _ := startTestRelay(t)
	_, host := connectHost(t, addr, "HOST alex\n", "OK alex.cscloud.cyou\n")
	done := make(chan error, 1)
	go func() {
		s, e := host.AcceptStream()
		if e != nil {
			done <- e
			return
		}
		defer s.Close()
		_ = s.SetDeadline(time.Now().Add(5 * time.Second))
		rd := bufio.NewReader(s)
		if _, e = readFrame(rd, maxHandshake); e != nil {
			done <- e
			return
		}
		if p, e := readFrame(rd, 16); e != nil || !bytes.Equal(p, []byte{0}) {
			done <- fmt.Errorf("bad request: %v", e)
			return
		}
		data := map[string]any{"version": map[string]any{"name": "1.20.4", "protocol": 765}, "players": map[string]any{"online": 3, "max": 12}, "description": map[string]any{"text": "old"}, "favicon": "data:image/png;base64,TEST"}
		raw, e := json.Marshal(data)
		if e != nil {
			done <- e
			return
		}
		payload := append([]byte{0}, encodeVarint(len(raw))...)
		payload = append(payload, raw...)
		_, e = s.Write(framed(payload))
		done <- e
	}()
	c, err := net.DialTimeout("tcp", addr, time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(5 * time.Second))
	packet := append(statusHandshake("alex.relay.cscloud.cyou"), framed([]byte{0})...)
	if _, err = c.Write(packet); err != nil {
		t.Fatal(err)
	}
	status, err := readHostStatus(bufio.NewReader(c))
	if err != nil {
		t.Fatal(err)
	}
	if status["version"].(map[string]any)["name"] != "1.20.4" || status["players"].(map[string]any)["online"] != float64(3) || status["favicon"] != "data:image/png;base64,TEST" {
		t.Fatalf("live status metadata changed: %#v", status)
	}
	d := status["description"].(map[string]any)["extra"].([]any)
	l1, l2 := d[0].(map[string]any), d[1].(map[string]any)
	if l1["text"] != "         ⚡ CS LAUNCHER ✦ CS RELAY" || l1["color"] != "green" || l1["bold"] != true || l2["text"] != "\n       ᴘʟᴀʏ ᴡɪᴛʜ ꜰʀɪᴇɴᴅs • ᴄsᴄʟᴏᴜᴅ.ᴄʏᴏᴜ" || l2["color"] != "#0080FF" || l2["bold"] != false {
		t.Fatalf("wrong live MOTD %#v", d)
	}
	if err = <-done; err != nil && err != io.EOF {
		t.Fatal(err)
	}
}

func TestOfflineLoginDisconnect(t *testing.T) {
	addr, _, _ := startTestRelay(t)
	c, err := net.DialTimeout("tcp", addr, time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(5 * time.Second))
	name := "Guest"
	login := append([]byte{0}, encodeVarint(len(name))...)
	login = append(login, []byte(name)...)
	login = append(login, make([]byte, 16)...)
	if _, err = c.Write(append(handshake("offline.cscloud.cyou"), framed(login)...)); err != nil {
		t.Fatal(err)
	}
	payload, err := readFrame(bufio.NewReader(c), 4096)
	if err != nil {
		t.Fatal(err)
	}
	rd := bytes.NewReader(payload)
	id, err := varint(rd)
	if err != nil || id != 0 {
		t.Fatalf("bad disconnect id %v %v", id, err)
	}
	n, err := varint(rd)
	if err != nil || n != rd.Len() {
		t.Fatalf("bad component length %d %v", n, err)
	}
	var reason map[string]any
	if err = json.NewDecoder(rd).Decode(&reason); err != nil {
		t.Fatal(err)
	}
	extra := reason["extra"].([]any)
	if extra[1].(map[string]any)["text"] != "This world is currently offline.\n" {
		t.Fatalf("reason %#v", reason)
	}
}

func TestDeployedLiveStatus(t *testing.T) {
	addr := os.Getenv("RELAY_SMOKE_ADDR")
	if addr == "" {
		t.Skip("set RELAY_SMOKE_ADDR")
	}
	label := fmt.Sprintf("status-%d", time.Now().UnixNano()%100000000000)
	_, host := connectHost(t, addr, "HOST "+label+"\n", "OK "+label+".cscloud.cyou\n")
	done := make(chan error, 1)
	go func() {
		s, e := host.AcceptStream()
		if e != nil {
			done <- e
			return
		}
		defer s.Close()
		s.SetDeadline(time.Now().Add(10 * time.Second))
		rd := bufio.NewReader(s)
		if _, e = readFrame(rd, maxHandshake); e != nil {
			done <- e
			return
		}
		if _, e = readFrame(rd, 16); e != nil {
			done <- e
			return
		}
		data := map[string]any{"version": map[string]any{"name": "1.20.4", "protocol": 765}, "players": map[string]any{"online": 3, "max": 12}, "description": map[string]any{"text": "host default"}, "favicon": "data:image/png;base64,TEST"}
		raw, e := json.Marshal(data)
		if e != nil {
			done <- e
			return
		}
		payload := append([]byte{0}, encodeVarint(len(raw))...)
		payload = append(payload, raw...)
		_, e = s.Write(framed(payload))
		done <- e
	}()
	c, e := net.DialTimeout("tcp", addr, 10*time.Second)
	if e != nil {
		t.Fatal(e)
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(10 * time.Second))
	if _, e = c.Write(append(statusHandshake(label+".cscloud.cyou"), framed([]byte{0})...)); e != nil {
		t.Fatal(e)
	}
	expectRelayStatus(t, bufio.NewReader(c), "1.20.4", 3, "ᴘʟᴀʏ ᴡɪᴛʜ ꜰʀɪᴇɴᴅs • ᴄsᴄʟᴏᴜᴅ.ᴄʏᴏᴜ", "#0080FF")
	if e = <-done; e != nil {
		t.Fatal(e)
	}
}
