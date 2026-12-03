package rxconn

import (
	"math"
	"sync"
)

// This file holds the two windows of flow control (protocol 2) and the window
// policy. The windows are plain counters, and the policy only decides: none
// of them starts a goroutine or does I/O.
//
// For one direction of a stream, the sending side keeps sent and limit, and
// the receiving side keeps received, written and noted:
//
//	credit       = limit - sent              the sender may still send this
//	on the way   = sent - received           outbox, rsocket-go, kernel, network
//	inbox        = received - written
//	not yet told = written + window - limit  room the sender does not know yet
//
//	credit + on the way + inbox + not yet told = window
//
// The payload that opens a stream counts: it is in sent and in received.

// sendWindow counts how much data a side may still send in one direction of
// a stream. Protocol 0 and 1 support: a nil sendWindow represents an unlimited
// conduit.
type sendWindow struct {
	// raised gets a token each time the limit goes up. Only the reader of
	// the Conn waits on it.
	raised chan struct{}

	mu sync.Mutex
	// limit is the highest limit that has arrived, and sent the number of
	// bytes read from the local socket for sending.
	limit, sent uint64
	// told: a limit has arrived from the remote side.
	told bool
}

func newSendWindow() *sendWindow {
	return &sendWindow{raised: make(chan struct{}, 1)}
}

// Credit returns how many bytes may still be sent.
func (w *sendWindow) Credit() int {
	if w == nil {
		return math.MaxInt
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	return int(min(w.limit-w.sent, math.MaxInt))
}

// Open counts the n bytes of the payload that opens the stream. A Requester
// sends it before any limit has arrived, so its limit starts there: it has no
// credit until the first WND arrives.
func (w *sendWindow) Open(n int) {
	if w == nil {
		return
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	w.sent = uint64(n)
	if w.limit < w.sent {
		w.limit = w.sent
	}
}

// Sent counts n bytes that were read from the local socket for sending. The
// caller reads at most Credit bytes.
func (w *sendWindow) Sent(n int) {
	if w == nil {
		return
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	w.sent += uint64(n)
}

// Raise applies a limit that arrived from the remote side. A limit is a
// total, so one that is not higher than the highest so far changes nothing.
// Raise reports whether the limit went up.
func (w *sendWindow) Raise(limit uint64) bool {
	if w == nil {
		return false
	}
	w.mu.Lock()
	wasTold := w.told
	w.told = true
	up := limit > w.limit
	if up {
		w.limit = limit
	}
	w.mu.Unlock()
	if up || !wasTold {
		signal(w.raised)
	}
	return up
}

// Told reports whether a limit has arrived from the remote side.
func (w *sendWindow) Told() bool {
	if w == nil {
		return false
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.told
}

// Raised returns a channel that gets a token each time the limit goes up.
func (w *sendWindow) Raised() <-chan struct{} {
	if w == nil {
		return nil
	}
	return w.raised
}

// wndSteps is how many steps a window has: the remote side gets a new limit
// for each step that becomes free. More steps mean more WNDs and more window
// that a sender can count on. See "Why these values" in rxconn/design.md.
const wndSteps = 8

// windowPolicy is the policy of a receiver: how it chooses the limits that it
// gives the remote side. It only decides. It counts nothing and knows no
// stream: recvWindow does the counting and asks it.
//
// The policy is not part of the protocol. A WND carries a limit and does not
// say how the limit was chosen. So each side has its own policy, and a policy
// can change in any release with no change to the other side, to the state
// machine or to the counting.
//
// This policy is a fixed one, with two numbers: the window, and the step.
type windowPolicy struct {
	// window is how many bytes the receiver is ready to hold for one
	// direction of one stream.
	window uint64
	// step is how much room must have become free before the remote side
	// is told.
	step uint64
}

// newWindowPolicy returns the policy of a receiver with the given window.
func newWindowPolicy(window int) windowPolicy {
	return windowPolicy{window: uint64(window), step: max(uint64(window)/wndSteps, 1)}
}

// Initial returns the first limit that a receiver gives, counted from the
// data it has taken before it gives one: nothing on a Requester, the payload
// that opens the stream on a Responder.
func (p windowPolicy) Initial() uint64 { return p.window }

// Next returns the limit for a receiver that has written written bytes in
// all, and whether the remote side is to be told it now. noted is the highest
// limit that the receiver has given.
func (p windowPolicy) Next(written, noted uint64) (limit uint64, due bool) {
	limit = written + p.window
	return limit, limit-noted >= p.step
}

// MaxWrite returns the most that the writer takes out of the inbox for one
// write to the local socket: one step, so that the remote side is told of the
// room that has become free at least that often.
func (p windowPolicy) MaxWrite() int { return int(p.step) }

// recvWindow counts, for one direction of a stream, what has arrived and what
// has been written to the local socket. It notes the limits that the remote
// side is told, which its policy chooses, and sees data beyond them. Protocol 0
// and 1 support: a nil recvWindow represents an unlimited conduit.
type recvWindow struct {
	// policy chooses the limits.
	policy windowPolicy

	mu                sync.Mutex
	received, written uint64
	// noted is the highest limit that this side has given.
	noted uint64
}

// newRecvWindow returns the receive window of a Conn. A Requester gives its
// first limit on the payload that opens the stream. A Responder has given
// none yet: see Opening.
func newRecvWindow(policy windowPolicy, requester bool) *recvWindow {
	w := &recvWindow{policy: policy}
	if requester {
		w.noted = policy.Initial()
	}
	return w
}

// Noted returns the highest limit that this side has given.
func (w *recvWindow) Noted() uint64 {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.noted
}

// MaxWrite returns the most that the writer takes out of the inbox for one
// write to the local socket.
func (w *recvWindow) MaxWrite() int {
	if w == nil {
		return DefaultWindow / wndSteps
	}
	return w.policy.MaxWrite()
}

// Opening counts the n bytes of the payload that opens the stream, on the
// Responder. The Requester sent it with no limit from the Responder, so it
// counts as allowed, and nothing more is until the first WND is given.
func (w *recvWindow) Opening(n int) {
	if w == nil {
		return
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	w.received = uint64(n)
	w.noted = w.received
}

// Received counts n bytes of data that arrived. It reports false if the data
// goes beyond the limit that the remote side was given: a side that follows
// protocol 2 never sends that.
func (w *recvWindow) Received(n int) bool {
	if w == nil {
		return true
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	w.received += uint64(n)
	return w.received <= w.noted
}

// Written counts n bytes that were written to the local socket. It reports
// whether the policy says that a WND is due, and notes the new limit if so.
func (w *recvWindow) Written(n int) bool {
	if w == nil {
		return false
	}
	w.mu.Lock()
	defer w.mu.Unlock()
	w.written += uint64(n)
	next, due := w.policy.Next(w.written, w.noted)
	if !due {
		return false
	}
	w.noted = next
	return true
}
