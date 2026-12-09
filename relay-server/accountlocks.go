package main

// Account locks are enforced for both legacy and authenticated host registrations.
// CS account bearer tokens are accepted ONLY inside the pinned TLS control channel.
import (
	"bufio"
	"bytes"
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"time"
)

const csBase = "https://ygteavpkursyeyfthlxm.supabase.co"


type accountVerifier func(context.Context, string) (string, error)

var httpClient = &http.Client{Timeout: 8 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}

func verifyCSAccount(ctx context.Context, token string) (string, error) {
	csAnon := os.Getenv("CS_FRIENDS_ANON_KEY")
	if csAnon == "" { return "", errors.New("account service not configured") }
	if len(token) < 16 || len(token) > 1024 {
		return "", errors.New("invalid account session")
	}
	// cs_sync is the account service's existing token validation RPC. It also refreshes
	// presence; clients send another normal presence sync after the operation.
	body, _ := json.Marshal(map[string]interface{}{"p_token": token, "p_status": "online", "p_address": nil, "p_world": nil, "p_engine": "launcher", "p_since": time.Now().UnixMilli(), "p_version": nil})
	req, e := http.NewRequestWithContext(ctx, "POST", csBase+"/rest/v1/rpc/cs_sync", bytes.NewReader(body))
	if e != nil {
		return "", errors.New("account service unavailable")
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("apikey", csAnon)
	req.Header.Set("Authorization", "Bearer "+csAnon)
	res, e := httpClient.Do(req)
	if e != nil {
		return "", errors.New("account service unavailable")
	}
	defer res.Body.Close()
	if res.StatusCode != 200 {
		return "", errors.New("account session rejected or service unavailable")
	}
	var result struct {
		Me struct {
			ID string `json:"id"`
		} `json:"me"`
	}
	if json.NewDecoder(io.LimitReader(res.Body, 2<<20)).Decode(&result) != nil || result.Me.ID == "" || len(result.Me.ID) > 128 {
		return "", errors.New("account identity unavailable")
	}
	return result.Me.ID, nil
}

var labelRE = regexp.MustCompile(`^[a-z0-9]+(?:-[a-z0-9]+)*$`)

func validLockLabel(s string) bool {
	return len(s) >= 1 && len(s) <= 24 && labelRE.MatchString(s) && !reserved[s]
}

// Protected by relay.mu; a single running relay owns the file.
type lockStore struct {
	path  string
	names map[string]string
}

func openLocks(path string) (*lockStore, error) {
	l := &lockStore{path: path, names: map[string]string{}}
	data, e := os.ReadFile(path)
	if os.IsNotExist(e) {
		return l, nil
	}
	if e != nil {
		return nil, e
	}
	if len(data) > 4<<20 {
		return nil, errors.New("lock database too large")
	}
	var d struct {
		Version int               `json:"version"`
		Names   map[string]string `json:"names"`
	}
	if e = json.Unmarshal(data, &d); e != nil || d.Version != 1 || d.Names == nil {
		return nil, errors.New("invalid lock database")
	}
	accounts := map[string]bool{}
	for name, id := range d.Names {
		if !validLockLabel(name) || id == "" || len(id) > 128 || accounts[id] {
			return nil, errors.New("invalid lock entry")
		}
		accounts[id] = true
	}
	l.names = d.Names
	return l, nil
}
func (l *lockStore) ownerOf(name string) string { return l.names[name] }
func (l *lockStore) nameOf(owner string) string {
	for n, o := range l.names {
		if o == owner {
			return n
		}
	}
	return ""
}
func (l *lockStore) save(next map[string]string) error {
	b, e := json.Marshal(struct {
		Version int               `json:"version"`
		Names   map[string]string `json:"names"`
	}{1, next})
	if e != nil {
		return e
	}
	dir := filepath.Dir(l.path)
	f, e := os.CreateTemp(dir, ".relay-locks-")
	if e != nil {
		return e
	}
	tmp := f.Name()
	defer os.Remove(tmp)
	if e = f.Chmod(0600); e == nil {
		_, e = f.Write(b)
	}
	if e == nil {
		e = f.Sync()
	}
	closeErr := f.Close()
	if e == nil {
		e = closeErr
	}
	if e != nil {
		return e
	}
	if e = os.Rename(tmp, l.path); e != nil {
		return e
	}
	// Rename has committed; update memory even when directory fsync is unsupported.
	l.names = next
	if d, e := os.Open(dir); e == nil {
		_ = d.Sync()
		_ = d.Close()
	}
	return nil
}
func (r *relay) lockAction(owner, action, name string) (string, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.locks == nil {
		return "", errors.New("locking unavailable")
	}
	previous := r.locks.nameOf(owner)
	if action == "status" {
		return previous, nil
	}
	if action != "lock" && action != "unlock" {
		return "", errors.New("invalid action")
	}
	if previous != "" && r.hosts[previous] != nil && (action == "unlock" || previous != name) {
		return previous, errors.New("stop hosting before changing your lock")
	}
	if action == "lock" {
		if !validLockLabel(name) {
			return previous, errors.New("invalid subdomain")
		}
		if (r.locks.ownerOf(name) != "" && r.locks.ownerOf(name) != owner) || (r.hosts[name] != nil && r.hosts[name].owner != owner) {
			return previous, errors.New("subdomain already in use")
		}
	}
	next := make(map[string]string, len(r.locks.names)+1)
	for k, v := range r.locks.names {
		if v != owner {
			next[k] = v
		}
	}
	if action == "lock" {
		next[name] = owner
	}
	if e := r.locks.save(next); e != nil {
		return previous, errors.New("could not save lock")
	}
	if action == "lock" {
		return name, nil
	}
	return "", nil
}

type controlRequest struct {
	Token  string `json:"token"`
	Action string `json:"action"`
	Name   string `json:"name"`
}
type controlReply struct {
	OK    bool   `json:"ok"`
	Name  string `json:"name,omitempty"`
	Error string `json:"error,omitempty"`
}

func writeReply(c net.Conn, v controlReply) { b, _ := json.Marshal(v); fmt.Fprintf(c, "%s\n", b) }
func (r *relay) handleSecure(raw net.Conn) {
	c := tls.Server(raw, r.tlsConfig)
	if c.Handshake() != nil {
		return
	}
	br := bufio.NewReaderSize(c, 8192)
	line, e := readLine(br, 4096)
	if e != nil {
		return
	}
	var req controlRequest
	if json.Unmarshal([]byte(line), &req) != nil {
		writeReply(c, controlReply{Error: "invalid request"})
		return
	}
	if r.auth == nil {
		writeReply(c, controlReply{Error: "account service unavailable"})
		return
	}
	ctx, cancel := context.WithTimeout(r.ctx, 9*time.Second)
	owner, e := r.auth(ctx, req.Token)
	cancel()
	req.Token = ""
	if e != nil {
		writeReply(c, controlReply{Error: e.Error()})
		return
	}
	if req.Action == "host" {
		writeReply(c, controlReply{OK: true})
		// Account verification and Cloudflare setup have independent time budgets.
		_ = c.SetDeadline(time.Now().Add(20 * time.Second))
		r.handleHostFor(c, br, owner)
		return
	}
	name, e := r.lockAction(owner, req.Action, req.Name)
	if e != nil {
		writeReply(c, controlReply{Name: name, Error: e.Error()})
		return
	}
	writeReply(c, controlReply{OK: true, Name: name})
}
