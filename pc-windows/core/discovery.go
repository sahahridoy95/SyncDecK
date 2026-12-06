package core

import (
	"encoding/json"
	"fmt"
	"net"
	"sort"
	"sync"
	"time"
)

const (
	UDPPort   = 45454 // discovery
	HTTPPort  = 45455 // pairing / API (files + streaming arrive in Milestone 2)
	protoVer  = 1
	onlineFor = 8 * time.Second
)

type Self struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	Type string `json:"type"` // pc | phone | tv
}

type Device struct {
	ID       string    `json:"id"`
	Name     string    `json:"name"`
	Type     string    `json:"type"`
	IP       string    `json:"ip"`
	Port     int       `json:"port"`
	LastSeen time.Time `json:"-"`
}

type beacon struct {
	T    string `json:"t"` // "probe" or "hello"
	V    int    `json:"v"`
	ID   string `json:"id"`
	Name string `json:"name"`
	Type string `json:"type"`
	Port int    `json:"port"`
}

// Discovery announces this device over UDP broadcast and listens for others.
type Discovery struct {
	self     Self
	udpPort  int
	httpPort int
	mu       sync.Mutex
	devices  map[string]*Device
	conn     net.PacketConn
	stop     chan struct{}
	once     sync.Once
	// Mute, when set and true, stops announcing (switched off / quiet hours).
	Mute func() bool
}

func NewDiscovery(self Self, udpPort, httpPort int) *Discovery {
	return &Discovery{self: self, udpPort: udpPort, httpPort: httpPort,
		devices: map[string]*Device{}, stop: make(chan struct{})}
}

func (d *Discovery) Start() error {
	conn, err := net.ListenPacket("udp4", fmt.Sprintf(":%d", d.udpPort))
	if err != nil {
		return err
	}
	d.conn = conn
	go d.listen()
	go d.announce()
	return nil
}

func (d *Discovery) Stop() {
	d.once.Do(func() {
		close(d.stop)
		if d.conn != nil {
			d.conn.Close()
		}
	})
}

func (d *Discovery) msg(t string) []byte {
	b, _ := json.Marshal(beacon{T: t, V: protoVer, ID: d.self.ID, Name: d.self.Name, Type: d.self.Type, Port: d.httpPort})
	return b
}

func broadcastAddrs() []net.IP {
	out := []net.IP{net.IPv4bcast}
	ifs, _ := net.Interfaces()
	for _, ifc := range ifs {
		if ifc.Flags&net.FlagUp == 0 || ifc.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, _ := ifc.Addrs()
		for _, a := range addrs {
			ipn, ok := a.(*net.IPNet)
			if !ok {
				continue
			}
			ip4 := ipn.IP.To4()
			if ip4 == nil || len(ipn.Mask) != 4 && len(ipn.Mask) != 16 {
				continue
			}
			mask := ipn.Mask
			if len(mask) == 16 {
				mask = mask[12:]
			}
			b := make(net.IP, 4)
			for i := 0; i < 4; i++ {
				b[i] = ip4[i] | ^mask[i]
			}
			out = append(out, b)
		}
	}
	return out
}

func (d *Discovery) broadcast(t string) {
	if d.Mute != nil && d.Mute() {
		return
	}
	data := d.msg(t)
	for _, ip := range broadcastAddrs() {
		_, _ = d.conn.WriteTo(data, &net.UDPAddr{IP: ip, Port: d.udpPort})
	}
}

func (d *Discovery) announce() {
	// quick burst so peers show up in about a second
	for _, w := range []time.Duration{0, 150 * time.Millisecond, 400 * time.Millisecond} {
		select {
		case <-d.stop:
			return
		case <-time.After(w):
		}
		d.broadcast("probe")
	}
	tk := time.NewTicker(2 * time.Second)
	defer tk.Stop()
	for {
		select {
		case <-d.stop:
			return
		case <-tk.C:
			d.broadcast("hello")
		}
	}
}

func (d *Discovery) listen() {
	buf := make([]byte, 2048)
	for {
		n, addr, err := d.conn.ReadFrom(buf)
		if err != nil {
			select {
			case <-d.stop:
				return
			default:
				time.Sleep(100 * time.Millisecond)
				continue
			}
		}
		var b beacon
		if json.Unmarshal(buf[:n], &b) != nil || b.ID == "" || b.ID == d.self.ID || b.V != protoVer {
			continue
		}
		ua, ok := addr.(*net.UDPAddr)
		if !ok {
			continue
		}
		d.mu.Lock()
		d.devices[b.ID] = &Device{ID: b.ID, Name: b.Name, Type: b.Type, IP: ua.IP.String(), Port: b.Port, LastSeen: time.Now()}
		d.mu.Unlock()
		if b.T == "probe" {
			_, _ = d.conn.WriteTo(d.msg("hello"), &net.UDPAddr{IP: ua.IP, Port: d.udpPort})
		}
	}
}

// Online returns devices seen in the last few seconds.
func (d *Discovery) Online() []Device {
	d.mu.Lock()
	defer d.mu.Unlock()
	var out []Device
	for _, v := range d.devices {
		if time.Since(v.LastSeen) < onlineFor {
			out = append(out, *v)
		}
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Name < out[j].Name })
	return out
}

func (d *Discovery) Find(id string) (Device, bool) {
	d.mu.Lock()
	defer d.mu.Unlock()
	v, ok := d.devices[id]
	if !ok {
		return Device{}, false
	}
	return *v, true
}
