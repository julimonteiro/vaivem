package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"unicode/utf8"
)

func TestSafeName(t *testing.T) {
	for in, want := range map[string]string{
		"../../etc/passwd": "passwd", `a/b\c.txt`: "c.txt", ".zshrc": "zshrc",
		"a\x00\n.txt": "a.txt", "": "arquivo", "..": "arquivo", "foto.jpg": "foto.jpg",
	} {
		if got := SafeName(in); got != want {
			t.Errorf("SafeName(%q) = %q, want %q", in, got, want)
		}
	}
	long := SafeName(strings.Repeat("é", 300) + ".jpg")
	if len(long) > 255 || !utf8.ValidString(long) || !strings.HasSuffix(long, ".jpg") {
		t.Errorf("long name: %d bytes %q", len(long), long)
	}
}

func TestFreePathNeverOverwrites(t *testing.T) {
	d := t.TempDir()
	os.WriteFile(filepath.Join(d, "foto.jpg"), nil, 0o600)
	os.WriteFile(filepath.Join(d, "foto (2).jpg"), nil, 0o600)
	p, err := FreePath(d, "foto.jpg")
	if err != nil || p != filepath.Join(d, "foto (3).jpg") {
		t.Fatal(p, err)
	}
}
