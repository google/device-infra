package conduit

import (
	"sync"
)

// gateSlots is the number of slots of the gate of a conduit. Fewer slots let a
// small request pass the data of busy streams sooner on a slow path, and cost
// a little more CPU time. See "Why these values" in rxconn/design.md.
const gateSlots = 2

// gate limits how many items of the data queues of streams are inside
// rsocket-go at one time. Each side of a conduit has one, and all streams of
// the conduit share it, because they share the send queue of rsocket-go: one
// queue for the whole connection. Without the gate up to 64 payloads wait in
// that queue, and a WND or a small request of another stream waits behind all
// of them. With it they wait in the data queues of their streams, where a WND
// can pass them.
//
// A sender takes a slot before it hands an item of its data queue to
// rsocket-go, and waits if none is free. Only a WND needs no slot. The gate
// holds nothing itself, and it never looks at what is sent.
//
// The slots become free when rsocket-go has flushed its connection: Refill
// sets them all free. The gate does not count what leaves rsocket-go, so the
// limit is rough: a flush that comes at another moment lets up to one more
// round of slots in. That is enough, since the job of the gate is only to
// keep the queue short.
//
// The conduit connects the flush hook in New, before any stream can start, on
// both sides, so every slot starts free. If the hook is not connected, streams
// stall once the slots are taken, which every end-to-end test would catch.
//
// The gate is not part of the protocol: each side gates only what it sends.
type gate struct {
	slots int
	// onWait, if not nil, is called when a sender starts (true) and stops
	// (false) waiting for a slot. It must not block.
	onWait func(waiting bool)

	mu   sync.Mutex
	free int
	// waiters are the senders that wait for a slot, oldest first.
	waiters []*gateWaiter
}

// gateWaiter is a sender that waits for a slot.
type gateWaiter struct {
	// granted gets a token when the waiter is given a slot.
	granted chan struct{}
}

var gateWaiterPool = sync.Pool{
	New: func() any { return &gateWaiter{granted: make(chan struct{}, 1)} },
}

// newGate returns a gate with the given number of slots, all initially free.
func newGate(slots int, onWait func(waiting bool)) *gate {
	return &gate{slots: slots, free: slots, onWait: onWait}
}

// Take waits for a free slot and takes it. Senders get slots in the order in
// which they started to wait, so busy streams cannot keep a small one waiting
// without end. Take returns false, with no slot, if leave becomes readable
// first.
func (g *gate) Take(leave <-chan struct{}) bool {
	g.mu.Lock()
	if g.free > 0 {
		// Nobody waits while a slot is free.
		g.free--
		g.mu.Unlock()
		return true
	}
	w := gateWaiterPool.Get().(*gateWaiter)
	g.waiters = append(g.waiters, w)
	g.mu.Unlock()
	if g.onWait != nil {
		g.onWait(true)
		defer g.onWait(false)
	}

	select {
	case <-w.granted:
		gateWaiterPool.Put(w)
		return true
	case <-leave:
	}
	g.mu.Lock()
	for i, other := range g.waiters {
		if other == w {
			copy(g.waiters[i:], g.waiters[i+1:])
			g.waiters[len(g.waiters)-1] = nil
			g.waiters = g.waiters[:len(g.waiters)-1]
			g.mu.Unlock()
			gateWaiterPool.Put(w)
			return false
		}
	}
	// The waiter was given a slot at the same moment. Drain the token before
	// returning w to the pool, and pass the slot to the next waiter.
	<-w.granted
	g.releaseLocked()
	g.mu.Unlock()
	gateWaiterPool.Put(w)
	return false
}

// releaseLocked gives back a slot that produced no frame. A Refill may have
// freed every slot since it was taken, so free never goes above slots.
func (g *gate) releaseLocked() {
	if g.free < g.slots {
		g.free++
	}
	g.grantLocked()
}

// Release gives back a slot that was taken and not used.
func (g *gate) Release() {
	g.mu.Lock()
	defer g.mu.Unlock()
	g.releaseLocked()
}

// Refill sets all slots free. It is called when rsocket-go has flushed the
// connection of the conduit. It never waits, and it may be called from more
// than one goroutine.
func (g *gate) Refill() {
	g.mu.Lock()
	g.free = g.slots
	g.grantLocked()
	g.mu.Unlock()
}

// grantLocked gives the free slots to the senders that have waited longest.
func (g *gate) grantLocked() {
	for g.free > 0 && len(g.waiters) > 0 {
		w := g.waiters[0]
		copy(g.waiters, g.waiters[1:])
		g.waiters[len(g.waiters)-1] = nil
		g.waiters = g.waiters[:len(g.waiters)-1]
		g.free--
		w.granted <- struct{}{}
	}
}
