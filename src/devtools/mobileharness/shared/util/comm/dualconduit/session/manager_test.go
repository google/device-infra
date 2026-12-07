package session

import (
	"context"
	"errors"
	"testing"

	dconpb "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dconpb"
)

func TestManager_ClaimAndSession(t *testing.T) {
	m := NewManager()
	s := New(context.Background(), "session-1", &dconpb.EstablishSessionRequest{}, []string{"c1"})

	if got, _ := m.Claim(s); got != Created {
		t.Fatalf("Claim() = %v, want Created", got)
	}

	retrieved, err := m.Session("session-1")
	if err != nil {
		t.Fatalf("failed to retrieve session: %v", err)
	}
	if retrieved != s {
		t.Errorf("Session(\"session-1\") got %v, want %v", retrieved, s)
	}

	// Retrieve non-existent
	if retrieved, err := m.Session("non-existent"); !errors.Is(err, ErrNotFound) {
		t.Errorf("Session(\"non-existent\") got (%v, %v), want (nil, ErrNotFound)", retrieved, err)
	}
}

func TestManager_FindByConduitID(t *testing.T) {
	m := NewManager()
	s1 := New(context.Background(), "session-1", forwardRequest("host", 8000, "mtt:8000"), []string{"c1", "c2"})
	s2 := New(context.Background(), "session-2", forwardRequest("host", 8006, "mtt:8006"), []string{"c3"})

	m.Claim(s1)
	m.Claim(s2)

	if retrieved, ok := m.FindByConduitID("c1"); !ok || retrieved != s1 {
		t.Errorf("FindByConduitID(\"c1\") got (%v, %t), want (%v, true)", retrieved, ok, s1)
	}
	if retrieved, ok := m.FindByConduitID("c3"); !ok || retrieved != s2 {
		t.Errorf("FindByConduitID(\"c3\") got (%v, %t), want (%v, true)", retrieved, ok, s2)
	}
	if retrieved, ok := m.FindByConduitID("non-existent"); ok || retrieved != nil {
		t.Errorf("FindByConduitID(\"non-existent\") got (%v, %t), want (nil, false)", retrieved, ok)
	}
}

func TestManager_AutoUpdateMappingOnReplace(t *testing.T) {
	m := NewManager()
	s := New(context.Background(), "session-1", &dconpb.EstablishSessionRequest{}, []string{"c1"})
	m.Claim(s)

	// Verify initial mapping
	if retrieved, ok := m.FindByConduitID("c1"); !ok || retrieved != s {
		t.Errorf("FindByConduitID(\"c1\") got (%v, %t), want (%v, true)", retrieved, ok, s)
	}

	// Replace conduit in session
	s.ReplaceConduit("c1", "c2")

	// Verify mapping updated
	if retrieved, ok := m.FindByConduitID("c1"); ok || retrieved != nil {
		t.Errorf("FindByConduitID(\"c1\") got (%v, %t), want (nil, false)", retrieved, ok)
	}
	if retrieved, ok := m.FindByConduitID("c2"); !ok || retrieved != s {
		t.Errorf("FindByConduitID(\"c2\") got (%v, %t), want (%v, true)", retrieved, ok, s)
	}
}

func TestManager_Remove(t *testing.T) {
	m := NewManager()
	s := New(context.Background(), "session-1", &dconpb.EstablishSessionRequest{}, []string{"c1", "c2"})
	m.Claim(s)

	// Verify mappings exist
	if _, ok := m.FindByConduitID("c1"); !ok {
		t.Error("expected mapping for c1 to exist")
	}

	// Remove session
	if err := m.Remove("session-1"); err != nil {
		t.Fatalf("failed to remove session: %v", err)
	}

	// Verify session is gone
	if retrieved, err := m.Session("session-1"); !errors.Is(err, ErrNotFound) {
		t.Errorf("Session(\"session-1\") got (%v, %v), want (nil, ErrNotFound)", retrieved, err)
	}

	// Verify mappings are gone
	if _, ok := m.FindByConduitID("c1"); ok {
		t.Error("expected mapping for c1 to be removed")
	}
	if _, ok := m.FindByConduitID("c2"); ok {
		t.Error("expected mapping for c2 to be removed")
	}

	// Try to remove again
	if err := m.Remove("session-1"); !errors.Is(err, ErrNotFound) {
		t.Errorf("Remove(\"session-1\") got %v, want ErrNotFound", err)
	}
}

// TestManager_ConduitAddedLater checks that a conduit that joins a session
// after the session was added to the manager is found by its ID. A session is
// added before its conduits are established, so that it is found when one of
// them is removed.
func TestManager_ConduitAddedLater(t *testing.T) {
	m := NewManager()
	s := New(context.Background(), "session-1", &dconpb.EstablishSessionRequest{}, nil)
	if got, _ := m.Claim(s); got != Created {
		t.Fatalf("Claim() = %v, want Created", got)
	}
	if got := m.Sessions(); len(got) != 1 || got[0] != s {
		t.Errorf("Sessions() = %v, want the one session that was added", got)
	}

	if !s.AddConduit("c1") {
		t.Fatalf("AddConduit() = false, want true")
	}

	if got, ok := m.FindByConduitID("c1"); !ok || got != s {
		t.Errorf("FindByConduitID(%q) = (%v, %t), want the session", "c1", got, ok)
	}

	// A conduit that joins after the session was removed is not indexed.
	if err := m.Remove("session-1"); err != nil {
		t.Fatalf("Remove() got unexpected error: %v", err)
	}
	s.AddConduit("c2")
	if _, ok := m.FindByConduitID("c2"); ok {
		t.Errorf("FindByConduitID(%q) found a session that was removed", "c2")
	}
}

// TestManager_ReplaceAfterRemoveLeavesNoIndexEntry covers a session that is
// removed between the moment it replaces a conduit and the moment the
// manager updates its index. The index must not keep the conduit that was
// replaced.
func TestManager_ReplaceAfterRemoveLeavesNoIndexEntry(t *testing.T) {
	m := NewManager()
	s := New(context.Background(), "session-1", &dconpb.EstablishSessionRequest{}, []string{"c1"})
	if got, _ := m.Claim(s); got != Created {
		t.Fatalf("Claim() = %v, want Created", got)
	}
	// The session is removed after it has replaced the conduit and before
	// the manager is told.
	updateIndex := s.onReplace
	s.onReplace = func(oldID, newID string) {
		if err := m.Remove(s.ID); err != nil {
			t.Errorf("Remove() got unexpected error: %v", err)
		}
		updateIndex(oldID, newID)
	}

	s.ReplaceConduit("c1", "c2")

	for _, id := range []string{"c1", "c2"} {
		if _, ok := m.FindByConduitID(id); ok {
			t.Errorf("FindByConduitID(%q) found a session that was removed", id)
		}
	}
	if got := len(m.conduitToSession); got != 0 {
		t.Errorf("the index of the manager has %d entries after its only session was removed, want 0: %v", got, m.conduitToSession)
	}
}

func reverseRequest(serverName, instanceID, destination string) *dconpb.EstablishSessionRequest {
	return &dconpb.EstablishSessionRequest{EstablishConduitRequest: &dconpb.EstablishConduitRequest{
		Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_REVERSE,
		ServerName:          serverName,
		InstanceId:          instanceID,
		DestinationEndpoint: destination,
	}}
}

func forwardRequest(instanceID string, entryPort int32, destination string) *dconpb.EstablishSessionRequest {
	return &dconpb.EstablishSessionRequest{EstablishConduitRequest: &dconpb.EstablishConduitRequest{
		Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
		InstanceId:          instanceID,
		EntryPort:           entryPort,
		DestinationEndpoint: destination,
	}}
}

// TestKeyOf checks that the key of a session names its entry point: the
// server name and instance ID of a reverse session, the entry port of a
// forward session, and never the destination.
func TestKeyOf(t *testing.T) {
	reverse := KeyOf(reverseRequest("lab_server", "host", "mtt:9994"))
	forward := KeyOf(forwardRequest("host", 8000, "mtt:8000"))
	for _, tc := range []struct {
		name string
		req  *dconpb.EstablishSessionRequest
		same Key
	}{
		{name: "reverse, other destination", req: reverseRequest("lab_server", "host", "mtt:9995"), same: reverse},
		{name: "forward, other destination", req: forwardRequest("host", 8000, "mtt:9000"), same: forward},
	} {
		if got := KeyOf(tc.req); got != tc.same {
			t.Errorf("%s: KeyOf() = %+v, want %+v", tc.name, got, tc.same)
		}
	}
	for _, tc := range []struct {
		name  string
		req   *dconpb.EstablishSessionRequest
		other Key
	}{
		{name: "reverse, other server name", req: reverseRequest("test_engine", "host", "mtt:9994"), other: reverse},
		{name: "reverse, other instance", req: reverseRequest("lab_server", "other", "mtt:9994"), other: reverse},
		{name: "forward, other entry port", req: forwardRequest("host", 8006, "mtt:8000"), other: forward},
		{name: "forward, other instance", req: forwardRequest("other", 8000, "mtt:8000"), other: forward},
		{name: "forward with the instance of a reverse session", req: forwardRequest("host", 0, "mtt:9994"), other: reverse},
	} {
		if got := KeyOf(tc.req); got == tc.other {
			t.Errorf("%s: KeyOf() = %+v, want a key other than %+v", tc.name, got, tc.other)
		}
	}
}

// TestSameValue checks which requests ask for the same session. The whole
// request counts, with two exceptions: the conduit count is the number of
// conduits that the session has, and the deprecated auto_reconnect of the
// conduit request has no say.
func TestSameValue(t *testing.T) {
	base := func() *dconpb.EstablishSessionRequest {
		r := reverseRequest("lab_server", "host", "mtt:9994")
		r.ReverseConduitCount = 2
		r.AutoReconnect = true
		return r
	}
	for _, tc := range []struct {
		name   string
		change func(*dconpb.EstablishSessionRequest)
		want   bool
	}{
		{name: "identical", change: func(*dconpb.EstablishSessionRequest) {}, want: true},
		{name: "deprecated auto_reconnect of the conduit request", change: func(r *dconpb.EstablishSessionRequest) { r.EstablishConduitRequest.AutoReconnect = true }, want: true},
		{name: "other destination", change: func(r *dconpb.EstablishSessionRequest) { r.EstablishConduitRequest.DestinationEndpoint = "mtt:9995" }, want: false},
		{name: "other conduit count", change: func(r *dconpb.EstablishSessionRequest) { r.ReverseConduitCount = 3 }, want: false},
		{name: "other auto_reconnect of the session", change: func(r *dconpb.EstablishSessionRequest) { r.AutoReconnect = false }, want: false},
		{name: "other protocol", change: func(r *dconpb.EstablishSessionRequest) {
			r.EstablishConduitRequest.Protocol = dconpb.EstablishConduitRequest_PROTOCOL_GRPC
		}, want: false},
		{name: "fixed entry port on the acceptor", change: func(r *dconpb.EstablishSessionRequest) { r.EstablishConduitRequest.EntryPort = 9000 }, want: false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			a, b := base(), base()
			tc.change(b)
			if got := SameValue(a, b); got != tc.want {
				t.Errorf("SameValue(%v, %v) = %t, want %t", a, b, got, tc.want)
			}
		})
	}

	// A reverse session without a count has one conduit.
	unset, one := reverseRequest("lab_server", "host", "mtt:9994"), reverseRequest("lab_server", "host", "mtt:9994")
	one.ReverseConduitCount = 1
	if !SameValue(unset, one) {
		t.Errorf("SameValue() of a reverse request with no conduit count and one with a count of 1 = false, want true")
	}
	if got := unset.GetReverseConduitCount(); got != 0 {
		t.Errorf("SameValue() changed the conduit count of its argument to %d", got)
	}
	// A forward session has one conduit, whatever the count says.
	forward, counted := forwardRequest("host", 8000, "mtt:8000"), forwardRequest("host", 8000, "mtt:8000")
	counted.ReverseConduitCount = 5
	if !SameValue(forward, counted) {
		t.Errorf("SameValue() of two forward requests that differ only in the reverse conduit count = false, want true")
	}
	if got := ConduitCount(counted); got != 1 {
		t.Errorf("ConduitCount() of a forward request = %d, want 1", got)
	}
}

// sessionID returns the ID of s for a test message.
func sessionID(s *Session) string {
	if s == nil {
		return "<nil>"
	}
	return s.ID
}

// claim fails the test unless m.Claim(s) returns want and wantOther.
func claim(t *testing.T, m *Manager, s *Session, want Outcome, wantOther *Session) {
	t.Helper()
	if got, other := m.Claim(s); got != want || other != wantOther {
		t.Errorf("Claim(%s) = (%v, %s), want (%v, %s)", s.ID, got, sessionID(other), want, sessionID(wantOther))
	}
}

// commit fails the test unless m.Commit(id) returns want.
func commit(t *testing.T, m *Manager, id string, want bool) {
	t.Helper()
	if got := m.Commit(id); got != want {
		t.Errorf("Commit(%s) = %t, want %t", id, got, want)
	}
}

// keyHas fails the test unless want is the one session of its key in m, and
// the key is pending as wantPending says.
func keyHas(t *testing.T, m *Manager, want *Session, wantPending bool) {
	t.Helper()
	if got, err := m.Session(want.ID); err != nil || got != want {
		t.Errorf("Session(%s) = (%s, %v), want the session", want.ID, sessionID(got), err)
	}
	if got, wantSlot := m.byKey[want.Key()], (keySlot{id: want.ID, pending: wantPending}); got != wantSlot {
		t.Errorf("the key %v has the slot %+v, want %+v", want.Key(), got, wantSlot)
	}
	for _, s := range m.Sessions() {
		if s != want && s.Key() == want.Key() {
			t.Errorf("the key %v also has the session %q", want.Key(), s.ID)
		}
	}
}

// keyIsFree fails the test if key has a slot in m.
func keyIsFree(t *testing.T, m *Manager, key Key) {
	t.Helper()
	if slot, ok := m.byKey[key]; ok {
		t.Errorf("the key %v has the slot %+v, want none", key, slot)
	}
}

// TestManager_Claim covers what Claim and Commit do to a key. The manager
// keeps, for each key, the session that has it and whether the request that
// created that session still holds the key (pending):
//
//   - free: Claim gives the key to the session, pending (Created).
//   - pending: Claim is rejected, whatever the state of the session and
//     whatever the new request asks for. Commit ends it, if the session is
//     alive; Remove frees the key.
//   - committed: Claim keeps a session that is alive and has the same value,
//     and replaces any other. A replacement is pending in its turn.
func TestManager_Claim(t *testing.T) {
	const sameValue, otherValue = "mtt:9994", "mtt:9995"
	newSession := func(id, destination string) *Session {
		return New(t.Context(), id, reverseRequest("lab_server", "host", destination), nil)
	}

	t.Run("life_of_a_key", func(t *testing.T) {
		m := NewManager()

		// A free key goes to the first request, and is pending.
		s1 := newSession("s1", sameValue)
		claim(t, m, s1, Created, nil)
		keyHas(t, m, s1, true)

		// While the request of s1 holds the key, every other request loses.
		claim(t, m, newSession("s2", sameValue), Rejected, s1)
		claim(t, m, newSession("s3", otherValue), Rejected, s1)
		keyHas(t, m, s1, true)

		// Once s1 is committed, the same value gets s1.
		commit(t, m, "s1", true)
		keyHas(t, m, s1, false)
		claim(t, m, newSession("s4", sameValue), Kept, s1)
		keyHas(t, m, s1, false)

		// Another value replaces s1, and s1 leaves the manager with its
		// conduits. The key is pending again, for the request of s5.
		s1.AddConduit("c1")
		s5 := newSession("s5", otherValue)
		claim(t, m, s5, Replaced, s1)
		keyHas(t, m, s5, true)
		if _, err := m.Session("s1"); !errors.Is(err, ErrNotFound) {
			t.Errorf("Session(s1) after it was replaced got error %v, want ErrNotFound", err)
		}
		if _, ok := m.FindByConduitID("c1"); ok {
			t.Errorf("FindByConduitID(c1) finds the conduit of a session that was replaced")
		}
		claim(t, m, newSession("s6", otherValue), Rejected, s5)

		// A late removal or commit of s1 finds no session, and leaves s5
		// and its key alone.
		if err := m.Remove("s1"); !errors.Is(err, ErrNotFound) {
			t.Errorf("Remove(s1) after it was replaced got error %v, want ErrNotFound", err)
		}
		commit(t, m, "s1", false)
		keyHas(t, m, s5, true)

		// Another key is not affected.
		other := New(t.Context(), "other", reverseRequest("lab_server", "other-host", otherValue), nil)
		claim(t, m, other, Created, nil)
		keyHas(t, m, s5, true)
		keyHas(t, m, other, true)

		// Remove frees the key, pending or not.
		if err := m.Remove("s5"); err != nil {
			t.Fatalf("Remove(s5) got unexpected error: %v", err)
		}
		keyIsFree(t, m, s5.Key())
		claim(t, m, newSession("s7", otherValue), Created, nil)
	})

	// A committed session that is dead is replaced, whatever the new
	// request asks for.
	for _, kill := range sessionKills {
		for _, value := range []struct{ name, destination string }{{"same_value", sameValue}, {"other_value", otherValue}} {
			t.Run("committed_session_"+kill.name+"_is_replaced_by_"+value.name, func(t *testing.T) {
				m := NewManager()
				ctx, cancel := context.WithCancel(t.Context())
				defer cancel()
				old := New(ctx, "old", reverseRequest("lab_server", "host", sameValue), nil)
				claim(t, m, old, Created, nil)
				commit(t, m, "old", true)

				kill.kill(old, cancel)

				next := newSession("next", value.destination)
				claim(t, m, next, Replaced, old)
				keyHas(t, m, next, true)
			})
		}
	}

	// A session that dies while its request holds the key is not
	// committed. The key stays pending, so other requests are still
	// rejected and none replaces the session under its request, until the
	// request removes the session.
	for _, kill := range sessionKills {
		t.Run("pending_session_"+kill.name+"_is_not_committed", func(t *testing.T) {
			m := NewManager()
			ctx, cancel := context.WithCancel(t.Context())
			defer cancel()
			s := New(ctx, "s", reverseRequest("lab_server", "host", sameValue), nil)
			claim(t, m, s, Created, nil)

			kill.kill(s, cancel)

			claim(t, m, newSession("early", sameValue), Rejected, s)
			commit(t, m, "s", false)
			keyHas(t, m, s, true)
			claim(t, m, newSession("late-same", sameValue), Rejected, s)
			claim(t, m, newSession("late-other", otherValue), Rejected, s)

			if err := m.Remove("s"); err != nil {
				t.Fatalf("Remove(s) got unexpected error: %v", err)
			}
			keyIsFree(t, m, s.Key())
			claim(t, m, newSession("next", sameValue), Created, nil)
		})
	}

	t.Run("commit_of_unknown_or_committed_session", func(t *testing.T) {
		m := NewManager()
		commit(t, m, "unknown", false)

		s := newSession("s", sameValue)
		claim(t, m, s, Created, nil)
		commit(t, m, "s", true)
		// A second Commit changes nothing.
		commit(t, m, "s", false)
		keyHas(t, m, s, false)

		if err := m.Remove("s"); err != nil {
			t.Fatalf("Remove(s) got unexpected error: %v", err)
		}
		commit(t, m, "s", false)
		keyIsFree(t, m, s.Key())
	})
}
