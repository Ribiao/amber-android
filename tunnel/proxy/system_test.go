package proxy

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"
	"testing"
	"time"
)

type failingMesh struct{ calls chan string }

func (m failingMesh) DialContext(_ context.Context, _, address string) (net.Conn, error) {
	m.calls <- address
	return nil, errors.New("offline")
}

func TestSystemProxyRouting(t *testing.T) {
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	mesh := failingMesh{make(chan string, 10)}
	selections := make(chan string, 10)
	s, err := ListenWithSystemProxy(mesh, map[string]string{"NAS.internal": "100.64.0.7"}, []string{"10.1.2.0/24"}, func(origin string) string {
		selections <- origin
		if strings.Contains(origin, "excluded.example") {
			return ""
		}
		return listener.Addr().String()
	})
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	open := func(request string) net.Conn {
		t.Helper()
		c, e := net.DialTimeout("tcp", s.listener.Addr().String(), time.Second)
		if e != nil {
			t.Fatal(e)
		}
		t.Cleanup(func() { c.Close() })
		c.SetDeadline(time.Now().Add(3 * time.Second))
		if _, e = io.WriteString(c, request); e != nil {
			t.Fatal(e)
		}
		return c
	}
	status := func(c net.Conn, expected int) {
		t.Helper()
		r := bufio.NewReader(c)
		response, e := http.ReadResponse(r, nil)
		if e != nil || response.StatusCode != expected {
			t.Fatalf("want %d, got %v %v", expected, response, e)
		}
	}
	connect := func(host string) net.Conn {
		return open(fmt.Sprintf("CONNECT %s:443 HTTP/1.1\r\nHost: %s:443\r\nProxy-Authorization: private\r\n\r\nhello", host, host))
	}
	for host, dest := range map[string]string{"100.127.255.255": "100.127.255.255", "NAS.internal.": "100.64.0.7", "10.1.2.11": "10.1.2.11"} {
		status(connect(host), 502)
		if len(selections) != 0 || len(mesh.calls) != 1 || <-mesh.calls != dest+":443" {
			t.Fatalf("mesh route escaped for %s", host)
		}
	}
	status(connect("excluded.example"), 403)
	if len(selections) != 1 || <-selections != "https://excluded.example:443" {
		t.Fatal("invalid origin")
	}
	for _, tc := range []struct {
		origin, method, request string
		code                    int
	}{
		{"https://public.example:443", "CONNECT", "", 200},
		{"https://public.example:443", "CONNECT", "", 407},
		{"http://public.example:80", "GET", "GET http://public.example/path?private=1 HTTP/1.1\r\nHost: public.example\r\nProxy-Authorization: private\r\n\r\n", 200},
	} {
		var client net.Conn
		if tc.request == "" {
			client = connect("public.example")
		} else {
			client = open(tc.request)
		}
		listener.(*net.TCPListener).SetDeadline(time.Now().Add(2 * time.Second))
		up, e := listener.Accept()
		if e != nil {
			t.Fatal(e)
		}
		up.SetDeadline(time.Now().Add(2 * time.Second))
		rd := bufio.NewReader(up)
		req, e := http.ReadRequest(rd)
		if e != nil || req.Method != tc.method || req.Header.Get("Proxy-Authorization") != "" || len(selections) != 1 || <-selections != tc.origin {
			t.Fatalf("wrong route or headers: %v", e)
		}
		if req.Method == "GET" && (!req.Close || req.RequestURI != "http://public.example/path?private=1") {
			t.Fatal("missing absolute URI or close")
		}
		if req.Method == "CONNECT" {
			var b [5]byte
			if _, e = io.ReadFull(rd, b[:]); e != nil || string(b[:]) != "hello" {
				t.Fatal("lost tunnel payload")
			}
		}
		fmt.Fprintf(up, "HTTP/1.1 %d test\r\nContent-Length: 0\r\n\r\n", tc.code)
		status(client, tc.code)
		up.Close()
		client.Close()
	}
	if len(mesh.calls) != 0 {
		t.Fatal("public request dialed mesh")
	}
}

func TestNoProxyLoop(t *testing.T) {
	s, err := Listen(failingMesh{}, nil, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	for _, bad := range []string{s.listener.Addr().String(), "0.0.0.0:8080", "127.0.0.1:0", "not an endpoint"} {
		s.systemProxy = func(string) string { return bad }
		if s.proxyFor("public.example:443", true) != "" {
			t.Fatal("invalid proxy accepted")
		}
	}
}
