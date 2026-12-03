package rxconn

import "sync/atomic"

// queueState is the state of an inbox or an outbox.
type queueState int

const (
	queueOpen   queueState = iota // accepts items
	queueEnded                    // end mark set: what is held is still taken, nothing new is accepted
	queueClosed                   // dropped: holds nothing, accepts nothing
)

// signal puts a token into ch unless it holds one. A goroutine that waits on
// ch wakes up, and one that comes later finds the token.
func signal(ch chan struct{}) {
	select {
	case ch <- struct{}{}:
	default:
	}
}

// drain takes a token from ch if one is there.
func drain(ch chan struct{}) {
	select {
	case <-ch:
	default:
	}
}

// latch is a signal that happens once and that any number of goroutines can
// wait for.
type latch struct {
	ch     chan struct{}
	closed atomic.Bool
}

func newLatch() *latch { return &latch{ch: make(chan struct{})} }

// Close makes the signal happen. It may be called more than once.
func (l *latch) Close() {
	if l.closed.CompareAndSwap(false, true) {
		close(l.ch)
	}
}

// Wait returns a channel that is closed once the signal has happened.
func (l *latch) Wait() <-chan struct{} { return l.ch }

// IsClosed reports whether the signal has happened.
func (l *latch) IsClosed() bool { return l.closed.Load() }
