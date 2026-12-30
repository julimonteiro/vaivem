package main

import (
	"errors"
	"net/http"
	"os"
	"strconv"
	"time"
)

// longPoll calls list until it returns something, the wait ends or the client leaves.
func (s *Server) longPoll(r *http.Request, list func() []Item) []Item {
	secs, _ := strconv.Atoi(r.URL.Query().Get("wait"))
	timeout := time.After(time.Duration(min(max(secs, 0), 55)) * time.Second)
	for {
		changed := s.Store.Changed() // before listing, so nothing slips between
		items := list()
		if len(items) > 0 || secs <= 0 {
			return items
		}
		select {
		case <-changed:
		case <-timeout:
			return items
		case <-r.Context().Done():
			return items
		}
	}
}

type outItem struct {
	ID   string `json:"id"`
	Kind string `json:"kind"`
	Name string `json:"name"`
	Size int64  `json:"size"`
	Text string `json:"text"`
}

func (s *Server) outbox(w http.ResponseWriter, r *http.Request) {
	items := s.longPoll(r, func() []Item { return s.Store.Pending("out") })
	if !s.Auth.Check(bearer(r)) { // revoked or replaced while we waited
		http.Error(w, "unauthorized", http.StatusUnauthorized)
		return
	}
	out := []outItem{}
	for _, i := range items {
		out = append(out, outItem{i.ID, i.Kind, i.Name, i.Size, i.Text})
	}
	writeJSON(w, 200, out)
}

func (s *Server) content(w http.ResponseWriter, r *http.Request) {
	it, ok := s.Store.Get("out", r.PathValue("id"))
	if !ok || it.Kind != "file" {
		http.NotFound(w, r)
		return
	}
	f, err := os.Open(it.Path)
	var fi os.FileInfo
	if err == nil {
		defer f.Close()
		fi, err = f.Stat()
	}
	if err != nil && !errors.Is(err, os.ErrNotExist) {
		// no permission yet, too many open files…: not the file's fault
		http.Error(w, "cannot read right now", http.StatusServiceUnavailable)
		return
	}
	if err != nil || fi.Size() != it.Size || fi.ModTime().UnixNano() != it.ModTime {
		s.Store.SetState("out", it.ID, "failed")
		http.Error(w, "file changed or gone", http.StatusGone)
		return
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	http.ServeContent(w, r, "", fi.ModTime(), f)
}

func (s *Server) ack(w http.ResponseWriter, r *http.Request) {
	if err := s.Store.SetState("out", r.PathValue("id"), "done"); err != nil {
		http.NotFound(w, r)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
