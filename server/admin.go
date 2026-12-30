package main

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
)

func newID() string {
	b := make([]byte, 16)
	rand.Read(b)
	return hex.EncodeToString(b)
}

// Admin is used by the Mac app over loopback.
func (s *Server) Admin(token string) http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("POST /admin/pair", func(w http.ResponseWriter, r *http.Request) {
		code, expires := s.Auth.NewCode()
		writeJSON(w, 200, map[string]any{"code": code, "expires": expires})
	})
	mux.HandleFunc("DELETE /admin/device", func(w http.ResponseWriter, r *http.Request) {
		if err := s.Auth.Revoke(); err != nil {
			http.Error(w, "storage error", 500)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	})
	mux.HandleFunc("GET /admin/status", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, 200, map[string]any{
			"paired": s.Auth.Paired(), "publicUp": s.PublicUp != nil && s.PublicUp(),
			"pending": len(s.Store.Pending("out")),
		})
	})
	mux.HandleFunc("GET /admin/history", func(w http.ResponseWriter, r *http.Request) {
		after, _ := strconv.ParseInt(r.URL.Query().Get("after"), 10, 64)
		writeJSON(w, 200, s.longPoll(r, func() []Item { return s.Store.After(after) }))
	})
	add := func(w http.ResponseWriter, it Item) {
		it.ID, it.Dir, it.State = newID(), "out", "pending"
		saved, err := s.Store.Add(it)
		if err != nil {
			http.Error(w, "storage error", 500)
			return
		}
		writeJSON(w, 200, saved)
	}
	mux.HandleFunc("POST /admin/send/file", func(w http.ResponseWriter, r *http.Request) {
		var in struct{ Path string }
		if !readJSON(w, r, 1<<16, &in) {
			return
		}
		fi, err := os.Stat(in.Path)
		if err != nil || !fi.Mode().IsRegular() {
			http.Error(w, "not a file", http.StatusBadRequest)
			return
		}
		add(w, Item{Kind: "file", Name: filepath.Base(in.Path), Path: in.Path, Size: fi.Size(), ModTime: fi.ModTime().UnixNano()})
	})
	mux.HandleFunc("POST /admin/send/text", func(w http.ResponseWriter, r *http.Request) {
		var in struct{ Text string }
		if !readJSON(w, r, 6*maxText+4096, &in) {
			return
		}
		if in.Text == "" || len(in.Text) > maxText {
			http.Error(w, "bad text", http.StatusBadRequest)
			return
		}
		add(w, Item{Kind: "text", Text: in.Text, Size: int64(len(in.Text))})
	})
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if token == "" || subtle.ConstantTimeCompare([]byte(bearer(r)), []byte(token)) != 1 {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		mux.ServeHTTP(w, r)
	})
}
