package core

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"sync"
)

// Peer is a trusted (already paired) device.
type Peer struct {
	ID    string `json:"id"`
	Name  string `json:"name"`
	Type  string `json:"type"`
	Token string `json:"token"`
}

// Config is saved locally as JSON. Nothing is ever sent to the cloud.
type Config struct {
	mu         sync.Mutex
	path       string
	DeviceID   string          `json:"deviceId"`
	DeviceName string          `json:"deviceName"`
	Peers      map[string]Peer `json:"peers"`
	// SpeedCap: "auto", "10", "25" or "unlimited" (applied in Milestone 2).
	SpeedCap string `json:"speedCap"`
	// Shares are the folders this PC offers to paired devices.
	Shares []string `json:"shares"`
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
	c := &Config{path: path, Peers: map[string]Peer{}, SpeedCap: "auto"}
	if data, err := os.ReadFile(path); err == nil {
		_ = json.Unmarshal(data, c)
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
	return ok && token != "" && p.Token == token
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
