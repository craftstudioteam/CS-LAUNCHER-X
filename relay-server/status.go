package main

import (
	"bufio"
	"bytes"
	"encoding/json"
	"errors"
	"io"
	"net"
	"time"
)

// Exact whitespace is intentional. Minecraft fonts and window widths can still
// make perceived centering differ; don't trim these components.
func relayDescription(secondLine string, color string) map[string]any {
	return map[string]any{"text": "", "extra": []any{
		map[string]any{"text": "         ⚡ CS LAUNCHER ✦ CS RELAY", "color": "green", "bold": true},
		map[string]any{"text": "\n       " + secondLine, "color": color, "bold": false},
	}}
}

const defaultSecondLine = "ᴘʟᴀʏ ᴡɪᴛʜ ꜰʀɪᴇɴᴅs • ᴄsᴄʟᴏᴜᴅ.ᴄʏᴏᴜ"
const offlineSecondLine = "WORLD OFFLINE • ASK HOST TO OPEN"
const unavailableSecondLine = "WORLD UNAVAILABLE • TRY AGAIN"

func encodeVarint(n int) []byte {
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
func framed(payload []byte) []byte { return append(encodeVarint(len(payload)), payload...) }
func readFrame(rd *bufio.Reader, max int) ([]byte, error) {
	n, e := varint(rd)
	if e != nil {
		return nil, e
	}
	if n < 1 || n > max {
		return nil, errors.New("bad frame size")
	}
	p := make([]byte, n)
	_, e = io.ReadFull(rd, p)
	return p, e
}
func handshakeState(packet []byte) (int, error) {
	rd := bufio.NewReader(bytes.NewReader(packet))
	p, e := readFrame(rd, maxHandshake)
	if e != nil {
		return 0, e
	}
	b := bytes.NewReader(p)
	id, e := varint(b)
	if e != nil || id != 0 {
		return 0, errors.New("bad handshake")
	}
	if _, e = varint(b); e != nil {
		return 0, e
	}
	n, e := varint(b)
	if e != nil || n < 1 || n > 255 || n+2 > b.Len() {
		return 0, errors.New("bad name")
	}
	if _, e = b.Seek(int64(n+2), io.SeekCurrent); e != nil {
		return 0, e
	}
	return varint(b)
}
func offlineStatus(registered bool) map[string]any {
	label, message := "§cWorld Offline", offlineSecondLine
	if registered {
		label, message = "§eWorld Unavailable", unavailableSecondLine
	}
	return map[string]any{"version": map[string]any{"name": label, "protocol": -1},
		"players": map[string]any{"max": 12, "online": 0}, "description": relayDescription(message, "#FFAA00")}
}

// In the login state the disconnect reason is a length-prefixed JSON text
// component, including in recent releases. Consume the bounded Login Start
// before replying so closing the TCP socket doesn't discard the reason.
func offlineDisconnect(c net.Conn, br *bufio.Reader) {
	_ = c.SetDeadline(time.Now().Add(5 * time.Second))
	p, err := readFrame(br, 1024)
	if err != nil || len(p) < 2 || p[0] != 0 {
		return
	}
	reason := map[string]any{"text": "", "extra": []any{
		map[string]any{"text": "CS RELAY\n", "color": "green", "bold": true},
		map[string]any{"text": "This world is currently offline.\n", "color": "red", "bold": false},
		map[string]any{"text": "Ask the host to open and share their world, then try again.", "color": "gray", "bold": false},
	}}
	data, err := json.Marshal(reason)
	if err != nil {
		return
	}
	payload := append([]byte{0}, encodeVarint(len(data))...)
	payload = append(payload, data...)
	_, _ = c.Write(framed(payload))
}
func statusPacket(status map[string]any) ([]byte, error) {
	raw, e := json.Marshal(status)
	if e != nil {
		return nil, e
	}
	p := append([]byte{0}, encodeVarint(len(raw))...)
	p = append(p, raw...)
	return framed(p), nil
}
func readHostStatus(rd *bufio.Reader) (map[string]any, error) {
	payload, e := readFrame(rd, 1024*1024)
	if e != nil {
		return nil, e
	}
	p := bytes.NewReader(payload)
	id, e := varint(p)
	if e != nil || id != 0 {
		return nil, errors.New("bad status packet")
	}
	n, e := varint(p)
	if e != nil || n < 2 || n != p.Len() {
		return nil, errors.New("bad status JSON length")
	}
	var status map[string]any
	if e = json.NewDecoder(p).Decode(&status); e != nil || status == nil {
		return nil, errors.New("bad status JSON")
	}
	return status, nil
}

// Status pings use the relay's default description while retaining the live
// host's version, player counts, icon and other status fields. Login/gameplay
// traffic for a live host remains a transparent stream.
func (r *relay) handleStatus(c net.Conn, br *bufio.Reader, h *host, handshake []byte) {
	request, e := readFrame(br, 16)
	if e != nil || !bytes.Equal(request, []byte{0}) {
		return
	}
	result := offlineStatus(h != nil)
	if h != nil {
		select {
		case h.guestSlots <- struct{}{}:
			defer func() { <-h.guestSlots }()
			stream, err := h.session.OpenStream()
			if err == nil {
				defer stream.Close()
				_ = stream.SetDeadline(time.Now().Add(5 * time.Second))
				if _, err = stream.Write(handshake); err == nil {
					_, err = stream.Write(framed(request))
				}
				if err == nil {
					if upstream, err := readHostStatus(bufio.NewReader(stream)); err == nil {
						upstream["description"] = relayDescription(defaultSecondLine, "#0080FF")
						result = upstream
					}
				}
			}
		default:
		}
	}
	response, e := statusPacket(result)
	if e != nil {
		return
	}
	if _, e = c.Write(response); e != nil {
		return
	}
	// Minecraft status clients may send a ping; echo its 8-byte payload in a pong.
	p, e := readFrame(br, 16)
	if e != nil || len(p) != 9 || p[0] != 1 {
		return
	}
	_, _ = c.Write(framed(p))
}
