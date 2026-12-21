package proxy

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"strconv"
	"strings"
	"sync"
	"time"
)

type Dialer interface {
	DialContext(ctx context.Context, network, address string) (net.Conn, error)
}

type Server struct {
	dialer      Dialer
	systemProxy func(string) string
	hosts       map[string]netip.Addr
	networks    []netip.Prefix
	listener    net.Listener
	ctx         context.Context
	cancel      context.CancelFunc
	done        chan struct{}
	closeOnce   sync.Once
	buffers     sync.Pool
	mu          sync.Mutex
	closing     bool
	connections map[net.Conn]struct{}
}

func Listen(dialer Dialer, hosts map[string]string, networks []string) (*Server, error) {
	return ListenWithSystemProxy(dialer, hosts, networks, nil)
}

// The system resolver can provide an HTTP proxy for non-mesh origins. Only
// Android supplies the next hop. Never use a public destination as a dial target.
func ListenWithSystemProxy(dialer Dialer, hosts map[string]string, networks []string, systemProxy func(string) string) (*Server, error) {
	parsedHosts := make(map[string]netip.Addr, len(hosts))
	for host, value := range hosts {
		normalized := normalizeHost(host)
		addr, err := netip.ParseAddr(strings.TrimSpace(value))
		if normalized == "" || err != nil {
			return nil, fmt.Errorf("invalid host mapping %q", host)
		}
		parsedHosts[normalized] = addr
	}

	parsedNetworks := make([]netip.Prefix, 0, len(networks)+1)
	defaultNetwork := netip.MustParsePrefix("100.64.0.0/10")
	parsedNetworks = append(parsedNetworks, defaultNetwork)
	for _, value := range networks {
		prefix, err := netip.ParsePrefix(strings.TrimSpace(value))
		if err != nil {
			return nil, fmt.Errorf("invalid network %q: %w", value, err)
		}
		prefix = prefix.Masked()
		if prefix != defaultNetwork {
			parsedNetworks = append(parsedNetworks, prefix)
		}
	}

	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		return nil, fmt.Errorf("listen on loopback: %w", err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	server := &Server{
		dialer:      dialer,
		systemProxy: systemProxy,
		hosts:       parsedHosts,
		networks:    parsedNetworks,
		listener:    listener,
		ctx:         ctx,
		cancel:      cancel,
		done:        make(chan struct{}),
		connections: make(map[net.Conn]struct{}),
	}
	server.buffers.New = func() any {
		buffer := make([]byte, 32*1024)
		return &buffer
	}
	go server.serve()
	return server, nil
}

func (s *Server) Port() int {
	return s.listener.Addr().(*net.TCPAddr).Port
}

func (s *Server) Close() {
	s.closeOnce.Do(func() {
		s.cancel()
		_ = s.listener.Close()
		s.mu.Lock()
		s.closing = true
		for connection := range s.connections {
			_ = connection.Close()
		}
		s.mu.Unlock()
		<-s.done
	})
}

func (s *Server) serve() {
	defer close(s.done)
	for {
		connection, err := s.listener.Accept()
		if err != nil {
			if s.ctx.Err() != nil {
				return
			}
			continue
		}
		if !s.track(connection) {
			return
		}
		go s.handle(connection)
	}
}

func (s *Server) handle(client net.Conn) {
	defer s.release(client)
	_ = client.SetReadDeadline(time.Now().Add(15 * time.Second))
	reader := bufio.NewReader(client)
	request, err := http.ReadRequest(reader)
	if err != nil {
		return
	}
	target := request.Host
	if request.Method != http.MethodConnect {
		if request.URL == nil || (request.URL.Scheme != "http" && request.URL.Scheme != "ws") || request.URL.Hostname() == "" {
			writeResponse(client, http.StatusBadRequest, "absolute HTTP or WebSocket URL required")
			return
		}
		target = request.URL.Host
		if request.URL.Port() == "" {
			target = net.JoinHostPort(request.URL.Hostname(), "80")
		}
	}
	address, err := s.resolveTarget(target)
	var dialer Dialer = s.dialer
	viaSystem := err != nil
	if viaSystem {
		address = s.proxyFor(target, request.Method == http.MethodConnect)
		if address == "" {
			writeResponse(client, http.StatusForbidden, "No route for destination")
			return
		}
		dialer = &net.Dialer{}
	}

	dialContext, cancel := context.WithTimeout(s.ctx, 30*time.Second)
	upstream, err := dialer.DialContext(dialContext, "tcp", address)
	cancel()
	if err != nil {
		writeResponse(client, http.StatusBadGateway, "Proxy connection failed")
		return
	}
	if !s.track(upstream) {
		return
	}
	defer s.release(upstream)

	_ = client.SetReadDeadline(time.Time{})
	_ = client.SetWriteDeadline(time.Time{})
	if request.Method == http.MethodConnect {
		if viaSystem {
			// Relay the upstream status unchanged. Do not acknowledge CONNECT
			// ourselves, intercept TLS, or forward browser authentication headers.
			_, err = fmt.Fprintf(upstream, "CONNECT %s HTTP/1.1\r\nHost: %s\r\n\r\n", target, target)
		} else {
			_, err = io.WriteString(client, "HTTP/1.1 200 Connection Established\r\n\r\n")
		}
	} else {
		request.Header.Del("Proxy-Authorization")
		request.Header.Del("Proxy-Connection")
		request.RequestURI = ""
		// A pooled HTTP proxy socket may otherwise carry a subsequent request
		// for a different route. Upgraded WebSockets own their socket.
		if request.Header.Get("Upgrade") == "" {
			request.Close = true
		}
		if viaSystem {
			err = request.WriteProxy(upstream)
		} else {
			err = request.Write(upstream)
		}
	}
	if err != nil {
		return
	}

	if request.Method != http.MethodConnect && request.Header.Get("Upgrade") == "" {
		// Write/WriteProxy already consumed the entire request body. Never
		// relay another proxy request on a socket routed for this origin.
		s.copy(client, upstream)
		return
	}

	var transfers sync.WaitGroup
	transfers.Add(1)
	go func() {
		defer transfers.Done()
		s.copy(upstream, reader)
		closeWrite(upstream)
	}()
	// The handler already owns a goroutine. Only the reverse flow needs another.
	s.copy(client, upstream)
	closeWrite(client)
	transfers.Wait()
}

func (s *Server) proxyFor(target string, secure bool) string {
	if s.systemProxy == nil {
		return ""
	}
	host, port, err := net.SplitHostPort(target)
	n, numErr := strconv.ParseUint(port, 10, 16)
	if err != nil || numErr != nil || n == 0 || host == "" || strings.ContainsAny(host, "@/\\?#% \t") {
		return ""
	}
	scheme := "http://"
	if secure {
		scheme = "https://"
	}
	// Keep paths, cookies and queries entirely out of the Android callback.
	next := s.systemProxy(scheme + target)
	endpoint, err := netip.ParseAddrPort(next)
	if err != nil || endpoint.Port() == 0 || endpoint.Addr().IsUnspecified() ||
		(endpoint.Addr().IsLoopback() && int(endpoint.Port()) == s.Port()) {
		return ""
	}
	return endpoint.String()
}

func (s *Server) resolveTarget(target string) (string, error) {
	host, port, err := net.SplitHostPort(strings.TrimSpace(target))
	if err != nil {
		return "", errors.New("target must be host:port")
	}
	portNumber, err := strconv.Atoi(port)
	if err != nil || portNumber < 1 || portNumber > 65535 {
		return "", errors.New("invalid target port")
	}
	host = normalizeHost(host)
	if addr, ok := s.hosts[host]; ok {
		return net.JoinHostPort(addr.String(), port), nil
	}
	addr, err := netip.ParseAddr(host)
	if err != nil {
		return "", errors.New("unmapped host")
	}
	for _, network := range s.networks {
		if network.Contains(addr) {
			return net.JoinHostPort(addr.String(), port), nil
		}
	}
	return "", errors.New("target is outside allowed NetBird networks")
}

func (s *Server) copy(destination net.Conn, source io.Reader) {
	buffer := s.buffers.Get().(*[]byte)
	// bufio.Reader.WriteTo and TCPConn.ReadFrom bypass CopyBuffer's scratch
	// space. Our peer is a userspace tunnel, so a kernel socket splice
	// cannot handle this pair. Keep the buffered CONNECT bytes in order.
	_, _ = io.CopyBuffer(struct{ io.Writer }{destination}, struct{ io.Reader }{source}, *buffer)
	s.buffers.Put(buffer)
}

func (s *Server) track(connection net.Conn) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closing {
		_ = connection.Close()
		return false
	}
	s.connections[connection] = struct{}{}
	return true
}

func (s *Server) release(connection net.Conn) {
	_ = connection.Close()
	s.mu.Lock()
	delete(s.connections, connection)
	s.mu.Unlock()
}

func closeWrite(connection net.Conn) {
	if writer, ok := connection.(interface{ CloseWrite() error }); ok {
		_ = writer.CloseWrite()
	}
}

func writeResponse(writer io.Writer, status int, message string) {
	response := &http.Response{
		StatusCode:    status,
		Status:        fmt.Sprintf("%d %s", status, http.StatusText(status)),
		ProtoMajor:    1,
		ProtoMinor:    1,
		Header:        make(http.Header),
		Body:          io.NopCloser(strings.NewReader(message + "\n")),
		ContentLength: int64(len(message) + 1),
	}
	response.Header.Set("Content-Type", "text/plain; charset=utf-8")
	response.Header.Set("Connection", "close")
	_ = response.Write(writer)
}

func normalizeHost(host string) string {
	return strings.TrimSuffix(strings.ToLower(strings.TrimSpace(host)), ".")
}
