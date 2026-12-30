package main

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"regexp"
	"sync"
	"syscall"
	"time"
)

// Server holds what both APIs share.
type Server struct {
	Store       *Store
	Auth        *Auth
	Inbox, Data string
	FreeBytes   func(string) (uint64, error)
	PublicUp    func() bool
	locks       sync.Map // upload id -> *sync.Mutex
}

func diskFree(path string) (uint64, error) {
	var st syscall.Statfs_t
	if err := syscall.Statfs(path, &st); err != nil {
		return 0, err
	}
	return uint64(st.Bavail) * uint64(st.Bsize), nil
}

var idRe = regexp.MustCompile(`^[0-9a-f]{32}$`)

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

// readJSON decodes a small body; it answers the error itself.
func readJSON(w http.ResponseWriter, r *http.Request, limit int64, v any) bool {
	err := json.NewDecoder(http.MaxBytesReader(w, r.Body, limit)).Decode(v)
	var tooBig *http.MaxBytesError
	switch {
	case errors.As(err, &tooBig):
		http.Error(w, "too large", http.StatusRequestEntityTooLarge)
	case errors.Is(err, io.ErrUnexpectedEOF), errors.Is(err, os.ErrDeadlineExceeded):
		// cut off on the way: worth sending again
		http.Error(w, "interrupted", http.StatusRequestTimeout)
	case err != nil:
		http.Error(w, "bad request", http.StatusBadRequest)
	}
	return err == nil
}

// Public is the only handler reachable from the internet.
func (s *Server) Public() http.Handler {
	private := http.NewServeMux()
	private.HandleFunc("POST /v1/uploads", s.createUpload)
	private.HandleFunc("PUT /v1/uploads/{id}", s.putChunk)
	private.HandleFunc("POST /v1/text", s.receiveText)
	private.HandleFunc("GET /v1/outbox", s.outbox)
	private.HandleFunc("GET /v1/outbox/{id}/content", s.content)
	private.HandleFunc("POST /v1/outbox/{id}/ack", s.ack)

	mux := http.NewServeMux()
	mux.HandleFunc("POST /v1/pair", func(w http.ResponseWriter, r *http.Request) {
		var in struct{ Code string }
		if !readJSON(w, r, 1024, &in) {
			return
		}
		key, ok := s.Auth.Pair(in.Code)
		if !ok {
			http.Error(w, "forbidden", http.StatusForbidden)
			return
		}
		writeJSON(w, 200, map[string]string{"key": key})
	})
	mux.Handle("/v1/", s.Auth.Require(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Del("Connection")
		deadline := time.Now().Add(time.Minute)
		if r.Method == http.MethodGet {
			deadline = time.Time{} // long polls and downloads have no body to wait for
		}
		http.NewResponseController(w).SetReadDeadline(deadline)
		private.ServeHTTP(w, r)
	})))
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		// until the key is checked: little time, and the connection is not reused
		http.NewResponseController(w).SetReadDeadline(time.Now().Add(strangerTimeout))
		w.Header().Set("Connection", "close")
		mux.ServeHTTP(w, r)
	})
}

var strangerTimeout = 10 * time.Second
