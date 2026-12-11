package core

import "net"

// primaryMAC returns the hardware address of the network card that has a usable LAN address,
// so other devices can wake this PC later with a Wake-on-LAN packet.
func primaryMAC() string {
	ifs, err := net.Interfaces()
	if err != nil {
		return ""
	}
	for _, in := range ifs {
		if in.Flags&net.FlagUp == 0 || in.Flags&net.FlagLoopback != 0 || len(in.HardwareAddr) != 6 {
			continue
		}
		addrs, _ := in.Addrs()
		for _, a := range addrs {
			if ipn, ok := a.(*net.IPNet); ok && ipn.IP.To4() != nil && !ipn.IP.IsLinkLocalUnicast() {
				return in.HardwareAddr.String()
			}
		}
	}
	return ""
}
