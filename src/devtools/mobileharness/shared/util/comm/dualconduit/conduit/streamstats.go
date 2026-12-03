package conduit

import (
	"sync"
	"sync/atomic"
	"time"

	dconpb "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dconpb"
	"go.opentelemetry.io/otel/attribute"
)

// streamLabels are the attributes of the metrics of streams. They are the
// attributes of conduit.broken_count: which dialer, which destination, which
// entry port, and the type of the conduit.
type streamLabels struct {
	dialerID    string
	destination string
	entryPort   int32
	conduitType string
}

func streamLabelsOf(meta *dconpb.EstablishConduitRequest) streamLabels {
	return streamLabels{
		dialerID:    meta.GetInstanceId(),
		destination: meta.GetDestinationEndpoint(),
		entryPort:   meta.GetEntryPort(),
		conduitType: meta.GetType().String(),
	}
}

func (l streamLabels) attributes() []attribute.KeyValue {
	return []attribute.KeyValue{
		attribute.String("conduit.destination", l.destination),
		attribute.Int("conduit.entry_port", int(l.entryPort)),
		attribute.String("conduit.type", l.conduitType),
		attribute.String("conduit.dialer_id", l.dialerID),
	}
}

// waitClock adds up the time that a number of waits take. A wait that is
// still going on is counted up to now each time the clock is read, so a
// stream that never gets out of its wait shows in the total at once, and not
// only when it ends.
type waitClock struct {
	now func() time.Time

	mu sync.Mutex
	// active is the number of waits that are going on, and last the time up
	// to which they are counted in total.
	active int
	last   time.Time
	total  time.Duration
}

// change counts the waits that are going on up to now, and then changes
// their number by delta.
func (w *waitClock) change(delta int) time.Duration {
	now := time.Now
	if w.now != nil {
		now = w.now
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	t := now()
	if w.active > 0 {
		w.total += time.Duration(w.active) * t.Sub(w.last)
	}
	w.last = t
	w.active += delta
	return w.total
}

// seconds returns the time that all waits have taken so far.
func (w *waitClock) seconds() float64 {
	return w.change(0).Seconds()
}

// streamStats receives what the streams and the gates of the conduits with
// one set of labels report, and adds it up. It implements streamReporter.
//
// It outlives its conduits: a session replaces a conduit that has closed with
// a new one with the same labels, and the totals go on.
type streamStats struct {
	// creditWait is the time that readers waited for credit: the sending
	// side of flow control. inboxFull is the time that inboxes were nearly
	// full: the receiving side.
	creditWait, inboxFull waitClock
	// inboxBytes is what the inboxes hold now.
	inboxBytes atomic.Int64
	// protocolErrors counts the streams that ended because the other side
	// broke the protocol.
	protocolErrors atomic.Int64
	// gateWait is the time that senders waited for a slot of the gate: how
	// long the connection held the streams back.
	gateWait waitClock
	// leftBehind counts the payloads that reactor-go had not passed on to
	// rsocket-go when their hand-over returned, and leftBehindGivenUp the
	// times a sender gave up on such a payload.
	leftBehind, leftBehindGivenUp atomic.Int64
}

// CreditWait is called when a reader starts and stops waiting for credit.
func (s *streamStats) CreditWait(waiting bool) {
	s.creditWait.change(delta(waiting))
}

// InboxFull is called when an inbox becomes nearly full and when it no
// longer is.
func (s *streamStats) InboxFull(full bool) {
	s.inboxFull.change(delta(full))
}

// InboxBytes is called when the inboxes hold delta more bytes.
func (s *streamStats) InboxBytes(delta int) {
	s.inboxBytes.Add(int64(delta))
}

// ProtocolError is called when a stream ends because the other side broke
// the protocol.
func (s *streamStats) ProtocolError() {
	s.protocolErrors.Add(1)
}

// LeftBehind is called when reactor-go had not passed a payload on to
// rsocket-go when the hand-over returned, and when the sender gave up on
// such a payload.
func (s *streamStats) LeftBehind(givenUp bool) {
	if givenUp {
		s.leftBehindGivenUp.Add(1)
		return
	}
	s.leftBehind.Add(1)
}

// GateWait is called when a sender starts and stops waiting for a slot of
// the gate.
func (s *streamStats) GateWait(waiting bool) {
	s.gateWait.change(delta(waiting))
}

func delta(begins bool) int {
	if begins {
		return 1
	}
	return -1
}
