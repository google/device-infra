package session

import (
	"errors"
	"sync"
)

var (
	// ErrNotFound is returned when a session is not found.
	ErrNotFound = errors.New("session not found")
)

// Outcome says what Claim did with a request for a session.
type Outcome int

const (
	// Created means that the key was free and now has the new session.
	Created Outcome = iota
	// Kept means that the key keeps its session, which is alive and has the
	// same value as the new one.
	Kept
	// Replaced means that the key now has the new session in place of its
	// earlier one, which was dead or had another value.
	Replaced
	// Rejected means that the key keeps its session, which is still being
	// established: the new session has lost the race for the key.
	Rejected
)

// String returns the name of the outcome.
func (o Outcome) String() string {
	switch o {
	case Created:
		return "created"
	case Kept:
		return "kept"
	case Replaced:
		return "replaced"
	case Rejected:
		return "rejected"
	}
	return "unknown"
}

// keySlot is what the Manager keeps for a key: the session that has the key,
// and whether the request that created that session still holds the key.
type keySlot struct {
	// id is the ID of the session of the key.
	id string
	// pending is set from the Claim that gave the key to the session until
	// its Commit: the request that created the session is establishing its
	// first conduits, and every other request for the key is rejected.
	pending bool
}

// Manager stores the sessions of a dialer, at most one for each key, and
// maintains an index for fast lookup by conduit ID. It owns the keys: which
// session has a key, and whether the request that created that session still
// holds it. A Session knows only its conduits and whether it is alive.
//
// The Manager takes the lock of a Session while it holds its own, never the
// other way round.
type Manager struct {
	mu               sync.RWMutex
	sessions         map[string]*Session
	conduitToSession map[string]string // Fast lookup: conduitID -> sessionID
	// byKey holds the slot of each key. A key has a slot from the moment a
	// request claims it until its session is removed or replaced.
	byKey map[Key]keySlot
}

// NewManager creates a new Manager.
func NewManager() *Manager {
	return &Manager{
		sessions:         make(map[string]*Session),
		conduitToSession: make(map[string]string),
		byKey:            make(map[Key]keySlot),
	}
}

// Claim asks for the key of s on behalf of s, in one step, and registers the
// onAdd and onReplace callbacks of a session that it tracks:
//
//   - The key is free: s gets it (Created).
//   - The key is pending, held by the request that created its session: that
//     session keeps the key, whatever state it is in, and s is not tracked
//     (Rejected).
//   - The session of the key is alive and has the same value as s: it keeps
//     the key, and s is not tracked (Kept).
//   - Otherwise s gets the key, and the earlier session, which is dead or
//     has another value, leaves the manager (Replaced). The caller closes
//     the earlier session and its conduits.
//
// A key that s gets is pending until Commit(s.ID), or until s is removed.
// Claim returns the other session of the key, or nil for Created.
func (m *Manager) Claim(s *Session) (Outcome, *Session) {
	m.mu.Lock()
	defer m.mu.Unlock()
	slot, ok := m.byKey[s.Key()]
	if !ok {
		m.add(s)
		return Created, nil
	}
	cur := m.sessions[slot.id]
	if slot.pending {
		// The first request still owns the key, whatever the new one asks
		// for. The state of cur is not looked at.
		return Rejected, cur
	}
	if cur.Alive() && SameValue(cur.Meta, s.Meta) {
		return Kept, cur
	}
	m.remove(cur)
	m.add(s)
	return Replaced, cur
}

// Commit ends the hold of the request that created the session id on the key
// of that session, and reports whether it did. From then on a request with
// the same value gets the session, and one with another value replaces it.
//
// Commit does nothing and reports false if the manager does not have the
// session, if the key is not pending, or if the session is not alive: it
// lost a conduit for good while it was being established, or it is closed,
// as when the dialer shuts down. The key then stays as it is; a key that is
// pending stays so until the session is removed.
func (m *Manager) Commit(id string) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	s, ok := m.sessions[id]
	if !ok {
		return false
	}
	key := s.Key()
	slot := m.byKey[key]
	if !slot.pending || !s.Alive() {
		return false
	}
	slot.pending = false
	m.byKey[key] = slot
	return true
}

// add tracks s under its key, which is pending from here on. The caller
// holds m.mu.
func (m *Manager) add(s *Session) {
	m.sessions[s.ID] = s
	m.byKey[s.Key()] = keySlot{id: s.ID, pending: true}
	for _, cid := range s.Conduits() {
		m.conduitToSession[cid] = s.ID
	}

	// Register the update callbacks to automatically keep index in sync.
	s.onAdd = func(id string) {
		m.mu.Lock()
		defer m.mu.Unlock()
		// If the session has been removed from the manager, do not update the conduit index.
		if _, ok := m.sessions[s.ID]; !ok {
			return
		}
		m.conduitToSession[id] = s.ID
	}
	s.onReplace = func(oldID, newID string) {
		m.mu.Lock()
		defer m.mu.Unlock()
		// The old conduit is gone in any case. Remove may have run since the
		// session replaced it, and then no longer found it in the session.
		if m.conduitToSession[oldID] == s.ID {
			delete(m.conduitToSession, oldID)
		}
		// If the session has been removed from the manager, do not update the conduit index.
		if _, ok := m.sessions[s.ID]; !ok {
			return
		}
		m.conduitToSession[newID] = s.ID
	}
}

// Session retrieves a session by its unique ID.
func (m *Manager) Session(id string) (*Session, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	s, ok := m.sessions[id]
	if !ok {
		return nil, ErrNotFound
	}
	return s, nil
}

// Sessions returns the sessions of the manager.
func (m *Manager) Sessions() []*Session {
	m.mu.RLock()
	defer m.mu.RUnlock()
	sessions := make([]*Session, 0, len(m.sessions))
	for _, s := range m.sessions {
		sessions = append(sessions, s)
	}
	return sessions
}

// FindByConduitID performs an O(1) lookup to find the session owning the given conduit ID.
func (m *Manager) FindByConduitID(conduitID string) (*Session, bool) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	sessionID, ok := m.conduitToSession[conduitID]
	if !ok {
		return nil, false
	}
	s, ok := m.sessions[sessionID]
	return s, ok
}

// Remove deletes the session from the manager and clears the index. The key
// of the session becomes free. A session that was replaced has left the
// manager already: Remove with its ID returns ErrNotFound, and does not touch
// the session that replaced it.
func (m *Manager) Remove(id string) error {
	m.mu.Lock()
	defer m.mu.Unlock()

	s, ok := m.sessions[id]
	if !ok {
		return ErrNotFound
	}
	m.remove(s)
	return nil
}

// remove deletes s, its key and its index entries. The caller holds m.mu.
func (m *Manager) remove(s *Session) {
	delete(m.sessions, s.ID)
	delete(m.byKey, s.Key())
	for _, cid := range s.Conduits() {
		delete(m.conduitToSession, cid)
	}
}
