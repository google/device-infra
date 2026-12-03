package conduit

import (
	"fmt"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

// The tests in this file check the gate alone: no conduit, no connection.

const (
	// gateWait is how long a test waits for something that must happen.
	gateWait = 5 * time.Second
	// gateQuiet is how long a test watches for something that must not
	// happen.
	gateQuiet = 50 * time.Millisecond
)

// gateWaiters starts gate.Take goroutines and ensures every waiter exits when
// the test finishes.
type gateWaiters struct {
	leave chan struct{}
	wg    sync.WaitGroup
}

func newGateWaiters(t *testing.T) *gateWaiters {
	t.Helper()
	w := &gateWaiters{leave: make(chan struct{})}
	t.Cleanup(func() {
		close(w.leave)
		w.wg.Wait()
	})
	return w
}

func (w *gateWaiters) take(g *gate) <-chan bool {
	return w.takeWith(g, w.leave)
}

func (w *gateWaiters) takeWith(g *gate, leave <-chan struct{}) <-chan bool {
	done := make(chan bool, 1)
	w.wg.Add(1)
	go func() {
		defer w.wg.Done()
		done <- g.Take(leave)
	}()
	return done
}

// waiting reports how many senders wait for a slot of g.
func waiting(g *gate) int {
	g.mu.Lock()
	defer g.mu.Unlock()
	return len(g.waiters)
}

// waitWaiting waits until n senders wait for a slot of g.
func waitWaiting(t *testing.T, g *gate, n int) {
	t.Helper()
	for deadline := time.Now().Add(gateWait); time.Now().Before(deadline); time.Sleep(time.Millisecond) {
		if waiting(g) == n {
			return
		}
	}
	t.Fatalf("%d senders wait for a slot, want %d", waiting(g), n)
}

func mustTake(t *testing.T, done <-chan bool, want bool) {
	t.Helper()
	select {
	case got := <-done:
		if got != want {
			t.Fatalf("Take() = %t, want %t", got, want)
		}
	case <-time.After(gateWait):
		t.Fatalf("Take() did not return within %v, want %t", gateWait, want)
	}
}

func mustWait(t *testing.T, done <-chan bool) {
	t.Helper()
	select {
	case got := <-done:
		t.Fatalf("Take() = %t, want it to wait", got)
	case <-time.After(gateQuiet):
	}
}

// TestGate_RefillFreesAllSlots checks the limit and how it is lifted.
func TestGate_RefillFreesAllSlots(t *testing.T) {
	w := newGateWaiters(t)
	g := newGate(4, nil)
	for i := range 4 {
		if !g.Take(w.leave) {
			t.Fatalf("Take() #%d = false with a free slot, want true", i)
		}
	}
	fifth := w.take(g)
	mustWait(t, fifth)

	g.Refill()

	mustTake(t, fifth, true)
	// The waiter took one of the four slots.
	for i := range 3 {
		if !g.Take(w.leave) {
			t.Fatalf("Take() #%d = false after Refill(), want true", i)
		}
	}
	mustWait(t, w.take(g))
}

// TestGate_RefillTwiceDoesNotAddSlots checks that an extra flush lets in at
// most one more round of slots.
func TestGate_RefillTwiceDoesNotAddSlots(t *testing.T) {
	w := newGateWaiters(t)
	g := newGate(4, nil)
	g.Refill()
	g.Refill()
	g.Refill()
	for i := range 4 {
		if !g.Take(w.leave) {
			t.Fatalf("Take() #%d = false, want true", i)
		}
	}
	mustWait(t, w.take(g))
}

// TestGate_SlotsAreGivenInTheOrderOfWaiting checks that a sender that has
// waited longer gets its slot first.
func TestGate_SlotsAreGivenInTheOrderOfWaiting(t *testing.T) {
	w := newGateWaiters(t)
	g := newGate(1, nil)
	if !g.Take(w.leave) {
		t.Fatalf("Take() = false with a free slot, want true")
	}
	const n = 8
	var waiters [n]<-chan bool
	for i := range n {
		waiters[i] = w.take(g)
		waitWaiting(t, g, i+1)
	}
	for i := range n {
		g.Refill()
		mustTake(t, waiters[i], true)
		for j := i + 1; j < n; j++ {
			select {
			case <-waiters[j]:
				t.Fatalf("waiter %d got a slot before waiter %d", j, i+1)
			default:
			}
		}
	}
}

// TestGate_ReleaseGivesTheSlotToTheNextWaiter covers a slot that was taken
// and gave no frame.
func TestGate_ReleaseGivesTheSlotToTheNextWaiter(t *testing.T) {
	w := newGateWaiters(t)
	g := newGate(1, nil)
	if !g.Take(w.leave) {
		t.Fatalf("Take() = false with a free slot, want true")
	}
	next := w.take(g)
	waitWaiting(t, g, 1)

	g.Release()

	mustTake(t, next, true)
}

// TestGate_ReleaseDoesNotAddSlots checks that giving back more than was taken
// does not raise the limit.
func TestGate_ReleaseDoesNotAddSlots(t *testing.T) {
	w := newGateWaiters(t)
	g := newGate(2, nil)
	g.Release()
	g.Release()
	for i := range 2 {
		if !g.Take(w.leave) {
			t.Fatalf("Take() #%d = false, want true", i)
		}
	}
	mustWait(t, w.take(g))
}

// TestGate_LeaveEndsTheWait covers a sender that leaves the line: for a WND,
// or because its outbox was silenced.
func TestGate_LeaveEndsTheWait(t *testing.T) {
	w := newGateWaiters(t)
	g := newGate(1, nil)
	if !g.Take(w.leave) {
		t.Fatalf("Take() = false with a free slot, want true")
	}
	leave := make(chan struct{}, 1)
	leaver := w.takeWith(g, leave)
	waitWaiting(t, g, 1)
	stayer := w.take(g)
	waitWaiting(t, g, 2)

	leave <- struct{}{}

	mustTake(t, leaver, false)
	waitWaiting(t, g, 1)
	// The one that left took no slot with it.
	g.Refill()
	mustTake(t, stayer, true)
	mustWait(t, w.take(g))
}

// TestGate_NeverMoreThanTheSlotsBetweenRefills runs many senders against one
// gate and checks that no more than the slots are taken between two refills.
func TestGate_NeverMoreThanTheSlotsBetweenRefills(t *testing.T) {
	const (
		slots   = 4
		senders = 16
		rounds  = 200
	)
	g := newGate(slots, nil)

	var taken atomic.Int64
	stop := make(chan struct{})
	var wg sync.WaitGroup
	for range senders {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for g.Take(stop) {
				taken.Add(1)
			}
		}()
	}
	for round := range rounds {
		// Once every sender is back waiting, every slot of this round has
		// been taken and counted, and none remain free.
		waitWaiting(t, g, senders)
		if got := taken.Swap(0); got != slots {
			t.Fatalf("round %d: %d slots were taken between two refills, want %d", round, got, slots)
		}
		g.Refill()
	}
	close(stop)
	wg.Wait()
}

// TestGate_ReportsItsWaits checks what the gate tells onWait: nothing for a
// sender that gets a slot at once, and the start and the end of the wait of a
// sender that does not, whether it gets a slot or leaves the line.
func TestGate_ReportsItsWaits(t *testing.T) {
	w := newGateWaiters(t)
	var mu sync.Mutex
	var got []bool
	g := newGate(1, func(waiting bool) {
		mu.Lock()
		got = append(got, waiting)
		mu.Unlock()
	})
	mustReport := func(want string) {
		t.Helper()
		var reported string
		for deadline := time.Now().Add(gateWait); time.Now().Before(deadline); time.Sleep(time.Millisecond) {
			mu.Lock()
			reported = fmt.Sprint(got)
			mu.Unlock()
			if reported == want {
				return
			}
		}
		t.Fatalf("waits reported = %s, want %s", reported, want)
	}

	// A free slot: nobody waits.
	if !g.Take(w.leave) {
		t.Fatalf("Take() of the free slot = false, want true")
	}
	mustReport("[]")

	// A sender that waits and gets a slot.
	first := w.take(g)
	mustReport("[true]")
	g.Refill()
	mustTake(t, first, true)
	mustReport("[true false]")

	// A sender that waits and leaves the line.
	leave := make(chan struct{})
	second := w.takeWith(g, leave)
	mustReport("[true false true]")
	close(leave)
	mustTake(t, second, false)
	mustReport("[true false true false]")
}

// TestGate_LeaveAfterARefillDoesNotAddSlots covers a sender that leaves the
// line at the moment at which it is given a slot. It passes the slot on. If a
// Refill has set all slots free in between, there is nothing to pass on: the
// gate must not end up with more free slots than it has.
//
// The sender has a slot and a reason to leave at once, and takes one of the
// two at random, so the case is played many times.
func TestGate_LeaveAfterARefillDoesNotAddSlots(t *testing.T) {
	const slots = 2
	left := 0
	for range 200 {
		leave := make(chan struct{})
		var g *gate
		// The gate calls onWait when the sender is in the line, before the
		// sender starts to wait.
		g = newGate(slots, func(waiting bool) {
			if !waiting {
				return
			}
			g.Refill() // The sender is given a slot.
			close(leave)
			g.Refill() // All slots are free again.
		})
		for range slots {
			if !g.Take(nil) {
				t.Fatalf("Take() of a free slot = false, want true")
			}
		}
		if !g.Take(leave) {
			left++
		}
		g.mu.Lock()
		free := g.free
		g.mu.Unlock()
		if free > slots {
			t.Fatalf("free slots after a sender left the line with a slot = %d, want at most %d", free, slots)
		}
	}
	if left == 0 {
		t.Errorf("no sender left the line in 200 tries, want about half of them: the test did not reach its case")
	}
}

// TestGate_WaitersBurstLeavesNoStalePointers verifies that after a burst of
// more waiters than slots has been drained, the backing array is retained and
// no freed slot still points to a waiter.
func TestGate_WaitersBurstLeavesNoStalePointers(t *testing.T) {
	w := newGateWaiters(t)
	g := newGate(2, nil)
	for range 2 {
		if !g.Take(w.leave) {
			t.Fatalf("Take() of free slot = false, want true")
		}
	}

	const burst = 10
	pending := make([]<-chan bool, burst)
	for i := range burst {
		pending[i] = w.take(g)
		waitWaiting(t, g, i+1)
	}

	for i := 0; i < burst; i += 2 {
		g.Refill()
		mustTake(t, pending[i], true)
		mustTake(t, pending[i+1], true)
	}

	g.mu.Lock()
	defer g.mu.Unlock()
	if got := len(g.waiters); got != 0 {
		t.Fatalf("len(waiters) = %d after draining %d waiters, want 0", got, burst)
	}
	if got := cap(g.waiters); got < burst {
		t.Fatalf("cap(waiters) = %d after draining %d waiters, want >= %d (backing array retained)", got, burst, burst)
	}
	for i, p := range g.waiters[:cap(g.waiters)] {
		if p != nil {
			t.Errorf("waiters backing slot[%d] = %p after draining %d waiters, want nil", i, p, burst)
		}
	}
}
