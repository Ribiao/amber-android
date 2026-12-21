// Package tunnel is Amber's single gomobile entry point. Each request keeps
// its own engine for its entire lifetime, even after the UI changes profile.
package tunnel

import (
	"context"
	"errors"

	"github.com/Ribiao/amber-android/tunnel/engines/netbird"
	"github.com/Ribiao/amber-android/tunnel/engines/tailscale"
)

type StatusListener interface {
	NetworkInfo() string
	SystemProxy(origin string) string
	OnStatusChanged(state, detail string)
	OnOpenURL(url, userCode string)
}

type StartRequest struct {
	ctx    context.Context
	cancel context.CancelFunc
	start  func(context.Context, string, StatusListener) (int32, error)
	nodes  func() (string, error)
	stop   func() error
}

func NewStartRequest(engine string) (*StartRequest, error) {
	r := &StartRequest{}
	switch engine {
	case "netbird":
		r.start = func(ctx context.Context, cfg string, listener StatusListener) (int32, error) {
			return netbird.Start(ctx, cfg, listener)
		}
		r.nodes, r.stop = netbird.AccessNodes, netbird.Stop
	case "tailscale":
		r.start = func(ctx context.Context, cfg string, listener StatusListener) (int32, error) {
			return tailscale.Start(ctx, cfg, listener)
		}
		r.nodes, r.stop = tailscale.AccessNodes, tailscale.Stop
	default:
		return nil, errors.New("unknown network engine")
	}
	r.ctx, r.cancel = context.WithCancel(context.Background())
	return r, nil
}

// A Binder cancellation must not wait for an SDK lock or another login.
func (r *StartRequest) Cancel() { r.cancel() }

func (r *StartRequest) Start(configJSON string, listener StatusListener) (int32, error) {
	defer r.cancel()
	if err := r.ctx.Err(); err != nil {
		return 0, err
	}
	if listener == nil {
		return 0, errors.New("missing network listener")
	}
	return r.start(r.ctx, configJSON, listener)
}

func (r *StartRequest) AccessNodes() (string, error) { return r.nodes() }

func (r *StartRequest) Stop() error {
	r.Cancel()
	return r.stop()
}
