package tunnel

import (
	"context"
	"errors"
	"testing"
)

func TestExitCancelsOnlyPendingLogin(t *testing.T) {
	previous, err := NewStartRequest("netbird")
	if err != nil {
		t.Fatal(err)
	}
	next, err := NewStartRequest("tailscale")
	if err != nil {
		t.Fatal(err)
	}
	defer next.Cancel()
	previous.Cancel()
	previous.Cancel()
	if _, err := previous.Start("", nil); !errors.Is(err, context.Canceled) {
		t.Fatalf("canceled request reached configuration parsing: %v", err)
	}
	if next.ctx.Err() != nil {
		t.Fatal("canceling a previous request canceled its successor")
	}
}

type probe struct{}

func (probe) SystemProxy(string) string      { return "" }
func (probe) NetworkInfo() string            { return "{}" }
func (probe) OnStatusChanged(string, string) {}
func (probe) OnOpenURL(string, string)       {}

func TestSelectOneEngineWithoutLoggingIn(t *testing.T) {
	for _, tc := range []struct{ engine, reason string }{
		{"netbird", "management URL is required"},
		{"tailscale", "missing state directory"},
		{"netbird", "management URL is required"},
	} {
		r, err := NewStartRequest(tc.engine)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := r.Start("{}", probe{}); err == nil || err.Error() != tc.reason {
			t.Fatalf("%s dispatch: %v", tc.engine, err)
		}
		if _, err := r.AccessNodes(); err == nil {
			t.Fatal("unstarted engine returned nodes")
		}
		if err := r.Stop(); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := NewStartRequest("invalid"); err == nil {
		t.Fatal("unknown engine accepted")
	}
}
