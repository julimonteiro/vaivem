package main

import (
	"context"
	"errors"
	"flag"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"sync"
	"sync/atomic"
	"time"
)

// checkAddr refuses addresses that would listen on every interface.
func checkAddr(addr string) error {
	host, _, err := net.SplitHostPort(addr)
	if err != nil {
		return err
	}
	if ip := net.ParseIP(host); ip == nil || ip.IsUnspecified() {
		return errors.New("address must name one specific IP: " + addr)
	}
	return nil
}

// listenRetry waits for the address to exist (the Docker network starts late).
func listenRetry(ctx context.Context, addr string, every time.Duration) (net.Listener, error) {
	for {
		l, err := net.Listen("tcp", addr)
		if err == nil {
			return l, nil
		}
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-time.After(every):
		}
	}
}

const maxConns = 128

// limit holds back new connections while n are open.
func limit(l net.Listener, n int) net.Listener { return &limited{l, make(chan struct{}, n)} }

type limited struct {
	net.Listener
	slots chan struct{}
}

func (l *limited) Accept() (net.Conn, error) {
	l.slots <- struct{}{}
	c, err := l.Listener.Accept()
	if err != nil {
		<-l.slots
		return nil, err
	}
	return &slot{Conn: c, free: sync.OnceFunc(func() { <-l.slots })}, nil
}

type slot struct {
	net.Conn
	free func()
}

func (s *slot) Close() error { defer s.free(); return s.Conn.Close() }

func httpServer(h http.Handler) *http.Server {
	return &http.Server{Handler: h, ReadHeaderTimeout: 10 * time.Second, IdleTimeout: 2 * time.Minute, MaxHeaderBytes: 16 << 10}
}

func main() {
	home, _ := os.UserHomeDir()
	public := flag.String("public", "192.168.64.1:8788", "address the reverse proxy reaches")
	admin := flag.String("admin", "127.0.0.1:8789", "local control address")
	data := flag.String("data", filepath.Join(home, "Library/Application Support/Vaivem"), "state folder")
	inbox := flag.String("inbox", filepath.Join(home, "Downloads/Vaivém"), "where received files go")
	flag.Parse()

	token := os.Getenv("VAIVEM_ADMIN_TOKEN")
	if token == "" {
		log.Fatal("VAIVEM_ADMIN_TOKEN is required")
	}
	for _, a := range []string{*public, *admin} {
		if err := checkAddr(a); err != nil {
			log.Fatal(err)
		}
	}
	store, err := OpenStore(*data)
	if err != nil {
		log.Fatal(err)
	}
	auth, err := NewAuth(*data, time.Now)
	if err != nil {
		log.Fatal(err)
	}
	var up atomic.Bool
	s := &Server{Store: store, Auth: auth, Data: *data, Inbox: *inbox, FreeBytes: diskFree, PublicUp: up.Load}

	al, err := net.Listen("tcp", *admin)
	if err != nil {
		log.Fatal(err)
	}
	go func() { log.Fatal(httpServer(s.Admin(token)).Serve(al)) }()
	go func() {
		for {
			l, _ := listenRetry(context.Background(), *public, 3*time.Second)
			up.Store(true)
			log.Print("public listener up on ", *public)
			err := httpServer(s.Public()).Serve(limit(l, maxConns))
			up.Store(false)
			log.Print("public listener stopped: ", err)
			time.Sleep(3 * time.Second)
		}
	}()
	// the Mac app holds stdin open; when it goes away, so do we
	io.Copy(io.Discard, os.Stdin)
}
