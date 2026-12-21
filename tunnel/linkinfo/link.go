// Package linkinfo connects the Android link snapshot to NetBird's ICE discovery.
package linkinfo

import (
	"encoding/json"
	"net"
	"sync"

	"github.com/pion/transport/v3"
)

type Source interface{ NetworkInfo() string }

var active struct {
	sync.RWMutex
	source Source
}

func SetSource(source Source) {
	active.Lock()
	active.source = source
	active.Unlock()
}

func Interfaces() ([]*transport.Interface, error) {
	active.RLock()
	source := active.source
	active.RUnlock()
	if source == nil {
		return nil, nil
	}
	var link struct {
		Name      string
		Index     int
		MTU       int
		Addresses []string
	}
	if err := json.Unmarshal([]byte(source.NetworkInfo()), &link); err != nil {
		return nil, err
	}
	if link.Name == "" {
		return nil, nil
	}
	iface := transport.NewInterface(net.Interface{
		Name: link.Name, Index: link.Index, MTU: link.MTU, Flags: net.FlagUp | net.FlagRunning,
	})
	found := false
	for _, cidr := range link.Addresses {
		ip, subnet, err := net.ParseCIDR(cidr)
		if err != nil || !ip.IsGlobalUnicast() {
			continue
		}
		subnet.IP = ip
		iface.AddAddress(subnet)
		found = true
	}
	if !found {
		return nil, nil
	}
	return []*transport.Interface{iface}, nil
}
