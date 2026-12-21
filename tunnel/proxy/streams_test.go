package proxy

import (
	"bufio"
	"context"
	"fmt"
	"io"
	"net"
	"net/http"
	"testing"
	"time"
)

type pipeDialer struct{ upstream chan net.Conn }

func (d pipeDialer) DialContext(ctx context.Context, _, _ string) (net.Conn, error) {
	a, b := net.Pipe()
	select {
	case d.upstream <- b:
		return a, nil
	case <-ctx.Done():
		a.Close()
		b.Close()
		return nil, ctx.Err()
	}
}

func TestConcurrentStreams(t *testing.T) {
	d := pipeDialer{make(chan net.Conn, 3)}
	s, err := Listen(d, nil, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	open := func(request string) net.Conn {
		t.Helper()
		client, err := net.DialTimeout("tcp", s.listener.Addr().String(), time.Second)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { client.Close() })
		client.SetDeadline(time.Now().Add(3 * time.Second))
		if _, err := io.WriteString(client, request); err != nil {
			t.Fatal(err)
		}
		return client
	}
	upstream := func() net.Conn {
		t.Helper()
		select {
		case conn := <-d.upstream:
			t.Cleanup(func() { conn.Close() })
			conn.SetDeadline(time.Now().Add(3 * time.Second))
			return conn
		case <-time.After(2 * time.Second):
			t.Fatal("missing upstream")
		}
		return nil
	}
	// Rejected requests must never reach the dialer.
	rejected := open("CONNECT example.org:443 HTTP/1.1\r\nHost: example.org:443\r\n\r\n")
	if res, err := http.ReadResponse(bufio.NewReader(rejected), nil); err != nil || res.StatusCode != 403 {
		t.Fatalf("rejected: %v, %v", res, err)
	}
	if len(d.upstream) != 0 {
		t.Fatal("dialed a rejected target")
	}
	tls := open("CONNECT 100.64.0.1:443 HTTP/1.1\r\nHost: 100.64.0.1:443\r\n\r\n")
	peer := upstream()
	if res, err := http.ReadResponse(bufio.NewReader(tls), nil); err != nil || res.StatusCode != 200 {
		t.Fatalf("CONNECT: %v, %v", res, err)
	}
	for _, stream := range []struct{ scheme, headers string }{{"ws", "Upgrade: websocket\r\nConnection: Upgrade"}, {"http", "Accept: text/event-stream"}} {
		c := open(fmt.Sprintf("GET %s://100.64.0.2/stream HTTP/1.1\r\nHost: 100.64.0.2\r\n%s\r\n\r\n", stream.scheme, stream.headers))
		other := upstream()
		if _, err := http.ReadRequest(bufio.NewReader(other)); err != nil {
			t.Fatal(err)
		}
		c.Close()
		other.Close()
		// Closing an adjacent WebSocket or SSE stream must leave CONNECT usable.
		if _, err := io.WriteString(tls, "ping"); err != nil {
			t.Fatal(err)
		}
		var buf [4]byte
		if _, err := io.ReadFull(peer, buf[:]); err != nil || string(buf[:]) != "ping" {
			t.Fatalf("CONNECT after closing %s: %q, %v", stream.scheme, buf, err)
		}
	}
}
