package core

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"sync"
)

// Peer is a trusted (already paired) device.
type Peer struct {
	ID    string `json:"id"`
	Name  string `json:"name"`
	Type  string `json:"type"`
	Token string `json:"token"`
	Nick  string `json:"nick,omitempty"`  // name chosen by the user
	Color string `json:"color,omitempty"` // accent colour chosen by the user (#RRGGBB)
	Level string `json:"level,omitempty"` // what this device may do here: all (default), files, view
}

// Config is saved locally as JSON. Nothing is ever sent to the cloud.
type Config struct {
	Pins       []string `json:"pins,omitempty"` // clipboard texts the user pinned
	mu         sync.Mutex
	path       string
	DeviceID   string          `json:"deviceId"`
	DeviceName string          `json:"deviceName"`
	AutoBuild  int             `json:"autoBuild"`
	Peers      map[string]Peer `json:"peers"`
	// SpeedCap: "auto", "10", "25" or "unlimited" (applied in Milestone 2).
	SpeedCap string `json:"speedCap"`
	// Shares are the folders this PC offers to paired devices.
	Shares []string `json:"shares"`
	// Look and behaviour.
	Mode   string `json:"mode"`   // "auto" | "dark" | "light"
	Accent string `json:"accent"` // "cyan" | "green" | "violet" | "orange" | "blue"
	// Manual off switch and a daily quiet window (SchedOn).
	Paused    bool   `json:"paused"`
	SchedOn   bool   `json:"schedOn"`
	SchedFrom string `json:"schedFrom"` // "23:00"
	SchedTo   string `json:"schedTo"`   // "07:00"
	// Sharing services (FTP, WebDAV, DLNA): password for sign-in and whether other devices may change files.
	SvcPass  string `json:"svcPass"`
	SvcWrite bool   `json:"svcWrite"`
	// Game pad: logical button -> key name.
	PadKeys map[string]string `json:"padKeys"`
}

// Update changes settings under the lock and saves.
func (c *Config) Update(f func(c *Config)) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	f(c)
	return c.saveLocked()
}

func randHex(n int) string {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)
}

// configPath: portable mode if a file named "syncdeck-portable" sits next to the exe.
func configPath() string {
	if exe, err := os.Executable(); err == nil {
		dir := filepath.Dir(exe)
		if _, err := os.Stat(filepath.Join(dir, "syncdeck-portable")); err == nil {
			return filepath.Join(dir, "syncdeck-config.json")
		}
	}
	base, err := os.UserConfigDir()
	if err != nil {
		base = "."
	}
	return filepath.Join(base, "SyncDecK", "config.json")
}

func LoadConfig() (*Config, error) { return LoadConfigFrom(configPath()) }

func LoadConfigFrom(path string) (*Config, error) {
	c := &Config{path: path, Peers: map[string]Peer{}, SpeedCap: "auto", Mode: "auto", Accent: "cyan", SchedFrom: "23:00", SchedTo: "07:00"}
	if data, err := os.ReadFile(path); err == nil {
		if json.Unmarshal(data, c) != nil {
			// The file is damaged: fall back to the last good copy so pairings are not lost.
			if bak, e := os.ReadFile(path + ".bak"); e == nil && json.Unmarshal(bak, c) == nil {
				_ = os.WriteFile(path, bak, 0o600)
			}
		}
		if c.Peers == nil {
			c.Peers = map[string]Peer{}
		}
	}
	changed := false
	if c.DeviceID == "" {
		c.DeviceID = randHex(8)
		changed = true
	}
	if c.DeviceName == "" {
		h, _ := os.Hostname()
		if h == "" {
			h = "Windows PC"
		}
		c.DeviceName = h
		changed = true
	}
	if changed {
		if err := c.Save(); err != nil {
			return c, err
		}
	}
	return c, nil
}

func (c *Config) Save() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.saveLocked()
}

func (c *Config) saveLocked() error {
	if err := os.MkdirAll(filepath.Dir(c.path), 0o700); err != nil {
		return err
	}
	data, err := json.MarshalIndent(c, "", "  ")
	if err != nil {
		return err
	}
	// Keep the previous valid file as the last-good copy.
	if old, err := os.ReadFile(c.path); err == nil && json.Valid(old) {
		_ = os.WriteFile(c.path+".bak", old, 0o600)
	}
	tmp := c.path + ".tmp"
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, c.path)
}

func (c *Config) AddPeer(p Peer) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.Peers[p.ID] = p
	return c.saveLocked()
}

func (c *Config) IsPaired(id string) bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	_, ok := c.Peers[id]
	return ok
}

func (c *Config) CheckToken(id, token string) bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	p, ok := c.Peers[id]
	return ok && token != "" && subtle.ConstantTimeCompare([]byte(p.Token), []byte(token)) == 1
}

// PeerLevel is what a paired device may do here. Unknown devices get the lowest level.
func (c *Config) PeerLevel(id string) string {
	c.mu.Lock()
	defer c.mu.Unlock()
	p, ok := c.Peers[id]
	if !ok {
		return LevelView
	}
	if p.Level == LevelFiles || p.Level == LevelView {
		return p.Level
	}
	return LevelAll
}

// PeerIDs lists the paired devices.
func (c *Config) PeerIDs() []string {
	c.mu.Lock()
	defer c.mu.Unlock()
	out := make([]string, 0, len(c.Peers))
	for id := range c.Peers {
		out = append(out, id)
	}
	return out
}

// SetPeerLevel changes what a paired device may do here.
func (c *Config) SetPeerLevel(id, level string) bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	p, ok := c.Peers[id]
	if !ok || (level != LevelAll && level != LevelFiles && level != LevelView) {
		return false
	}
	if level == LevelAll {
		level = ""
	}
	p.Level = level
	c.Peers[id] = p
	_ = c.saveLocked()
	return true
}

func (c *Config) SetSpeedCap(v string) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	switch v {
	case "auto", "10", "25", "unlimited":
		c.SpeedCap = v
		return c.saveLocked()
	}
	return os.ErrInvalid
}

func (c *Config) GetSpeedCap() string {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.SpeedCap
}

// LastAutoBuild is the newest build the app already tried to install by itself.
func (c *Config) LastAutoBuild() int {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.AutoBuild
}

// SetPeerStyle stores the nickname and colour the user picked for a paired device.
func (c *Config) SetPeerStyle(id, nick, color string) bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	p, ok := c.Peers[id]
	if !ok {
		return false
	}
	p.Nick = strings.TrimSpace(nick)
	if len(p.Nick) > 40 {
		p.Nick = p.Nick[:40]
	}
	if len(color) == 7 && color[0] == '#' {
		p.Color = color
	} else {
		p.Color = ""
	}
	c.Peers[id] = p
	_ = c.saveLocked()
	return true
}

// PeerByID returns a copy of a saved peer (zero value when unknown).
func (c *Config) PeerByID(id string) Peer {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.Peers[id]
}

// Pins returns the pinned clipboard texts.
func (c *Config) PinList() []string {
	c.mu.Lock()
	defer c.mu.Unlock()
	return append([]string(nil), c.Pins...)
}

// AddPin keeps up to 20 short texts; a repeat moves to the top.
func (c *Config) AddPin(t string) {
	t = strings.TrimSpace(t)
	if t == "" || len(t) > 2000 {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	out := []string{t}
	for _, p := range c.Pins {
		if p != t && len(out) < 20 {
			out = append(out, p)
		}
	}
	c.Pins = out
	_ = c.saveLocked()
}

func (c *Config) DelPin(i int) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if i >= 0 && i < len(c.Pins) {
		c.Pins = append(c.Pins[:i:i], c.Pins[i+1:]...)
		_ = c.saveLocked()
	}
}
