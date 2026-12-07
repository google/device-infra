// Package session defines the state of a persistent conduit session.
package session

import (
	"context"
	"fmt"
	"sync"

	"google.golang.org/protobuf/proto"

	dconpb "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dconpb"
)

// Key names the entry point of a session, which only one session may own at
// a time:
//
//   - A reverse session's entry point is on the acceptor, under the name
//     <server_name>.<instance_id>.dcon in the mesh, so its key is the type,
//     the instance ID and the server name.
//   - A forward session's entry point is its entry port on the dialer, so its
//     key is the type, the instance ID and the entry port.
//
// The rest of the request is the value of the session: what the entry point
// leads to. The destination is not part of the key: two sessions with
// different entry points may lead to the same destination.
//
// A Key is an opaque value: KeyOf makes it, == compares it, a map takes it
// as its key, and String prints it. Its fields are not exported, so every
// Key has the form that KeyOf gives it: a reverse key has no entry port, and
// a forward key has no server name.
type Key struct {
	conduitType dconpb.EstablishConduitRequest_ConduitType
	instanceID  string
	// serverName is set for a reverse session only.
	serverName string
	// entryPort is set for a forward session only.
	entryPort int32
}

// String returns the key in the form "REVERSE <server_name>.<instance_id>"
// or "FORWARD <instance_id>:<entry_port>", for logs and errors.
func (k Key) String() string {
	if k.conduitType == dconpb.EstablishConduitRequest_CONDUIT_TYPE_REVERSE {
		return fmt.Sprintf("REVERSE %s.%s", k.serverName, k.instanceID)
	}
	return fmt.Sprintf("FORWARD %s:%d", k.instanceID, k.entryPort)
}

// KeyOf returns the key of a session that req asks for. It is the only way
// to make a Key. The conduit type of req is FORWARD or REVERSE: the dialer
// rejects any other request before it asks for a key.
func KeyOf(req *dconpb.EstablishSessionRequest) Key {
	r := req.GetEstablishConduitRequest()
	k := Key{conduitType: r.GetType(), instanceID: r.GetInstanceId()}
	if r.GetType() == dconpb.EstablishConduitRequest_CONDUIT_TYPE_REVERSE {
		k.serverName = r.GetServerName()
	} else {
		k.entryPort = r.GetEntryPort()
	}
	return k
}

// ConduitCount returns the number of conduits of a session that req asks
// for: reverse_conduit_count for a reverse session, and 1 if that is not set
// or the session is a forward one.
func ConduitCount(req *dconpb.EstablishSessionRequest) int {
	if req.GetEstablishConduitRequest().GetType() == dconpb.EstablishConduitRequest_CONDUIT_TYPE_REVERSE && req.GetReverseConduitCount() > 0 {
		return int(req.GetReverseConduitCount())
	}
	return 1
}

// SameValue reports whether a and b ask for the same session. It compares
// the whole requests, with two adjustments: the conduit count is the number
// of conduits that the session has (see ConduitCount), and the deprecated
// auto_reconnect of the conduit request is left out, because only the
// auto_reconnect of the session has an effect.
//
// A field that is added to the request later is compared too. Requests that
// differ in a way SameValue does not know are different: a request for a
// key whose session has such another value replaces that session.
func SameValue(a, b *dconpb.EstablishSessionRequest) bool {
	return proto.Equal(normalized(a), normalized(b))
}

// normalized returns a copy of req in the form in which SameValue compares
// it. req has a conduit request, as every request of a session has.
func normalized(req *dconpb.EstablishSessionRequest) *dconpb.EstablishSessionRequest {
	c := proto.Clone(req).(*dconpb.EstablishSessionRequest)
	c.ReverseConduitCount = int32(ConduitCount(req))
	c.EstablishConduitRequest.AutoReconnect = false
	return c
}

// Session represents a persistent conduit session: its conduits, and whether
// it is alive.
//
// A session is alive as long as each of its conduits is running or being
// reconnected. It is dead once a conduit is lost for good, or once it is
// closed, as every session is when the dialer shuts down: nothing brings a
// dead session back.
//
// Whether a session is still being established is not a state of the
// session. It is the state of its key, which the Manager keeps: see
// Manager.Claim and Manager.Commit.
type Session struct {
	ID   string
	Meta *dconpb.EstablishSessionRequest

	mu         sync.RWMutex
	conduitIDs map[string]bool // Set of active conduit IDs in this session
	ctx        context.Context
	cancel     context.CancelFunc
	// lost is set once a conduit of the session is gone and nothing brings
	// it back.
	lost bool

	// Callbacks triggered when a conduit is added or replaced.
	// Set by the Manager when the session is added.
	onAdd     func(id string)
	onReplace func(oldID, newID string)
}

// New creates a new Session with initial conduit IDs.
func New(ctx context.Context, id string, meta *dconpb.EstablishSessionRequest, conduitIDs []string) *Session {
	sCtx, sCancel := context.WithCancel(ctx)
	conduits := make(map[string]bool)
	for _, cid := range conduitIDs {
		conduits[cid] = true
	}
	return &Session{
		ID:         id,
		Meta:       meta,
		conduitIDs: conduits,
		ctx:        sCtx,
		cancel:     sCancel,
	}
}

// AddConduit adds a conduit ID to the session and reports whether it did. It
// does not if the session is closed. Triggers the onAdd callback if set.
func (s *Session) AddConduit(id string) bool {
	s.mu.Lock()
	added := s.ctx.Err() == nil
	if added {
		s.conduitIDs[id] = true
	}
	s.mu.Unlock()

	// Call callback outside the lock to prevent lock order inversion / deadlocks.
	if added && s.onAdd != nil {
		s.onAdd(id)
	}
	return added
}

// ReplaceConduit replaces a broken conduit ID with a new one and reports
// whether it did. It does not if the session is closed or does not have the
// broken conduit. Triggers the onReplace callback if set.
func (s *Session) ReplaceConduit(oldID, newID string) bool {
	s.mu.Lock()
	replaced := false
	if s.ctx.Err() == nil && s.conduitIDs[oldID] {
		delete(s.conduitIDs, oldID)
		s.conduitIDs[newID] = true
		replaced = true
	}
	s.mu.Unlock()

	// Call callback outside the lock to prevent lock order inversion / deadlocks.
	if replaced && s.onReplace != nil {
		s.onReplace(oldID, newID)
	}
	return replaced
}

// Conduits returns a slice of active conduit IDs in this session.
func (s *Session) Conduits() []string {
	s.mu.RLock()
	defer s.mu.RUnlock()
	ids := make([]string, 0, len(s.conduitIDs))
	for id := range s.conduitIDs {
		ids = append(ids, id)
	}
	return ids
}

// Context returns the session's context.
func (s *Session) Context() context.Context {
	return s.ctx
}

// Key returns the key of the session.
func (s *Session) Key() Key {
	return KeyOf(s.Meta)
}

// MarkLost records that a conduit of the session is gone and that nothing
// brings it back: the session has no auto_reconnect and a conduit has begun
// to close, or the retries of its reconnect ran out.
func (s *Session) MarkLost() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.lost = true
}

// Alive reports whether the session has lost no conduit for good and is not
// closed.
//
// The context of a session ends when the session is closed and when the
// dialer shuts down. A dialer that shuts down closes the conduits of its
// sessions without marking them lost, so the context is what tells that such
// a session is not to be given to a caller.
func (s *Session) Alive() bool {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return !s.lost && s.ctx.Err() == nil
}

// Close closes the session and cancels its context.
func (s *Session) Close() {
	s.cancel()
}
