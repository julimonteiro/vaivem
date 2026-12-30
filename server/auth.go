package main

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

const (
	codeAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // 32 symbols: no modulo bias
	codeLife     = 5 * time.Minute
	codeTries    = 5
)

// Auth holds the single paired device and the pairing window.
type Auth struct {
	mu      sync.Mutex
	file    string
	now     func() time.Time
	hash    string
	code    string
	expires time.Time
	wrong   int
}

func NewAuth(dir string, now func() time.Time) (*Auth, error) {
	a := &Auth{file: filepath.Join(dir, "device"), now: now}
	b, err := os.ReadFile(a.file)
	if err != nil && !errors.Is(err, os.ErrNotExist) {
		return nil, err
	}
	a.hash = strings.TrimSpace(string(b))
	return a, nil
}

func hashKey(key string) string {
	h := sha256.Sum256([]byte(key))
	return hex.EncodeToString(h[:])
}

// NewCode opens a pairing window, replacing any earlier code.
func (a *Auth) NewCode() (string, time.Time) {
	b := make([]byte, 8)
	rand.Read(b)
	for i := range b {
		b[i] = codeAlphabet[int(b[i])%len(codeAlphabet)]
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	a.code, a.expires, a.wrong = string(b), a.now().Add(codeLife), 0
	return a.code, a.expires
}

func (a *Auth) Pair(code string) (string, bool) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.code == "" || a.now().After(a.expires) {
		return "", false
	}
	if subtle.ConstantTimeCompare([]byte(strings.ToUpper(code)), []byte(a.code)) != 1 {
		if a.wrong++; a.wrong >= codeTries {
			a.code = ""
		}
		return "", false
	}
	raw := make([]byte, 32)
	rand.Read(raw)
	key := base64.RawURLEncoding.EncodeToString(raw)
	if err := writeAtomic(a.file, []byte(hashKey(key))); err != nil {
		return "", false
	}
	a.hash, a.code = hashKey(key), ""
	return key, true
}

func (a *Auth) Check(key string) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.hash != "" && subtle.ConstantTimeCompare([]byte(hashKey(key)), []byte(a.hash)) == 1
}

func (a *Auth) Paired() bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.hash != ""
}

func (a *Auth) Revoke() error {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.hash, a.code = "", ""
	if err := os.Remove(a.file); !errors.Is(err, os.ErrNotExist) {
		return err
	}
	return nil
}

func bearer(r *http.Request) string {
	k, _ := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	return k
}

func (a *Auth) Require(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !a.Check(bearer(r)) {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		next.ServeHTTP(w, r)
	})
}
