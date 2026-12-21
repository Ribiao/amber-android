package proxy

import (
	"bufio"
	"bytes"
	"fmt"
	"io"
	"net"
	"testing"
	"time"
)

// Send bytes alongside the CONNECT headers to exercise read-ahead in the
// proxy's HTTP parser. Echo through a userspace peer in both directions.
func echoStream(tb testing.TB, s *Server, d pipeDialer, data []byte) {
	tb.Helper()
	c, err := net.DialTimeout("tcp", s.listener.Addr().String(), time.Second)
	if err != nil {
		tb.Fatal(err)
	}
	defer c.Close()
	// Both directions are fully checked before closing. Avoid accumulating TIME_WAIT sockets in benchmarks.
	c.(*net.TCPConn).SetLinger(0)
	c.SetDeadline(time.Now().Add(5 * time.Second))
	const header = "CONNECT 100.64.0.1:443 HTTP/1.1\r\nHost: 100.64.0.1:443\r\n\r\n"
	first := min(len(data), 128)
	if _, err = c.Write(append([]byte(header), data[:first]...)); err != nil {
		tb.Fatal(err)
	}
	var peer net.Conn
	select {
	case peer = <-d.upstream:
	case <-time.After(3 * time.Second):
		tb.Fatal("missing peer")
	}
	defer peer.Close()
	peer.SetDeadline(time.Now().Add(5 * time.Second))
	done := make(chan error, 1)
	go func() { _, err := io.CopyN(peer, peer, int64(len(data))); done <- err }()
	r := bufio.NewReader(c)
	line, err := r.ReadString('\n')
	if err != nil || line != "HTTP/1.1 200 Connection Established\r\n" {
		tb.Fatalf("%q %v", line, err)
	}
	if line, err = r.ReadString('\n'); err != nil || line != "\r\n" {
		tb.Fatalf("%q %v", line, err)
	}
	sent := make(chan error, 1)
	go func() { _, err := c.Write(data[first:]); sent <- err }()
	got := make([]byte, len(data))
	if _, err = io.ReadFull(r, got); err != nil {
		tb.Fatal(err)
	}
	if err = <-sent; err != nil {
		tb.Fatal(err)
	}
	if err = <-done; err != nil {
		tb.Fatal(err)
	}
	if !bytes.Equal(data, got) {
		tb.Fatal("relay corrupted payload")
	}
}

func TestRelayReadAhead(t *testing.T) {
	d := pipeDialer{make(chan net.Conn, 1)}
	s, err := Listen(d, nil, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	echoStream(t, s, d, bytes.Repeat([]byte("amber"), 20001))
}

func BenchmarkRelay(b *testing.B) {
	d := pipeDialer{make(chan net.Conn, 1)}
	s, err := Listen(d, nil, nil)
	if err != nil {
		b.Fatal(err)
	}
	defer s.Close()
	for _, size := range []int{4096, 1048576} {
		b.Run(fmt.Sprint(size), func(b *testing.B) {
			data := bytes.Repeat([]byte{42}, size)
			b.SetBytes(int64(size) * 2)
			b.ReportAllocs()
			for b.Loop() {
				echoStream(b, s, d, data)
			}
		})
	}
}
