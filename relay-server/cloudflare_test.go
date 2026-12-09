package main

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestCloudflareCreateDeleteAndSafeCleanup(t *testing.T) {
	var records []cfRecord
	var created map[string]any
	deleted := []string{}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer test-secret" {
			t.Error("auth header missing")
		}
		w.Header().Set("Content-Type", "application/json")
		switch r.Method {
		case "GET":
			filtered := []cfRecord{}
			for _, v := range records {
				if r.URL.Query().Get("name") == "" || r.URL.Query().Get("name") == v.Name {
					filtered = append(filtered, v)
				}
			}
			json.NewEncoder(w).Encode(map[string]any{"success": true, "result": filtered, "result_info": map[string]int{"total_pages": 1}})
		case "POST":
			json.NewDecoder(r.Body).Decode(&created)
			records = append(records, cfRecord{ID: strings.Repeat("a", 32), Name: created["name"].(string), Comment: created["comment"].(string), Type: "SRV"})
			fmt.Fprint(w, `{"success":true,"result":{}}`)
		case "DELETE":
			id := r.URL.Path[strings.LastIndex(r.URL.Path, "/")+1:]
			deleted = append(deleted, id)
			out := records[:0]
			for _, v := range records {
				if v.ID != id {
					out = append(out, v)
				}
			}
			records = out
			fmt.Fprint(w, `{"success":true,"result":{}}`)
		}
	}))
	defer server.Close()
	cfg := testConfig()
	cfg.token = "test-secret"
	cfg.zone = strings.Repeat("1", 32)
	cf := newCloudflare(cfg)
	cf.base = server.URL
	ctx := context.Background()
	if e := cf.Create(ctx, "rohit-45"); e != nil {
		t.Fatal(e)
	}
	if created["name"] != "_minecraft._tcp.rohit-45.cscloud.cyou" || created["comment"] != "csrelay-managed:test" {
		t.Fatalf("wrong record: %#v", created)
	}
	data := created["data"].(map[string]any)
	if data["target"] != "rohit-45.relay.cscloud.cyou" || data["port"] != float64(25565) {
		t.Fatalf("bad data: %#v", data)
	}
	records = append(records, cfRecord{ID: strings.Repeat("b", 32), Name: "_minecraft._tcp.other.cscloud.cyou", Comment: "not-owned", Type: "SRV"})
	if e := cf.Delete(ctx, "rohit-45"); e != nil {
		t.Fatal(e)
	}
	if len(deleted) != 1 || deleted[0] != strings.Repeat("a", 32) {
		t.Fatal(deleted)
	}
	if e := cf.Create(ctx, "other"); e == nil {
		t.Fatal("overwrote unmanaged record")
	}
	if len(deleted) != 1 {
		t.Fatal("deleted unrelated record")
	}
	records = append(records, cfRecord{ID: strings.Repeat("c", 32), Name: "_minecraft._tcp.stale.cscloud.cyou", Comment: cf.marker(), Type: "SRV"})
	if e := cf.Cleanup(ctx); e != nil {
		t.Fatal(e)
	}
	if len(records) != 1 || records[0].Comment != "not-owned" {
		t.Fatalf("cleanup damaged unrelated records: %#v", records)
	}
}

func TestPersistentDNSKeepsRecordsAndRejectsForeign(t *testing.T) {
	var records []cfRecord
	var last map[string]any
	calls := map[string]int{}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls[r.Method]++
		switch r.Method {
		case "GET":
			json.NewEncoder(w).Encode(map[string]any{"success": true, "result": records, "result_info": map[string]int{"total_pages": 1}})
		case "POST":
			if err := json.NewDecoder(r.Body).Decode(&last); err != nil {
				t.Error(err)
			}
			records = append(records, cfRecord{ID: strings.Repeat("a", 32), Name: last["name"].(string), Comment: last["comment"].(string)})
			fmt.Fprint(w, `{"success":true,"result":{}}`)
		case "PATCH":
			if err := json.NewDecoder(r.Body).Decode(&last); err != nil {
				t.Error(err)
			}
			fmt.Fprint(w, `{"success":true,"result":{}}`)
		default:
			t.Errorf("unexpected method %s", r.Method)
		}
	}))
	defer server.Close()
	cfg := testConfig()
	cfg.zone = strings.Repeat("1", 32)
	cfg.token = "test"
	cfg.keepSRV = true
	cfg.port = 19100
	c := newCloudflare(cfg)
	c.base = server.URL
	if err := c.Create(context.Background(), "alex"); err != nil {
		t.Fatal(err)
	}
	if err := c.Create(context.Background(), "alex"); err != nil {
		t.Fatal(err)
	}
	if calls["POST"] != 1 || calls["PATCH"] != 1 || calls["DELETE"] != 0 {
		t.Fatalf("unexpected calls: %v", calls)
	}
	data := last["data"].(map[string]any)
	if data["port"] != float64(19100) {
		t.Fatalf("port: %#v", data)
	}
	records = append(records, cfRecord{ID: strings.Repeat("b", 32), Name: c.name("other"), Comment: "somebody-else"})
	if err := c.Create(context.Background(), "other"); err == nil {
		t.Fatal("accepted foreign record")
	}
	if calls["DELETE"] != 0 {
		t.Fatal("deleted records")
	}
}
func TestPersistentDNSHasQuota(t *testing.T) {
	cfg := testConfig()
	cfg.keepSRV = true
	cfg.zone = strings.Repeat("1", 32)
	cfg.token = "test"
	c := newCloudflare(cfg)
	records := []cfRecord{}
	for i := 0; i < 200; i++ {
		records = append(records, cfRecord{ID: fmt.Sprintf("%032x", i+1), Name: c.name(fmt.Sprintf("host-%d", i)), Comment: c.marker()})
	}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != "GET" {
			t.Errorf("unexpected write %s", r.Method)
		}
		json.NewEncoder(w).Encode(map[string]any{"success": true, "result": records, "result_info": map[string]int{"total_pages": 1}})
	}))
	defer server.Close()
	c.base = server.URL
	if err := c.Create(context.Background(), "newhost"); err == nil {
		t.Fatal("accepted record over quota")
	}
}

type persistentTestDNS struct{ deletes chan string }

func (d *persistentTestDNS) Create(context.Context, string) error     { return nil }
func (d *persistentTestDNS) Delete(_ context.Context, s string) error { d.deletes <- s; return nil }
func (d *persistentTestDNS) Cleanup(context.Context) error            { return nil }
func TestPersistentDNSHostDisconnectKeepsRoute(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	cfg := testConfig()
	cfg.keepSRV = true
	d := &persistentTestDNS{deletes: make(chan string, 1)}
	r := newRelay(ctx, cfg, d)
	ln, e := net.Listen("tcp", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	go func() { <-ctx.Done(); ln.Close(); r.closeHosts() }()
	done := make(chan struct{})
	go func() { defer close(done); r.serve(ln) }()
	t.Cleanup(func() { cancel(); ln.Close(); <-done; r.closeHosts(); r.wg.Wait() })
	c, s := connectHost(t, ln.Addr().String(), "HOST Alex\n", "OK alex.cscloud.cyou\n")
	s.Close()
	c.Close()
	until := time.Now().Add(3 * time.Second)
	for time.Now().Before(until) {
		r.mu.Lock()
		_, ok := r.hosts["alex"]
		r.mu.Unlock()
		if !ok {
			select {
			case n := <-d.deletes:
				t.Fatalf("deleted %s", n)
			default:
				return
			}
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatal("host did not release")
}
