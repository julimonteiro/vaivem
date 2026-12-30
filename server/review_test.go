package main

import (
	"bufio"
	"net"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"
)

// An interrupted transfer must never look like a request that can never work.
func TestInterruptedBodiesAreRetryable(t *testing.T) {
	e := newEnv(t)
	e.create(id1, "a", 6)
	for _, c := range [][3]string{{"PUT", "/v1/uploads/" + id1 + "?offset=0", "abc"}, {"POST", "/v1/text", `{"id":"0`}} {
		r := httptest.NewRequest(c[0], c[1], &broken{data: c[2]})
		r.Header.Set("Authorization", "Bearer "+e.key)
		w := httptest.NewRecorder()
		e.pub.ServeHTTP(w, r)
		if w.Code != 408 {
			t.Error(c[1], w.Code)
		}
	}
}

func dial(t *testing.T, srv *httptest.Server, request string) (net.Conn, *bufio.Reader) {
	c, err := net.Dial("tcp", srv.Listener.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	c.Write([]byte(request))
	c.SetReadDeadline(time.Now().Add(3 * time.Second))
	return c, bufio.NewReader(c)
}

func TestStalledStrangersAreCutOff(t *testing.T) {
	defer func(d time.Duration) { strangerTimeout = d }(strangerTimeout)
	strangerTimeout = 200 * time.Millisecond
	e := newEnv(t)
	srv := httptest.NewServer(e.pub)
	defer srv.Close()
	for _, path := range []string{"/v1/text", "/nope"} {
		c, r := dial(t, srv, "POST "+path+" HTTP/1.1\r\nHost: x\r\nContent-Length: 100000\r\n\r\nabc")
		for {
			if _, err := r.ReadString('\n'); err != nil {
				if ne, ok := err.(net.Error); ok && ne.Timeout() {
					t.Error("still open:", path)
				}
				break
			}
		}
		c.Close()
	}
}

func TestLongPollOutlivesStrangerTimeout(t *testing.T) {
	defer func(d time.Duration) { strangerTimeout = d }(strangerTimeout)
	strangerTimeout = 100 * time.Millisecond
	e := newEnv(t)
	srv := httptest.NewServer(e.pub)
	defer srv.Close()
	go func() {
		time.Sleep(400 * time.Millisecond)
		e.a("POST", "/admin/send/text", `{"text":"tarde"}`)
	}()
	c, r := dial(t, srv, "GET /v1/outbox?wait=2 HTTP/1.1\r\nHost: x\r\nConnection: close\r\nAuthorization: Bearer "+e.key+"\r\n\r\n")
	defer c.Close()
	var all strings.Builder
	for {
		line, err := r.ReadString('\n')
		all.WriteString(line)
		if err != nil {
			break
		}
	}
	if !strings.Contains(all.String(), "tarde") {
		t.Fatal(all.String())
	}
}

func TestRevokedDeviceGetsNothingFromOpenPoll(t *testing.T) {
	e := newEnv(t)
	go func() {
		time.Sleep(100 * time.Millisecond)
		e.a("DELETE", "/admin/device", "")
		e.a("POST", "/admin/send/text", `{"text":"segredo"}`)
	}()
	w := e.p("GET", "/v1/outbox?wait=5", "")
	if w.Code != 401 || strings.Contains(w.Body.String(), "segredo") {
		t.Fatal(w.Code, w.Body)
	}
}

func TestFailureShowsUpAgainInHistory(t *testing.T) {
	e := newEnv(t)
	p, id := e.send(t, "x")
	last := e.s.Store.After(0)[0].Seq
	os.Remove(p)
	e.p("GET", "/v1/outbox/"+id+"/content", "")
	got := e.s.Store.After(last)
	if len(got) != 1 || got[0].ID != id || got[0].State != "failed" {
		t.Fatal(got)
	}
}

func TestUnreadableSourceIsRetried(t *testing.T) {
	e := newEnv(t)
	p, id := e.send(t, "x")
	os.Chmod(p, 0)
	if w := e.p("GET", "/v1/outbox/"+id+"/content", ""); w.Code != 503 {
		t.Fatal(w.Code)
	}
	if it, _ := e.s.Store.Get("out", id); it.State != "pending" {
		t.Fatal(it.State)
	}
}

func TestConcurrentSameNameNeverOverwrites(t *testing.T) {
	e := newEnv(t)
	var wg sync.WaitGroup
	for i := range 200 {
		id := strings.Repeat("0", 29) + strconv.Itoa(100+i)
		e.create(id, "same", 1)
		wg.Add(1)
		go func() { defer wg.Done(); e.put(id, 0, "x") }()
	}
	wg.Wait()
	if n, _ := os.ReadDir(e.s.Inbox); len(n) != 200 {
		t.Fatal("files kept:", len(n))
	}
}

func TestNoHiddenNames(t *testing.T) {
	for _, in := range []string{". .zshrc", "..  ..", " . . .x"} {
		if got := SafeName(in); strings.HasPrefix(got, ".") {
			t.Errorf("SafeName(%q) = %q", in, got)
		}
	}
}

func TestCorruptStateIsSetAside(t *testing.T) {
	d := t.TempDir()
	os.WriteFile(filepath.Join(d, "state.json"), nil, 0o600)
	s, err := OpenStore(d)
	if err != nil || len(s.After(0)) != 0 {
		t.Fatal(err)
	}
	if _, err := os.Stat(filepath.Join(d, "state.json.corrupt")); err != nil {
		t.Fatal("not kept", err)
	}
}

func TestConnectionsAreBounded(t *testing.T) {
	raw, _ := net.Listen("tcp", "127.0.0.1:0")
	l := limit(raw, 1)
	defer l.Close()
	got := make(chan net.Conn, 2)
	go func() {
		for range 2 {
			c, _ := l.Accept()
			got <- c
		}
	}()
	net.Dial("tcp", raw.Addr().String())
	net.Dial("tcp", raw.Addr().String())
	first := <-got
	select {
	case <-got:
		t.Fatal("second accepted while the first was open")
	case <-time.After(100 * time.Millisecond):
	}
	first.Close()
	select {
	case <-got:
	case <-time.After(time.Second):
		t.Fatal("slot not freed")
	}
}
