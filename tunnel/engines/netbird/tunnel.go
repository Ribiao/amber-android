package netbird

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/Ribiao/amber-android/tunnel/linkinfo"
	"github.com/Ribiao/amber-android/tunnel/proxy"

	nbandroid "github.com/netbirdio/netbird/client/android"
	embed "github.com/netbirdio/netbird/client/embed"
)

type StatusListener interface {
	NetworkInfo() string
	SystemProxy(origin string) string
	OnStatusChanged(state string, detail string)
	OnOpenURL(url string, userCode string)
}

type Config struct {
	ManagementURL   string            `json:"managementUrl"`
	DeviceName      string            `json:"deviceName"`
	ConfigPath      string            `json:"configPath"`
	StatePath       string            `json:"statePath"`
	Hosts           map[string]string `json:"hosts"`
	Networks        []string          `json:"networks"`
	LazyConnections bool              `json:"lazyConnections"`
}

var runtime struct {
	sync.Mutex
	client   *embed.Client
	proxy    *proxy.Server
	listener StatusListener
	state    string
	detail   string
}

type loginResultListener struct {
	result chan error
}

func (l *loginResultListener) OnSuccess() {
	l.result <- nil
}

func (l *loginResultListener) OnError(err error) {
	l.result <- err
}

type loginURLOpener struct {
	listener StatusListener
}

func (o *loginURLOpener) Open(url string, userCode string) {
	o.listener.OnOpenURL(url, userCode)
}

func (o *loginURLOpener) OnLoginSuccess() {}

func Start(ctx context.Context, configJSON string, listener StatusListener) (int32, error) {
	if err := ctx.Err(); err != nil {
		return 0, err
	}
	runtime.Lock()
	defer runtime.Unlock()
	if runtime.client != nil {
		return 0, errors.New("tunnel is already running")
	}
	var config Config
	if err := json.Unmarshal([]byte(configJSON), &config); err != nil {
		return 0, fmt.Errorf("decode config: %w", err)
	}
	if strings.TrimSpace(config.ManagementURL) == "" {
		return 0, errors.New("management URL is required")
	}
	if config.ConfigPath == "" {
		return 0, errors.New("config path is required for account login")
	}
	if err := os.MkdirAll(filepath.Dir(config.ConfigPath), 0700); err != nil {
		return 0, fmt.Errorf("create config directory: %w", err)
	}
	if config.StatePath != "" {
		if err := os.MkdirAll(filepath.Dir(config.StatePath), 0700); err != nil {
			return 0, fmt.Errorf("create state directory: %w", err)
		}
	}
	if config.DeviceName == "" {
		config.DeviceName = "Amber Android"
	}
	// Keep optional metrics push off regardless of the management default.
	if err := os.Setenv("NB_METRICS_PUSH_ENABLED", "false"); err != nil {
		return 0, err
	}
	_ = os.Setenv("NB_USE_NETSTACK_MODE", "true")
	_ = os.Setenv("NB_NETSTACK_SKIP_PROXY", "true")
	_ = os.Setenv("NB_SOCKS5_LISTENER_ADDRESS", "127.0.0.1")
	runtime.listener = listener
	linkinfo.SetSource(listener)
	defer func() {
		if runtime.client == nil {
			linkinfo.SetSource(nil)
			runtime.listener = nil
		}
	}()
	setStatus("connecting", "checking_login")

	if err := login(ctx, config); err != nil {
		setStatus("error", err.Error())
		return 0, fmt.Errorf("NetBird login: %w", err)
	}
	setStatus("connecting", "starting_tunnel")
	privateKey, err := readPrivateKey(config.ConfigPath)
	if err != nil {
		setStatus("error", err.Error())
		return 0, err
	}

	lazy := config.LazyConnections
	client, err := embed.New(embed.Options{
		DeviceName:            config.DeviceName,
		PrivateKey:            privateKey,
		ManagementURL:         config.ManagementURL,
		ConfigPath:            config.ConfigPath,
		StatePath:             config.StatePath,
		LogLevel:              "warn",
		DisableIPv6:           true,
		BlockInbound:          true,
		BlockLANAccess:        true,
		LazyConnectionEnabled: &lazy,
	})
	if err != nil {
		setStatus("error", err.Error())
		return 0, fmt.Errorf("create NetBird client: %w", err)
	}
	startContext, cancel := context.WithTimeout(ctx, 45*time.Second)
	err = client.Start(startContext)
	cancel()
	if err != nil {
		setStatus("error", err.Error())
		return 0, fmt.Errorf("start NetBird: %w", err)
	}

	proxyServer, err := proxy.ListenWithSystemProxy(client, config.Hosts, config.Networks, listener.SystemProxy)
	if err != nil {
		stopContext, stopCancel := context.WithTimeout(context.Background(), 10*time.Second)
		_ = client.Stop(stopContext)
		stopCancel()
		setStatus("error", err.Error())
		return 0, fmt.Errorf("start local proxy: %w", err)
	}
	runtime.client = client
	runtime.proxy = proxyServer
	setStatus("connected", fmt.Sprintf("127.0.0.1:%d", proxyServer.Port()))
	return int32(proxyServer.Port()), nil
}

func login(ctx context.Context, config Config) error {
	auth, err := nbandroid.NewAuth(config.ConfigPath, config.ManagementURL, nil)
	if err != nil {
		return fmt.Errorf("create authenticator: %w", err)
	}
	// The Android build adds this adapter to its private NetBird copy.
	if scoped, ok := any(auth).(interface {
		WithContext(context.Context) *nbandroid.Auth
	}); ok {
		auth = scoped.WithContext(ctx)
	}
	result := make(chan error, 1)
	auth.Login(
		&loginResultListener{result: result},
		&loginURLOpener{listener: runtime.listener},
		false,
	)
	select {
	case err := <-result:
		return err
	case <-ctx.Done():
		return ctx.Err()
	}
}

func readPrivateKey(configPath string) (string, error) {
	contents, err := os.ReadFile(configPath)
	if err != nil {
		return "", fmt.Errorf("read NetBird config: %w", err)
	}
	var config struct {
		PrivateKey string
	}
	if err := json.Unmarshal(contents, &config); err != nil {
		return "", fmt.Errorf("decode NetBird config: %w", err)
	}
	if config.PrivateKey == "" {
		return "", errors.New("NetBird config has no private key")
	}
	return config.PrivateKey, nil
}

type accessNode struct {
	Name      string   `json:"name"`
	IP        string   `json:"ip"`
	IPv6      string   `json:"ipv6"`
	Connected bool     `json:"connected"`
	Routes    []string `json:"routes"`
	Relayed   bool     `json:"relayed"`
	LatencyMS int64    `json:"latencyMs,omitempty"`
}

func AccessNodes() (string, error) {
	runtime.Lock()
	defer runtime.Unlock()
	if runtime.client == nil {
		return "", errors.New("tunnel is not running")
	}
	status, err := runtime.client.Status()
	if err != nil {
		return "", fmt.Errorf("get NetBird status: %w", err)
	}
	nodes := make([]accessNode, 0, len(status.Peers))
	for _, peer := range status.Peers {
		peerRoutes := peer.GetRoutes()
		routes := make([]string, 0, len(peerRoutes))
		for route := range peerRoutes {
			routes = append(routes, route)
		}
		nodes = append(nodes, accessNode{
			Name:      peer.FQDN,
			IP:        peer.IP,
			IPv6:      peer.IPv6,
			Connected: peer.ConnStatus == embed.PeerStatusConnected,
			Routes:    routes,
			Relayed:   peer.Relayed,
			LatencyMS: peer.Latency.Milliseconds(),
		})
	}
	payload, err := json.Marshal(nodes)
	if err != nil {
		return "", fmt.Errorf("encode access nodes: %w", err)
	}
	return string(payload), nil
}

func Stop() error {
	runtime.Lock()
	defer runtime.Unlock()
	defer func() { linkinfo.SetSource(nil); runtime.listener = nil }()
	if runtime.proxy != nil {
		runtime.proxy.Close()
		runtime.proxy = nil
	}
	if runtime.client != nil {
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		err := runtime.client.Stop(ctx)
		cancel()
		runtime.client = nil
		setStatus("stopped", "")
		if err != nil {
			return err
		}
	} else {
		setStatus("stopped", "")
	}
	return nil
}

func Status() string {
	runtime.Lock()
	defer runtime.Unlock()
	if runtime.state == "" {
		return "stopped"
	}
	return runtime.state
}

func StatusDetail() string {
	runtime.Lock()
	defer runtime.Unlock()
	return runtime.detail
}

func CoreVersion() string {
	return "0.85.1"
}

func setStatus(state string, detail string) {
	runtime.state = state
	runtime.detail = detail
	if runtime.listener != nil {
		runtime.listener.OnStatusChanged(state, detail)
	}
}
