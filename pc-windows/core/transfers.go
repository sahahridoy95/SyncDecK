package core

import (
	"errors"
	"sync"
	"sync/atomic"
	"time"
)

var errCancelled = errors.New("cancelled")

// Transfer is one row in the dashboard's transfer queue.
type Transfer struct {
	ID     int    `json:"id"`
	Name   string `json:"name"`
	Peer   string `json:"peer"`
	Dir    string `json:"dir"` // "down" = receiving, "up" = sending
	Total  int64  `json:"total"`
	Done   int64  `json:"done"`
	Status string `json:"status"` // active | paused | done | error | cancelled
	Err    string `json:"err,omitempty"`
	Speed  int64  `json:"speed"` // bytes per second, recent average
	Start  int64  `json:"start"` // unix ms

	paused    int32
	cancelled int32
	lastAt    int64 // unix ms of last speed sample
	lastDone  int64
	speed     int64
}

type Transfers struct {
	// OnDone, when set, is called after a transfer finishes successfully.
	OnDone func(dir string, bytes, ms int64)

	mu   sync.Mutex
	next int
	list []*Transfer
}

func (t *Transfers) Add(name, peer, dir string, total int64) *Transfer {
	t.mu.Lock()
	defer t.mu.Unlock()
	t.next++
	x := &Transfer{ID: t.next, Name: name, Peer: peer, Dir: dir, Total: total, Status: "active", Start: time.Now().UnixMilli()}
	t.list = append(t.list, x)
	if len(t.list) > 20 {
		t.list = t.list[len(t.list)-20:]
	}
	return x
}

// Have is how many bytes this transfer has moved so far.
func (t *Transfers) Have(x *Transfer) int64 { return atomic.LoadInt64(&x.Done) }

// Reset sets the byte counter back to zero (used when a download has to start over).
func (t *Transfers) Reset(x *Transfer) { atomic.StoreInt64(&x.Done, 0) }

func (t *Transfers) Progress(x *Transfer, n int) { atomic.AddInt64(&x.Done, int64(n)) }

// Gate blocks while the transfer is paused and fails once it is cancelled.
// Readers call it before every chunk, so pause and cancel react within a moment.
func (t *Transfers) Gate(x *Transfer) error {
	for atomic.LoadInt32(&x.paused) == 1 {
		if atomic.LoadInt32(&x.cancelled) == 1 {
			break
		}
		time.Sleep(150 * time.Millisecond)
	}
	if atomic.LoadInt32(&x.cancelled) == 1 {
		return errCancelled
	}
	return nil
}

// Control applies pause / resume / cancel / clear to one transfer.
func (t *Transfers) Control(id int, action string) bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	for i, x := range t.list {
		if x.ID != id {
			continue
		}
		active := x.Status == "active" || x.Status == "paused"
		switch action {
		case "pause":
			if active {
				atomic.StoreInt32(&x.paused, 1)
				x.Status = "paused"
			}
		case "resume":
			if active {
				atomic.StoreInt32(&x.paused, 0)
				x.Status = "active"
			}
		case "cancel":
			if active {
				atomic.StoreInt32(&x.cancelled, 1)
				atomic.StoreInt32(&x.paused, 0)
			}
		case "clear":
			if !active {
				t.list = append(t.list[:i], t.list[i+1:]...)
			}
		default:
			return false
		}
		return true
	}
	return false
}

// ClearFinished drops every row that is no longer running.
func (t *Transfers) ClearFinished() {
	t.mu.Lock()
	defer t.mu.Unlock()
	keep := t.list[:0]
	for _, x := range t.list {
		if x.Status == "active" || x.Status == "paused" {
			keep = append(keep, x)
		}
	}
	t.list = keep
}

func (t *Transfers) Finish(x *Transfer, err error) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if err == errCancelled || atomic.LoadInt32(&x.cancelled) == 1 {
		x.Status, x.Err = "cancelled", "cancelled"
	} else if err != nil {
		x.Status, x.Err = "error", err.Error()
	} else {
		x.Status = "done"
		if t.OnDone != nil {
			t.OnDone(x.Dir, atomic.LoadInt64(&x.Done), time.Now().UnixMilli()-x.Start)
		}
	}
}

func (t *Transfers) List() []Transfer {
	t.mu.Lock()
	defer t.mu.Unlock()
	out := make([]Transfer, 0, len(t.list))
	for i := len(t.list) - 1; i >= 0; i-- {
		src := t.list[i]
		done := atomic.LoadInt64(&src.Done)
		now := time.Now().UnixMilli()
		if src.Status == "active" && now-src.lastAt >= 800 {
			if src.lastAt > 0 {
				src.speed = (done - src.lastDone) * 1000 / (now - src.lastAt)
			}
			src.lastAt, src.lastDone = now, done
		}
		x := Transfer{ID: src.ID, Name: src.Name, Peer: src.Peer, Dir: src.Dir, Total: src.Total,
			Done: done, Status: src.Status, Err: src.Err, Start: src.Start}
		if src.Status == "active" {
			x.Speed = src.speed
		}
		out = append(out, x)
	}
	return out
}
