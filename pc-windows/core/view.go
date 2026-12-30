package core

import "time"

// askView remembers that a device wants its screen shown here and opens the dashboard.
func (a *App) askView(id string) {
	a.viewMu.Lock()
	a.viewReq = id
	open := time.Since(a.viewSeen) > 5*time.Second // no dashboard window is asking right now
	a.viewMu.Unlock()
	if open && a.ShowUI != nil {
		go a.ShowUI()
	}
}

// takeView returns the waiting request once.
func (a *App) takeView() string {
	a.viewMu.Lock()
	defer a.viewMu.Unlock()
	a.viewSeen = time.Now()
	id := a.viewReq
	a.viewReq = ""
	return id
}
