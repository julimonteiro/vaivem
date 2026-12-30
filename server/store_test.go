package main

import "testing"

func TestStoreSurvivesReopen(t *testing.T) {
	d := t.TempDir()
	s, _ := OpenStore(d)
	s.Add(Item{ID: "a", Dir: "out", Kind: "text", Text: "oi", State: "pending"})
	s2, err := OpenStore(d)
	if err != nil {
		t.Fatal(err)
	}
	if it, ok := s2.Get("out", "a"); !ok || it.Text != "oi" || it.Seq != 1 {
		t.Fatal(it, ok)
	}
}

func TestAddIsIdempotent(t *testing.T) {
	s, _ := OpenStore(t.TempDir())
	ch := s.Changed()
	a, _ := s.Add(Item{ID: "a", Dir: "in", State: "done"})
	b, _ := s.Add(Item{ID: "a", Dir: "in", State: "done"})
	if a.Seq != b.Seq || len(s.After(0)) != 1 {
		t.Fatal("duplicated")
	}
	select {
	case <-ch:
	default:
		t.Fatal("no change signal")
	}
}
