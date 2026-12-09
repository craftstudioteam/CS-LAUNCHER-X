package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"sync"
	"time"
)

var zonePattern = regexp.MustCompile(`^[a-fA-F0-9]{32}$`)
var ownerPattern = regexp.MustCompile(`^[a-zA-Z0-9_-]{1,40}$`)

type cfRecord struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Comment string `json:"comment"`
	Type    string `json:"type"`
}
type cfResponse struct {
	Success    bool            `json:"success"`
	Result     json.RawMessage `json:"result"`
	ResultInfo struct {
		TotalPages int `json:"total_pages"`
	} `json:"result_info"`
	Errors []struct {
		Code    int    `json:"code"`
		Message string `json:"message"`
	} `json:"errors"`
}
type cloudflare struct {
	cfg    config
	client *http.Client
	base   string
	mu     sync.Mutex // serialize persistent DNS quota checks and updates
}

func newCloudflare(c config) *cloudflare {
	return &cloudflare{cfg: c, client: &http.Client{Timeout: 10 * time.Second}, base: "https://api.cloudflare.com/client/v4"}
}
func (c *cloudflare) marker() string { return "csrelay-managed:" + c.cfg.owner }
func (c *cloudflare) request(ctx context.Context, method, path string, body any) (cfResponse, error) {
	var out cfResponse
	var reader io.Reader
	if body != nil {
		b, e := json.Marshal(body)
		if e != nil {
			return out, e
		}
		reader = bytes.NewReader(b)
	}
	req, e := http.NewRequestWithContext(ctx, method, c.base+path, reader)
	if e != nil {
		return out, e
	}
	req.Header.Set("Authorization", "Bearer "+c.cfg.token)
	req.Header.Set("Content-Type", "application/json")
	res, e := c.client.Do(req)
	if e != nil {
		return out, e
	}
	defer res.Body.Close()
	e = json.NewDecoder(io.LimitReader(res.Body, 2<<20)).Decode(&out)
	if e != nil {
		return out, fmt.Errorf("Cloudflare response: %w", e)
	}
	if res.StatusCode/100 != 2 || !out.Success {
		if len(out.Errors) > 0 {
			return out, fmt.Errorf("Cloudflare API HTTP %d error %d: %s", res.StatusCode, out.Errors[0].Code, out.Errors[0].Message)
		}
		return out, fmt.Errorf("Cloudflare API HTTP %d", res.StatusCode)
	}
	return out, nil
}
func (c *cloudflare) path() string { return "/zones/" + c.cfg.zone + "/dns_records" }
func (c *cloudflare) list(ctx context.Context, name string) ([]cfRecord, error) {
	var all []cfRecord
	for page := 1; page <= 100; page++ {
		q := url.Values{"type": {"SRV"}, "per_page": {"100"}, "page": {fmt.Sprint(page)}}
		if name != "" {
			q.Set("name", name)
		}
		result, e := c.request(ctx, "GET", c.path()+"?"+q.Encode(), nil)
		if e != nil {
			return nil, e
		}
		var entries []cfRecord
		if e = json.Unmarshal(result.Result, &entries); e != nil {
			return nil, e
		}
		all = append(all, entries...)
		if result.ResultInfo.TotalPages <= page {
			return all, nil
		}
	}
	return nil, errors.New("Cloudflare record list exceeds 100 pages")
}
func (c *cloudflare) name(slug string) string { return "_minecraft._tcp." + slug + "." + c.cfg.domain }
func (c *cloudflare) remove(ctx context.Context, id string) error {
	if !regexp.MustCompile(`^[a-fA-F0-9]{32}$`).MatchString(id) {
		return errors.New("invalid DNS record id")
	}
	_, e := c.request(ctx, "DELETE", c.path()+"/"+id, nil)
	return e
}
func (c *cloudflare) Create(ctx context.Context, slug string) error {
	if c.cfg.keepSRV {
		return c.createPersistent(ctx, slug)
	}
	name := c.name(slug)
	records, e := c.list(ctx, name)
	if e != nil {
		return e
	}
	for _, rec := range records {
		if !strings.EqualFold(rec.Name, name) {
			continue
		}
		if rec.Comment != c.marker() {
			return errors.New("an unmanaged SRV record already exists for this name")
		}
		if e = c.remove(ctx, rec.ID); e != nil {
			return e
		}
	}
	body := map[string]any{"type": "SRV", "name": name, "ttl": 60, "comment": c.marker(), "data": map[string]any{"priority": 0, "weight": 0, "port": c.cfg.port, "target": slug + "." + c.cfg.relayHost}}
	_, e = c.request(ctx, "POST", c.path(), body)
	return e
}
func (c *cloudflare) Delete(ctx context.Context, slug string) error {
	name := c.name(slug)
	records, e := c.list(ctx, name)
	if e != nil {
		return e
	}
	for _, rec := range records {
		if strings.EqualFold(rec.Name, name) && rec.Comment == c.marker() {
			if e = c.remove(ctx, rec.ID); e != nil {
				return e
			}
		}
	}
	return nil
}
func (c *cloudflare) Cleanup(ctx context.Context) error {
	records, e := c.list(ctx, "")
	if e != nil {
		return e
	}
	suffix := "." + c.cfg.domain
	for _, rec := range records {
		if rec.Comment == c.marker() && strings.HasPrefix(strings.ToLower(rec.Name), "_minecraft._tcp.") && strings.HasSuffix(strings.ToLower(rec.Name), suffix) {
			if e = c.remove(ctx, rec.ID); e != nil {
				return e
			}
		}
	}
	return nil
}

// Retain offline routes only for successfully registered names, with a fixed
// limit so unauthenticated registration cannot grow the zone without bound.
// This doesn't establish ownership of a player name; names remain claimable.
func (c *cloudflare) createPersistent(ctx context.Context, slug string) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	const maxPersistentRecords = 200
	name := c.name(slug)
	records, err := c.list(ctx, "")
	if err != nil {
		return err
	}
	count := 0
	var found string
	for _, rec := range records {
		if rec.Comment == c.marker() && strings.HasPrefix(strings.ToLower(rec.Name), "_minecraft._tcp.") && strings.HasSuffix(strings.ToLower(rec.Name), "."+c.cfg.domain) {
			count++
		}
		if strings.EqualFold(rec.Name, name) {
			if rec.Comment != c.marker() {
				return errors.New("an unmanaged SRV record already exists for this name")
			}
			if found != "" {
				return errors.New("duplicate managed SRV records require operator repair")
			}
			if !zonePattern.MatchString(rec.ID) {
				return errors.New("invalid DNS record id")
			}
			found = rec.ID
		}
	}
	body := map[string]any{"type": "SRV", "name": name, "ttl": 60, "comment": c.marker(), "data": map[string]any{"priority": 0, "weight": 0, "port": c.cfg.port, "target": slug + "." + c.cfg.relayHost}}
	if found != "" {
		_, err = c.request(ctx, "PATCH", c.path()+"/"+found, body)
		return err
	}
	if count >= maxPersistentRecords {
		return errors.New("persistent DNS route limit reached; contact the administrator")
	}
	_, err = c.request(ctx, "POST", c.path(), body)
	return err
}
