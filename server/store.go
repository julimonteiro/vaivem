package main

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"sync"
	"time"
)

type Item struct {
	Seq     int64     `json:"seq"`
	ID      string    `json:"id"`
	Dir     string    `json:"dir"`  // in (from the phone) | out (to the phone)
	Kind    string    `json:"kind"` // file | text
	Name    string    `json:"name"`
	Text    string    `json:"text"`
	Path    string    `json:"path"`
	State   string    `json:"state"` // pending | done | failed
	Size    int64     `json:"size"`
	ModTime int64     `json:"mtime"`
	At      time.Time `json:"at"`
}

// finished items beyond this are forgotten; pending ones are always kept
const historyLimit = 500

type Store struct {
	mu      sync.Mutex
	file    string
	seq     int64
	items   []Item
	changed chan struct{}
}

type storeFile struct {
	Seq   int64  `json:"seq"`
	Items []Item `json:"items"`
}

func OpenStore(dir string) (*Store, error) {
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, err
	}
	s := &Store{file: filepath.Join(dir, "state.json"), changed: make(chan struct{})}
	b, err := os.ReadFile(s.file)
	if errors.Is(err, os.ErrNotExist) {
		return s, nil
	} else if err != nil {
		return nil, err
	}
	var f storeFile
	if err := json.Unmarshal(b, &f); err != nil {
		// keep it for a look, but do not refuse to start
		return s, os.Rename(s.file, s.file+".corrupt")
	}
	s.seq, s.items = f.Seq, f.Items
	return s, nil
}

// save must be called with mu held.
func (s *Store) save() error {
	b, err := json.Marshal(storeFile{s.seq, s.items})
	if err != nil {
		return err
	}
	return writeAtomic(s.file, b)
}

func writeAtomic(path string, b []byte) error {
	tmp := path + ".tmp"
	f, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return err
	}
	_, err = f.Write(b)
	if err = errors.Join(err, f.Sync(), f.Close()); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

func (s *Store) find(dir, id string) int {
	return slices.IndexFunc(s.items, func(i Item) bool { return i.Dir == dir && i.ID == id })
}

func (s *Store) notify() {
	close(s.changed)
	s.changed = make(chan struct{})
}

// Add records an item. Adding the same ID and Dir again returns the first one.
func (s *Store) Add(it Item) (Item, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if i := s.find(it.Dir, it.ID); i >= 0 {
		return s.items[i], nil
	}
	s.seq++
	it.Seq = s.seq
	if it.At.IsZero() {
		it.At = time.Now()
	}
	s.items = append(s.items, it)
	for i := 0; i < len(s.items) && len(s.items) > historyLimit; {
		if s.items[i].State != "pending" {
			s.items = slices.Delete(s.items, i, i+1)
		} else {
			i++
		}
	}
	if err := s.save(); err != nil {
		s.items = s.items[:len(s.items)-1]
		return Item{}, err
	}
	s.notify()
	return it, nil
}

func (s *Store) Get(dir, id string) (Item, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if i := s.find(dir, id); i >= 0 {
		return s.items[i], true
	}
	return Item{}, false
}

func (s *Store) SetState(dir, id, state string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	i := s.find(dir, id)
	if i < 0 {
		return os.ErrNotExist
	}
	if state == "failed" && s.items[i].State != state {
		s.seq++ // so that whoever follows the history hears about it
		s.items[i].Seq = s.seq
	}
	s.items[i].State = state
	err := s.save()
	s.notify()
	return err
}

func (s *Store) filter(keep func(Item) bool) []Item {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := []Item{}
	for _, i := range s.items {
		if keep(i) {
			out = append(out, i)
		}
	}
	return out
}

func (s *Store) After(seq int64) []Item {
	return s.filter(func(i Item) bool { return i.Seq > seq })
}

func (s *Store) Pending(dir string) []Item {
	return s.filter(func(i Item) bool { return i.Dir == dir && i.State == "pending" })
}

// Changed is closed at the next change.
func (s *Store) Changed() <-chan struct{} {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.changed
}
