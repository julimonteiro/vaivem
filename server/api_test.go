package main

import (
	"bytes"
	"cmp"
	"context"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

const id1 = "0123456789abcdef0123456789abcdef"
const id2 = "fedcba9876543210fedcba9876543210"

type env struct {
	s     *Server
	pub   http.Handler
	admin http.Handler
	key   string
	free  uint64
}

func newEnv(t *testing.T) *env {
	d := t.TempDir()
	st, _ := OpenStore(d)
	a, _ := NewAuth(d, time.Now)
	e := &env{free: 200 << 30}
	e.s = &Server{Store: st, Auth: a, Data: d, Inbox: filepath.Join(d, "inbox"),
		FreeBytes: func(string) (uint64, error) { return e.free, nil }}
	e.pub, e.admin = e.s.Public(), e.s.Admin("adm")
	c, _ := a.NewCode()
	e.key, _ = a.Pair(c)
	return e
}

func call(h http.Handler, key, method, url string, body []byte, hdr ...string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(method, url, bytes.NewReader(body))
	if key != "" {
		r.Header.Set("Authorization", "Bearer "+key)
	}
	for i := 0; i+1 < len(hdr); i += 2 {
		r.Header.Set(hdr[i], hdr[i+1])
	}
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	return w
}

func (e *env) p(method, url, body string) *httptest.ResponseRecorder {
	return call(e.pub, e.key, method, url, []byte(body))
}

func (e *env) create(id, name string, size int) *httptest.ResponseRecorder {
	return e.p("POST", "/v1/uploads", `{"id":"`+id+`","name":"`+name+`","size":`+strconv.Itoa(size)+`}`)
}

func (e *env) put(id string, off int, body string) *httptest.ResponseRecorder {
	return e.p("PUT", "/v1/uploads/"+id+"?offset="+strconv.Itoa(off), body)
}

func (e *env) inboxFile(t *testing.T, name string) string {
	b, err := os.ReadFile(filepath.Join(e.s.Inbox, name))
	if err != nil {
		t.Fatal(err)
	}
	return string(b)
}

func TestUploadInTwoChunks(t *testing.T) {
	e := newEnv(t)
	e.create(id1, "../x.txt", 6)
	e.put(id1, 0, "abc")
	w := e.put(id1, 3, "def")
	if w.Code != 200 || !strings.Contains(w.Body.String(), `"done":true`) {
		t.Fatal(w.Code, w.Body)
	}
	if e.inboxFile(t, "x.txt") != "abcdef" || len(e.s.Store.After(0)) != 1 {
		t.Fatal("wrong result")
	}
}

type broken struct {
	sent bool
	data string // defaults to "abc"
}

func (b *broken) Read(p []byte) (int, error) {
	if !b.sent {
		b.sent = true
		return copy(p, cmp.Or(b.data, "abc")), nil
	}
	return 0, io.ErrUnexpectedEOF
}

func TestResumeAfterTruncatedChunk(t *testing.T) {
	e := newEnv(t)
	e.create(id1, "a", 6)
	r := httptest.NewRequest("PUT", "/v1/uploads/"+id1+"?offset=0", &broken{})
	r.Header.Set("Authorization", "Bearer "+e.key)
	e.pub.ServeHTTP(httptest.NewRecorder(), r)
	if w := e.create(id1, "a", 6); !strings.Contains(w.Body.String(), `"offset":3`) {
		t.Fatal(w.Body)
	}
	e.put(id1, 3, "def")
	if e.inboxFile(t, "a") != "abcdef" {
		t.Fatal("corrupt")
	}
}

func TestWrongOffset409(t *testing.T) {
	e := newEnv(t)
	e.create(id1, "a", 6)
	e.put(id1, 0, "abc")
	w := e.put(id1, 0, "abc")
	if w.Code != 409 || !strings.Contains(w.Body.String(), `"offset":3`) {
		t.Fatal(w.Code, w.Body)
	}
}

func TestRepeatAfterDoneIsHarmless(t *testing.T) {
	e := newEnv(t)
	e.create(id1, "a", 3)
	e.put(id1, 0, "abc")
	if w := e.create(id1, "a", 3); !strings.Contains(w.Body.String(), `"done":true`) {
		t.Fatal(w.Body)
	}
	if w := e.put(id1, 0, "abc"); w.Code != 200 {
		t.Fatal(w.Code)
	}
	if ents, _ := os.ReadDir(e.s.Inbox); len(ents) != 1 {
		t.Fatal("duplicated")
	}
}

func TestEmptyFile(t *testing.T) {
	e := newEnv(t)
	if w := e.create(id1, "vazio", 0); !strings.Contains(w.Body.String(), `"done":true`) {
		t.Fatal(w.Body)
	}
	e.inboxFile(t, "vazio")
}

func TestOverrunRejected(t *testing.T) {
	e := newEnv(t)
	e.create(id1, "a", 2)
	if w := e.put(id1, 0, "abc"); w.Code != 400 {
		t.Fatal(w.Code)
	}
}

func TestBadID400(t *testing.T) {
	e := newEnv(t)
	if w := e.create("../../etc", "a", 1); w.Code != 400 {
		t.Fatal(w.Code)
	}
}

func TestHugeDeclaredSizeAccepted(t *testing.T) {
	e := newEnv(t)
	if w := e.create(id1, "a", 100<<30); w.Code != 200 {
		t.Fatal(w.Code)
	}
}

func TestNoSpace507KeepsPartial(t *testing.T) {
	e := newEnv(t)
	e.create(id1, "a", 6)
	e.put(id1, 0, "abc")
	e.free = 1 << 30
	if w := e.put(id1, 3, "def"); w.Code != 507 {
		t.Fatal(w.Code)
	}
	if w := e.create(id1, "a", 6); w.Code != 507 {
		t.Fatal(w.Code)
	}
	e.free = 200 << 30
	if w := e.create(id1, "a", 6); !strings.Contains(w.Body.String(), `"offset":3`) {
		t.Fatal(w.Body)
	}
}

func TestTextOncePerID(t *testing.T) {
	e := newEnv(t)
	for range 2 {
		if w := e.p("POST", "/v1/text", `{"id":"`+id1+`","text":"oi"}`); w.Code != 204 {
			t.Fatal(w.Code)
		}
	}
	if len(e.s.Store.After(0)) != 1 {
		t.Fatal("duplicated")
	}
}

func TestTextOver1MiB413(t *testing.T) {
	e := newEnv(t)
	w := e.p("POST", "/v1/text", `{"id":"`+id1+`","text":"`+strings.Repeat("a", 1<<20+1)+`"}`)
	if w.Code != 413 {
		t.Fatal(w.Code)
	}
}

func TestPairRoute(t *testing.T) {
	e := newEnv(t)
	if w := call(e.pub, "", "POST", "/v1/pair", []byte(`{"code":"x"}`)); w.Code != 403 {
		t.Fatal(w.Code)
	}
	c, _ := e.s.Auth.NewCode()
	w := call(e.pub, "", "POST", "/v1/pair", []byte(`{"code":"`+strings.ToLower(c)+`"}`))
	if w.Code != 200 || !strings.Contains(w.Body.String(), `"key"`) {
		t.Fatal(w.Code)
	}
}

func (e *env) a(method, url, body string) *httptest.ResponseRecorder {
	return call(e.admin, "adm", method, url, []byte(body))
}

// send queues a file for the phone and returns its path and item id.
func (e *env) send(t *testing.T, content string) (string, string) {
	p := filepath.Join(t.TempDir(), "doc.txt")
	os.WriteFile(p, []byte(content), 0o600)
	b, _ := json.Marshal(map[string]string{"path": p})
	if w := e.a("POST", "/admin/send/file", string(b)); w.Code != 200 {
		t.Fatal(w.Code, w.Body)
	}
	pend := e.s.Store.Pending("out")
	return p, pend[len(pend)-1].ID
}

func TestSendFileThenDownloadAndAck(t *testing.T) {
	e := newEnv(t)
	_, id := e.send(t, "conteudo")
	w := e.p("GET", "/v1/outbox", "")
	if !strings.Contains(w.Body.String(), `"name":"doc.txt"`) || strings.Contains(w.Body.String(), `"path":"/`) {
		t.Fatal(w.Body)
	}
	if w = e.p("GET", "/v1/outbox/"+id+"/content", ""); w.Body.String() != "conteudo" {
		t.Fatal(w.Code, w.Body)
	}
	e.p("POST", "/v1/outbox/"+id+"/ack", "")
	if w = e.p("GET", "/v1/outbox", ""); strings.TrimSpace(w.Body.String()) != "[]" {
		t.Fatal(w.Body)
	}
}

func TestRangeResume(t *testing.T) {
	e := newEnv(t)
	_, id := e.send(t, "abcdef")
	w := call(e.pub, e.key, "GET", "/v1/outbox/"+id+"/content", nil, "Range", "bytes=3-")
	if w.Code != 206 || w.Body.String() != "def" {
		t.Fatal(w.Code, w.Body)
	}
}

func TestLongPollWakes(t *testing.T) {
	e := newEnv(t)
	go func() {
		time.Sleep(100 * time.Millisecond)
		e.a("POST", "/admin/send/text", `{"text":"oi"}`)
	}()
	start := time.Now()
	w := e.p("GET", "/v1/outbox?wait=30", "")
	if !strings.Contains(w.Body.String(), `"text":"oi"`) || time.Since(start) > time.Second {
		t.Fatal(w.Body, time.Since(start))
	}
}

func TestDeletedSourceGives410AndMarksFailed(t *testing.T) {
	e := newEnv(t)
	p, id := e.send(t, "x")
	_, other := e.send(t, "y")
	os.Remove(p)
	if w := e.p("GET", "/v1/outbox/"+id+"/content", ""); w.Code != 410 {
		t.Fatal(w.Code)
	}
	if it, _ := e.s.Store.Get("out", id); it.State != "failed" {
		t.Fatal(it.State)
	}
	if w := e.p("GET", "/v1/outbox", ""); !strings.Contains(w.Body.String(), other) || strings.Contains(w.Body.String(), id) {
		t.Fatal(w.Body)
	}
}

func TestChangedSourceGives410(t *testing.T) {
	e := newEnv(t)
	p, id := e.send(t, "x")
	os.WriteFile(p, []byte("mudou"), 0o600)
	if w := e.p("GET", "/v1/outbox/"+id+"/content", ""); w.Code != 410 {
		t.Fatal(w.Code)
	}
}

func TestSendFolderRejected(t *testing.T) {
	e := newEnv(t)
	if w := e.a("POST", "/admin/send/file", `{"path":"`+t.TempDir()+`"}`); w.Code != 400 {
		t.Fatal(w.Code)
	}
}

func TestContentOnlyForQueuedIDs(t *testing.T) {
	e := newEnv(t)
	e.create(id2, "a", 0) // an incoming item must not be downloadable
	if w := e.p("GET", "/v1/outbox/"+id2+"/content", ""); w.Code != 404 {
		t.Fatal(w.Code)
	}
}

func TestEverythingNeedsAKey(t *testing.T) {
	e := newEnv(t)
	for _, u := range []string{"/v1/outbox", "/v1/uploads", "/v1/text", "/admin/status"} {
		if w := call(e.pub, "", "POST", u, nil); w.Code == 200 || w.Code == 204 {
			t.Fatal(u, w.Code)
		}
	}
	if w := call(e.admin, e.key, "GET", "/admin/status", nil); w.Code != 401 {
		t.Fatal("device key opens admin", w.Code)
	}
	if w := e.p("GET", "/admin/status", ""); w.Code != 404 {
		t.Fatal("admin reachable from public", w.Code)
	}
}

func TestAdminPairStatusHistoryRevoke(t *testing.T) {
	e := newEnv(t)
	if w := e.a("POST", "/admin/pair", ""); !strings.Contains(w.Body.String(), `"code"`) {
		t.Fatal(w.Body)
	}
	e.a("POST", "/admin/send/text", `{"text":"oi"}`)
	if w := e.a("GET", "/admin/status", ""); !strings.Contains(w.Body.String(), `"paired":true`) || !strings.Contains(w.Body.String(), `"pending":1`) {
		t.Fatal(w.Body)
	}
	if w := e.a("GET", "/admin/history?after=0", ""); !strings.Contains(w.Body.String(), `"text":"oi"`) {
		t.Fatal(w.Body)
	}
	e.a("DELETE", "/admin/device", "")
	if w := e.p("GET", "/v1/outbox", ""); w.Code != 401 {
		t.Fatal(w.Code)
	}
}

func TestRefusesWildcardAddress(t *testing.T) {
	for _, a := range []string{"0.0.0.0:8788", ":8788", "[::]:8788"} {
		if checkAddr(a) == nil {
			t.Fatal("accepted", a)
		}
	}
	if checkAddr("192.168.64.1:8788") != nil {
		t.Fatal("rejected bridge")
	}
}

func TestListenRetriesUntilFree(t *testing.T) {
	busy, _ := net.Listen("tcp", "127.0.0.1:0")
	addr := busy.Addr().String()
	got := make(chan net.Listener, 1)
	go func() {
		l, _ := listenRetry(context.Background(), addr, 20*time.Millisecond)
		got <- l
	}()
	select {
	case <-got:
		t.Fatal("listened on a busy address")
	case <-time.After(80 * time.Millisecond):
	}
	busy.Close()
	select {
	case l := <-got:
		l.Close()
	case <-time.After(time.Second):
		t.Fatal("never listened")
	}
}
