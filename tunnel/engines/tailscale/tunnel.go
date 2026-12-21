package tailscale

import (
	"context"
	"encoding/json"
	"errors"
	"net"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/Ribiao/amber-android/tunnel/proxy"
	"tailscale.com/logtail"
	"tailscale.com/tsnet"
)

type StatusListener interface {
	NetworkInfo() string
	SystemProxy(origin string) string
	OnStatusChanged(state, detail string)
	OnOpenURL(url, userCode string)
}

type dialer struct{ server *tsnet.Server }

func (d dialer) DialContext(ctx context.Context, network, address string) (net.Conn, error) {
	return d.server.Dial(ctx, network, address)
}

var network struct {
	sync.RWMutex
	source StatusListener
}

func setSource(source StatusListener) {
	network.Lock()
	network.source = source
	network.Unlock()
}

var current struct {
	sync.Mutex
	server *tsnet.Server
	proxy  *proxy.Server
}

func Start(ctx context.Context, configJSON string, listener StatusListener) (int32, error) {
	if err := ctx.Err(); err != nil {
		return 0, err
	}
	current.Lock()
	defer current.Unlock()
	if current.server != nil {
		return 0, errors.New("tunnel already running")
	}
	var cfg struct {
		ConfigPath string
		Networks   []string
		Hosts      map[string]string
	}
	if err := json.Unmarshal([]byte(configJSON), &cfg); err != nil {
		return 0, err
	}
	if !filepath.IsAbs(cfg.ConfigPath) {
		return 0, errors.New("missing state directory")
	}
	dir := filepath.Dir(cfg.ConfigPath)
	if err := os.MkdirAll(dir, 0700); err != nil {
		return 0, err
	}
	if err := os.Setenv("TS_LOGS_DIR", dir); err != nil {
		return 0, err
	}
	// UserLogf only controls console output. Opt out of network log uploads
	// before tsnet creates its logger in this dedicated tunnel process.
	logtail.Disable()
	server := &tsnet.Server{
		Hostname: "amber-android",
		Dir:      dir,
		// The default logger prints the login URL. Only pass it to the browser.
		UserLogf: func(string, ...any) {},
	}
	setSource(listener)
	listener.OnStatusChanged("connecting", "tailscale_connecting")
	if err := connect(ctx, server, listener); err != nil {
		server.Close()
		setSource(nil)
		return 0, err
	}
	p, err := proxy.ListenWithSystemProxy(dialer{server}, cfg.Hosts, cfg.Networks, listener.SystemProxy)
	if err != nil {
		server.Close()
		setSource(nil)
		return 0, err
	}
	current.server, current.proxy = server, p
	return int32(p.Port()), nil
}

func connect(parent context.Context, server *tsnet.Server, listener StatusListener) error {
	client, err := server.LocalClient()
	if err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(parent, 3*time.Minute)
	defer cancel()
	ticker := time.NewTicker(500 * time.Millisecond)
	defer ticker.Stop()
	prompted := false
	for {
		status, err := client.StatusWithoutPeers(ctx)
		if err != nil {
			return err
		}
		if status.BackendState == "Running" && len(status.TailscaleIPs) > 0 {
			return nil
		}
		if status.AuthURL != "" && !prompted {
			u, err := url.Parse(status.AuthURL)
			if err != nil || u.Scheme != "https" || u.Hostname() == "" {
				return errors.New("invalid login URL")
			}
			prompted = true
			listener.OnOpenURL(status.AuthURL, "")
		}
		select {
		case <-ctx.Done():
			if parent.Err() != nil {
				return parent.Err()
			}
			return errors.New("tailscale_login_timeout")
		case <-ticker.C:
		}
	}
}

func Stop() error {
	current.Lock()
	defer current.Unlock()
	if current.server == nil {
		return nil
	}
	current.proxy.Close()
	err := current.server.Close()
	setSource(nil)
	current.proxy, current.server = nil, nil
	return err
}

func AccessNodes() (string, error) {
	current.Lock()
	defer current.Unlock()
	if current.server == nil {
		return "", errors.New("tunnel not running")
	}
	client, err := current.server.LocalClient()
	if err != nil {
		return "", err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	status, err := client.Status(ctx)
	if err != nil {
		return "", err
	}
	nodes := make([]map[string]any, 0, len(status.Peer))
	for _, peer := range status.Peer {
		var ip, ipv6 string
		for _, addr := range peer.TailscaleIPs {
			if addr.Is4() {
				ip = addr.String()
			} else if addr.Is6() {
				ipv6 = addr.String()
			}
		}
		if ip == "" {
			continue
		}
		name := strings.TrimSuffix(peer.DNSName, ".")
		if name == "" {
			name = peer.HostName
		}
		node := map[string]any{"name": name, "ip": ip, "ipv6": ipv6, "connected": peer.Online}
		// A DERP region alone doesn't imply an active relayed session.
		if peer.Active && (peer.CurAddr != "" || peer.PeerRelay != "" || peer.Relay != "") {
			node["relayed"] = peer.CurAddr == ""
		}
		nodes = append(nodes, node)
	}
	data, err := json.Marshal(nodes)
	return string(data), err
}
