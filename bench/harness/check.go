package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"
)

type reply struct {
	status int
	header http.Header
	body   []byte
}

func call(method, url, body string) (reply, error) {
	var reader io.Reader
	if body != "" {
		reader = bytes.NewBufferString(body)
	}
	req, err := http.NewRequest(method, url, reader)
	if err != nil {
		return reply{}, err
	}
	req.Header.Set("Accept", "application/json")
	if body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	client := &http.Client{Timeout: 10 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		return reply{}, err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(resp.Body)
	if err != nil {
		return reply{}, err
	}
	return reply{status: resp.StatusCode, header: resp.Header, body: raw}, nil
}

func (r reply) object() map[string]any {
	var v map[string]any
	json.Unmarshal(r.body, &v)
	return v
}

// number reads a JSON number, or a numeric string, as a float.
func number(v any) (float64, bool) {
	switch n := v.(type) {
	case float64:
		return n, true
	case string:
		var f float64
		if _, err := fmt.Sscanf(n, "%g", &f); err == nil {
			return f, true
		}
	}
	return 0, false
}

func is(v any, want float64) bool {
	n, ok := number(v)
	return ok && n == want
}

// conform checks that an app answers all six endpoints as the contract says, so that the
// numbers compare like with like. It runs against a freshly reset database.
func conform(base string) []string {
	var failures []string
	fail := func(format string, args ...any) {
		failures = append(failures, fmt.Sprintf(format, args...))
	}
	get := func(path string) reply {
		r, err := call("GET", base+path, "")
		if err != nil {
			fail("GET %s: %v", path, err)
		}
		if r.header.Get("Set-Cookie") != "" {
			fail("GET %s set a cookie", path)
		}
		return r
	}

	if r := get("/api/text"); r.status != 200 || string(r.body) != "Hello World" ||
		!strings.HasPrefix(r.header.Get("Content-Type"), "text/plain") {
		fail("/api/text: %d %q %q", r.status, r.header.Get("Content-Type"), clip(r.body))
	}
	if r := get("/api/json"); r.status != 200 || r.object()["message"] != "Hello World" {
		fail("/api/json: %d %s", r.status, clip(r.body))
	}
	if r := get("/api/echo/ada/42"); r.status != 200 || string(r.body) != "name=ada number=42" {
		fail("/api/echo/ada/42: %d %s", r.status, clip(r.body))
	}
	if r := get("/api/echo/ada/x"); r.status != 404 {
		fail("/api/echo/ada/x: %d, want 404", r.status)
	}

	post := get("/api/posts/7")
	p := post.object()
	if post.status != 200 || !is(p["id"], 7) || !is(p["user_id"], 8) || p["title"] != "Post number 7" ||
		p["published_at"] == nil || p["body"] == nil || p["created_at"] == nil || p["updated_at"] == nil {
		fail("/api/posts/7: %d %s", post.status, clip(post.body))
	}
	if _, present := p["last_commented_at"]; !present || p["last_commented_at"] != nil {
		fail("/api/posts/7: last_commented_at should be present and null before any comment")
	}
	if r := get("/api/posts/999999"); r.status != 404 || r.object()["message"] == nil {
		fail("/api/posts/999999: %d %s, want 404 with a message", r.status, clip(r.body))
	}

	page := get("/api/posts?page=2")
	envelope := page.object()
	meta := envelope
	if nested, ok := envelope["meta"].(map[string]any); ok {
		meta = nested
	}
	rows, _ := envelope["data"].([]any)
	if page.status != 200 || len(rows) != 15 || !is(meta["total"], 900) || !is(meta["last_page"], 60) ||
		!is(meta["current_page"], 2) || !is(meta["per_page"], 15) {
		fail("/api/posts?page=2: %d, %d rows, %s", page.status, len(rows), clip(page.body))
	} else {
		first, _ := rows[0].(map[string]any)
		user, _ := first["user"].(map[string]any)
		if !is(first["id"], 885) || !is(user["id"], 86) || !is(first["comments_count"], 5) {
			fail("/api/posts?page=2: first row should be post 885 by user 86 with 5 comments: %s", clip(page.body))
		}
	}

	created, err := call("POST", base+"/api/posts/7/comments", `{"body":"hi","user_id":3}`)
	c := created.object()
	if err != nil || created.status != 201 || !is(c["post_id"], 7) || !is(c["user_id"], 3) ||
		c["body"] != "hi" || c["id"] == nil {
		fail("POST comment: %v %d %s", err, created.status, clip(created.body))
	}
	if created.header.Get("Set-Cookie") != "" {
		fail("POST comment set a cookie")
	}
	if after := get("/api/posts/7").object(); after["last_commented_at"] == nil {
		fail("POST comment did not stamp the post's last_commented_at")
	}
	invalid, err := call("POST", base+"/api/posts/7/comments", `{"user_id":999999}`)
	errs, _ := invalid.object()["errors"].(map[string]any)
	if err != nil || invalid.status != 422 || errs["body"] == nil || errs["user_id"] == nil {
		fail("POST invalid comment: %v %d %s, want 422 with errors for body and user_id", err, invalid.status, clip(invalid.body))
	}
	return failures
}

func clip(b []byte) string {
	if len(b) > 300 {
		return string(b[:300]) + "…"
	}
	return string(b)
}
