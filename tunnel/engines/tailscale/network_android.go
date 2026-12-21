package tailscale

import (
	"encoding/json"
	"net"

	"tailscale.com/net/netmon"
)

// Android restricts net.Interfaces. Ask ConnectivityManager for the active link
// every time tsnet samples network state, including after a Wi-Fi change.
func init() {
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) {
		network.RLock()
		source := network.source
		network.RUnlock()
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
		netmon.UpdateLastKnownDefaultRouteInterface(link.Name)
		if link.Name == "" {
			return nil, nil
		}
		addresses := make([]net.Addr, 0, len(link.Addresses))
		for _, ip := range link.Addresses {
			addr, subnet, err := net.ParseCIDR(ip)
			if err == nil {
				subnet.IP = addr
				addresses = append(addresses, subnet)
			}
		}
		return []netmon.Interface{{
			Interface: &net.Interface{Index: link.Index, Name: link.Name, MTU: link.MTU, Flags: net.FlagUp | net.FlagRunning},
			AltAddrs:  addresses,
		}}, nil
	})
}
