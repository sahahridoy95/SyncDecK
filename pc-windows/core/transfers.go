package core

import (
	"sync"
	"sync/atomic"
)

// Transfer is one row in the dashboard's transfer queue.
type Transfer struct {
	ID     int    `json:"id"`
	Name   string `json:"name"`
	Peer   string `json:"peer"`
	Dir    string `json:"dir"` // "down" = receiving, "up" = sending
	Total  int64  `json:"total"`
	Done   int64  `json:"done"`
	Status string `json:"status"` // active | done | error
	Err    string `json:"err,omitempty"`
}

type Transfers struct {
	mu   sync.Mutex
	next int
	list []*Transfer
}

func (t *Transfers) Add(name, peer, dir string, total int64) *Transfer {
	t.mu.Lock()
	defer t.mu.Unlock()
	t.next++
	x := &Transfer{ID: t.next, Name: name, Peer: peer, Dir: dir, Total: total, Status: "active"}
	t.list = append(t.list, x)
	if len(t.list) > 20 {
		t.list = t.list[len(t.list)-20:]
	}
	return x
}

func (t *Transfers) Progress(x *Transfer, n int) { atomic.AddInt64(&x.Done, int64(n)) }

func (t *Transfers) Finish(x *Transfer, err error) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if err != nil {
		x.Status, x.Err = "error", err.Error()
	} else {
		x.Status = "done"
	}
}

func (t *Transfers) List() []Transfer {
	t.mu.Lock()
	defer t.mu.Unlock()
	out := make([]Transfer, 0, len(t.list))
	for i := len(t.list) - 1; i >= 0; i-- {
		x := *t.list[i]
		x.Done = atomic.LoadInt64(&t.list[i].Done)
		out = append(out, x)
	}
	return out
}
