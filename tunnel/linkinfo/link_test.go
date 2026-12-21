package linkinfo

import "testing"

type snapshot string

func (s snapshot) NetworkInfo() string { return string(s) }

func TestActiveLink(t *testing.T) {
	defer SetSource(nil)
	SetSource(snapshot(`{"name":"wlan0","index":5,"mtu":1500,"addresses":["192.168.1.52/24","fe80::a/64","bad"]}`))
	links, err := Interfaces()
	if err != nil || len(links) != 1 || links[0].Name != "wlan0" {
		t.Fatalf("links %v: %v", links, err)
	}
	addresses, err := links[0].Addrs()
	if err != nil || len(addresses) != 1 || addresses[0].String() != "192.168.1.52/24" {
		t.Fatalf("addresses %v: %v", addresses, err)
	}
	SetSource(snapshot(`{}`))
	if links, err = Interfaces(); err != nil || len(links) != 0 {
		t.Fatalf("stale link %v: %v", links, err)
	}
}
