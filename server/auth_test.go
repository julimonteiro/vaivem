package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func newAuth(t *testing.T) (*Auth, *time.Time, string) {
	now := time.Now()
	d := t.TempDir()
	a, err := NewAuth(d, func() time.Time { return now })
	if err != nil {
		t.Fatal(err)
	}
	return a, &now, d
}

func TestPairOnce(t *testing.T) {
	a, _, _ := newAuth(t)
	c, _ := a.NewCode()
	k, ok := a.Pair(c)
	if !ok || !a.Check(k) || !a.Paired() {
		t.Fatal("pair failed")
	}
	if _, ok := a.Pair(c); ok {
		t.Fatal("code reused")
	}
}

func TestCodeExpires(t *testing.T) {
	a, now, _ := newAuth(t)
	c, _ := a.NewCode()
	*now = now.Add(5*time.Minute + time.Second)
	if _, ok := a.Pair(c); ok {
		t.Fatal("expired code accepted")
	}
}

func TestCodeBurnsAfterFiveWrong(t *testing.T) {
	a, _, _ := newAuth(t)
	c, _ := a.NewCode()
	for range 5 {
		a.Pair("nope")
	}
	if _, ok := a.Pair(c); ok {
		t.Fatal("burned code accepted")
	}
}

func TestNoPairWithoutCode(t *testing.T) {
	a, _, _ := newAuth(t)
	if _, ok := a.Pair(""); ok {
		t.Fatal("paired without code")
	}
	if a.Check("") {
		t.Fatal("empty key accepted")
	}
}

func TestKeyNotStoredInClearAndSurvives(t *testing.T) {
	a, _, d := newAuth(t)
	c, _ := a.NewCode()
	k, _ := a.Pair(c)
	b, _ := os.ReadFile(filepath.Join(d, "device"))
	if len(b) == 0 || strings.Contains(string(b), k) {
		t.Fatal("key stored in clear or not stored")
	}
	a2, _ := NewAuth(d, time.Now)
	if !a2.Check(k) {
		t.Fatal("lost after reopen")
	}
	a2.Revoke()
	if a2.Check(k) || a2.Paired() {
		t.Fatal("revoke failed")
	}
}

func TestNewPairingReplacesDevice(t *testing.T) {
	a, _, _ := newAuth(t)
	c, _ := a.NewCode()
	k1, _ := a.Pair(c)
	c, _ = a.NewCode()
	k2, _ := a.Pair(c)
	if a.Check(k1) || !a.Check(k2) {
		t.Fatal("old key still valid")
	}
}

func TestRequireRejects401(t *testing.T) {
	a, _, _ := newAuth(t)
	h := a.Require(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {}))
	w := httptest.NewRecorder()
	h.ServeHTTP(w, httptest.NewRequest("GET", "/", nil))
	if w.Code != 401 {
		t.Fatal(w.Code)
	}
}
