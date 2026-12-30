package main

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"sync"
	"syscall"
	"time"
)

const (
	maxChunk = 8 << 20
	maxText  = 1 << 20
	reserve  = 1 << 30 // never leave less than this free
)

type upload struct {
	Name string `json:"name"`
	Size int64  `json:"size"`
}

type progress struct {
	Offset int64 `json:"offset"`
	Done   bool  `json:"done"`
}

func (s *Server) partial(id string) string { return filepath.Join(s.Data, "partial", id) }

func (s *Server) lock(id string) *sync.Mutex {
	m, _ := s.locks.LoadOrStore(id, &sync.Mutex{})
	return m.(*sync.Mutex)
}

func (s *Server) roomFor(n int64) bool {
	free, err := s.FreeBytes(s.Data)
	return err == nil && free >= reserve && free-reserve >= uint64(n)
}

func offsetOf(path string) int64 {
	fi, err := os.Stat(path)
	if err != nil {
		return 0
	}
	return fi.Size()
}

func (s *Server) createUpload(w http.ResponseWriter, r *http.Request) {
	var in struct {
		ID, Name string
		Size     int64
	}
	if !readJSON(w, r, 4096, &in) {
		return
	}
	if !idRe.MatchString(in.ID) || in.Size < 0 {
		http.Error(w, "bad request", http.StatusBadRequest)
		return
	}
	m := s.lock(in.ID)
	m.Lock()
	defer m.Unlock()
	if it, ok := s.Store.Get("in", in.ID); ok {
		writeJSON(w, 200, progress{it.Size, true})
		return
	}
	if err := os.MkdirAll(filepath.Join(s.Data, "partial"), 0o700); err != nil {
		http.Error(w, "storage error", 500)
		return
	}
	u := upload{in.Name, in.Size}
	off := offsetOf(s.partial(in.ID))
	if !s.roomFor(u.Size - off) {
		http.Error(w, "no space", http.StatusInsufficientStorage)
		return
	}
	b, _ := json.Marshal(u)
	f, err := os.OpenFile(s.partial(in.ID), os.O_CREATE|os.O_WRONLY, 0o600)
	if err == nil {
		f.Close()
		err = writeAtomic(s.partial(in.ID)+".json", b)
	}
	if err == nil && off == u.Size {
		err = s.finish(in.ID, u)
	}
	if err != nil {
		http.Error(w, "storage error", 500)
		return
	}
	writeJSON(w, 200, progress{off, off == u.Size})
}

func (s *Server) putChunk(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	if !idRe.MatchString(id) {
		http.Error(w, "bad request", http.StatusBadRequest)
		return
	}
	m := s.lock(id)
	if !m.TryLock() {
		writeJSON(w, http.StatusConflict, progress{offsetOf(s.partial(id)), false})
		return
	}
	defer m.Unlock()
	if it, ok := s.Store.Get("in", id); ok {
		writeJSON(w, 200, progress{it.Size, true})
		return
	}
	var u upload
	b, err := os.ReadFile(s.partial(id) + ".json")
	if err != nil || json.Unmarshal(b, &u) != nil {
		http.Error(w, "unknown upload", http.StatusNotFound)
		return
	}
	off := offsetOf(s.partial(id))
	if at, err := strconv.ParseInt(r.URL.Query().Get("offset"), 10, 64); err != nil || at != off {
		writeJSON(w, http.StatusConflict, progress{off, false})
		return
	}
	want := min(u.Size-off, maxChunk)
	if r.ContentLength > want {
		http.Error(w, "chunk too large", http.StatusBadRequest)
		return
	}
	if !s.roomFor(want) {
		http.Error(w, "no space", http.StatusInsufficientStorage)
		return
	}
	f, err := os.OpenFile(s.partial(id), os.O_WRONLY|os.O_APPEND, 0o600)
	if err != nil {
		http.Error(w, "storage error", 500)
		return
	}
	http.NewResponseController(w).SetReadDeadline(time.Now().Add(5 * time.Minute))
	// what arrived before a dropped connection stays, and the phone resumes there
	body := &reader{r: r.Body}
	n, err := io.Copy(f, io.LimitReader(body, want))
	if err == nil {
		if extra, _ := r.Body.Read(make([]byte, 1)); extra > 0 {
			f.Truncate(off)
			f.Close()
			http.Error(w, "more data than declared", http.StatusBadRequest)
			return
		}
		err = f.Sync() // the phone drops its copy once we say done
	}
	err = errors.Join(err, f.Close())
	switch {
	case body.err != nil:
		http.Error(w, "interrupted", http.StatusRequestTimeout)
		return
	case errors.Is(err, syscall.ENOSPC):
		http.Error(w, "no space", http.StatusInsufficientStorage)
		return
	case err != nil:
		http.Error(w, "storage error", http.StatusInternalServerError)
		return
	}
	off += n
	if off == u.Size {
		if err := s.finish(id, u); err != nil {
			http.Error(w, "storage error", 500)
			return
		}
	}
	writeJSON(w, 200, progress{off, off == u.Size})
}

// finish moves a complete upload into the inbox and records it.
func (s *Server) finish(id string, u upload) error {
	if err := os.MkdirAll(s.Inbox, 0o700); err != nil {
		return err
	}
	// a hard link, unlike a rename, fails if the name has just been taken
	var dst string
	for {
		p, err := FreePath(s.Inbox, SafeName(u.Name))
		if err != nil {
			return err
		}
		if err = os.Link(s.partial(id), p); err == nil {
			dst = p
			break
		} else if !errors.Is(err, os.ErrExist) {
			return err
		}
	}
	os.Remove(s.partial(id))
	os.Remove(s.partial(id) + ".json")
	_, err := s.Store.Add(Item{ID: id, Dir: "in", Kind: "file", Name: filepath.Base(dst), Path: dst, Size: u.Size, State: "done"})
	return err
}

func (s *Server) receiveText(w http.ResponseWriter, r *http.Request) {
	var in struct{ ID, Text string }
	// JSON escaping can make the body several times the text
	if !readJSON(w, r, 6*maxText+4096, &in) {
		return
	}
	if len(in.Text) > maxText {
		http.Error(w, "too large", http.StatusRequestEntityTooLarge)
		return
	}
	if !idRe.MatchString(in.ID) || in.Text == "" {
		http.Error(w, "bad request", http.StatusBadRequest)
		return
	}
	if _, err := s.Store.Add(Item{ID: in.ID, Dir: "in", Kind: "text", Text: in.Text, Size: int64(len(in.Text)), State: "done"}); err != nil {
		http.Error(w, "storage error", 500)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// reader remembers whether a failed copy was the network's fault.
type reader struct {
	r   io.Reader
	err error
}

func (r *reader) Read(p []byte) (int, error) {
	n, err := r.r.Read(p)
	if err != nil && err != io.EOF {
		r.err = err
	}
	return n, err
}
