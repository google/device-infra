package rxconn

import "testing"

func TestOutbox_PopsInPutOrderAndEndFollowsItems(t *testing.T) {
	o := newOutbox()
	if got := o.Next(); got != workIdle {
		t.Fatalf("Next() on empty outbox = %v, want %v", got, workIdle)
	}
	o.Put(outData, []byte("a"))
	o.Put(outFin, nil)
	o.End()
	o.End()
	// Nothing new is accepted behind the end mark.
	o.Put(outData, []byte("late"))

	if got := o.Len(); got != 2 {
		t.Errorf("Len() = %d, want 2", got)
	}
	for i, want := range []outSignal{outData, outFin} {
		if got := o.Next(); got != workItem {
			t.Fatalf("Next() #%d = %v, want %v", i, got, workItem)
		}
		item, ok := o.Pop()
		if !ok || item.sig != want {
			t.Errorf("Pop() #%d = (%v, %t), want (%v, true)", i, item.sig, ok, want)
		}
	}
	if _, ok := o.Pop(); ok {
		t.Errorf("Pop() on an empty outbox = (_, true), want (_, false)")
	}
	if got := o.Next(); got != workEnd {
		t.Errorf("Next() after all items popped = %v, want %v", got, workEnd)
	}
}

func TestOutbox_CloseDropsAndWakes(t *testing.T) {
	o := newOutbox()
	o.Put(outData, []byte("a"))
	o.Put(outRst, nil)
	o.WNDDue()
	o.End()
	if o.IsClosed() {
		t.Fatalf("IsClosed() = true before Close()")
	}
	select {
	case <-o.Closed():
		t.Fatalf("Closed() is closed before Close()")
	default:
	}

	o.Close()
	o.Close()

	if !o.IsClosed() {
		t.Errorf("IsClosed() = false after Close()")
	}
	select {
	case <-o.Closed():
	default:
		t.Errorf("Closed() is still open after Close()")
	}
	if got := o.Len(); got != 0 {
		t.Errorf("Len() after Close() = %d, want 0", got)
	}
	if got := o.Next(); got != workClosed {
		t.Errorf("Next() after Close() = %v, want %v", got, workClosed)
	}
	o.Put(outData, []byte("b"))
	o.End()
	o.WNDDue()
	if got := o.Len(); got != 0 {
		t.Errorf("Len() after Put() on a closed outbox = %d, want 0", got)
	}
	if got := o.Next(); got != workClosed {
		t.Errorf("Next() after Put/End/WNDDue on a closed outbox = %v, want %v", got, workClosed)
	}
}

// hasToken reports whether ch holds a token, and takes it.
func hasToken(ch <-chan struct{}) bool {
	select {
	case <-ch:
		return true
	default:
		return false
	}
}

// TestOutbox_WNDCoalescesAndDrainsUrgent checks that several WNDDue calls
// produce one workWND, go ahead of queued items and the end mark, drain
// Urgent, and that WNDDue does nothing once End has been called.
func TestOutbox_WNDCoalescesAndDrainsUrgent(t *testing.T) {
	o := newOutbox()
	o.Put(outData, []byte("a"))
	o.WNDDue()
	o.WNDDue()
	o.End()

	if got := o.Next(); got != workWND {
		t.Fatalf("Next() with WND due = %v, want %v", got, workWND)
	}
	if hasToken(o.Urgent()) {
		t.Errorf("Urgent() still has a token after Next() consumed WND")
	}
	// The second WNDDue coalesced into the first, so items come next.
	if got := o.Next(); got != workItem {
		t.Fatalf("Next() after WND consumed = %v, want %v", got, workItem)
	}
	if _, ok := o.Pop(); !ok {
		t.Fatalf("Pop() = false, want true")
	}
	if got := o.Next(); got != workEnd {
		t.Fatalf("Next() after item popped = %v, want %v", got, workEnd)
	}
	// WNDDue after End sets nothing and sends no wake/urgent signal.
	hasToken(o.Wake())
	hasToken(o.Urgent())
	o.WNDDue()
	if got := o.Next(); got != workEnd {
		t.Errorf("Next() after WNDDue on ended outbox = %v, want %v", got, workEnd)
	}
	if hasToken(o.Wake()) {
		t.Errorf("Wake() got a token after WNDDue on ended outbox")
	}
	if hasToken(o.Urgent()) {
		t.Errorf("Urgent() got a token after WNDDue on ended outbox")
	}
	// Close still takes priority over End.
	o.Close()
	if got := o.Next(); got != workClosed {
		t.Errorf("Next() after Close() = %v, want %v", got, workClosed)
	}
}

// TestOutbox_Wakes checks which waits of the consumer and of the producer each
// change ends.
func TestOutbox_Wakes(t *testing.T) {
	tests := []struct {
		name                        string
		do                          func(o *outbox)
		wantWake, wantUrgent, taken bool
	}{
		{name: "put", do: func(o *outbox) { o.Put(outFin, nil) }, wantWake: true},
		{name: "end", do: func(o *outbox) { o.End() }, wantWake: true},
		{name: "wnd_due", do: func(o *outbox) { o.WNDDue() }, wantWake: true, wantUrgent: true},
		{name: "close", do: func(o *outbox) { o.Close() }, wantWake: true, wantUrgent: true},
		{
			name: "pop_data",
			do: func(o *outbox) {
				o.Put(outData, []byte("a"))
				hasToken(o.Wake())
				o.Pop()
			},
			taken: true,
		},
		{
			name: "pop_marker",
			do: func(o *outbox) {
				o.Put(outFin, nil)
				hasToken(o.Wake())
				o.Pop()
			},
		},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			o := newOutbox()
			tc.do(o)
			if got := hasToken(o.Wake()); got != tc.wantWake {
				t.Errorf("Wake() has a token = %t, want %t", got, tc.wantWake)
			}
			if got := hasToken(o.Urgent()); got != tc.wantUrgent {
				t.Errorf("Urgent() has a token = %t, want %t", got, tc.wantUrgent)
			}
			if got := hasToken(o.Taken()); got != tc.taken {
				t.Errorf("Taken() has a token = %t, want %t", got, tc.taken)
			}
		})
	}
}

// TestOutbox_Full checks the limit that the producer waits on: the queue is
// full with outboxReads data items, markers do not count, and one Pop of data
// makes room again.
func TestOutbox_Full(t *testing.T) {
	if outboxReads != 4 {
		t.Errorf("outboxReads = %d, want 4", outboxReads)
	}
	o := newOutbox()
	for i := range outboxReads {
		if o.Full() {
			t.Fatalf("Full() = true with %d reads queued, want false below %d", i, outboxReads)
		}
		o.Put(outData, []byte("a"))
	}
	if !o.Full() {
		t.Errorf("Full() = false with %d reads queued, want true", outboxReads)
	}
	o.Put(outFin, nil)
	if !o.Full() {
		t.Errorf("Full() = false with %d reads and a marker queued, want true", outboxReads)
	}
	o.Pop()
	if o.Full() {
		t.Errorf("Full() = true after one read was taken, want false")
	}
	if !hasToken(o.Taken()) {
		t.Errorf("Taken() has no token after a read was taken from a full queue, want one")
	}

	for range outboxReads {
		o.Put(outData, []byte("b"))
	}
	o.Close()
	if o.Full() {
		t.Errorf("Full() = true after Close(), want false")
	}
}

// TestOutbox_ReusesBackingSliceAndClearsSlots checks that Pop shifts items
// down and clears the freed slot, and Close clears items while keeping the
// slice's backing array for reuse.
func TestOutbox_ReusesBackingSliceAndClearsSlots(t *testing.T) {
	o := newOutbox()
	o.Put(outData, []byte("first"))
	o.Put(outData, []byte("second"))
	o.mu.Lock()
	firstCap := cap(o.items)
	o.mu.Unlock()

	for i := range 50 {
		if _, ok := o.Pop(); !ok {
			t.Fatalf("Pop() #%d = false, want an item", i)
		}
		o.mu.Lock()
		full := o.items[:cap(o.items)]
		stale := full[len(o.items)].data != nil
		o.mu.Unlock()
		if stale {
			t.Fatalf("after Pop() #%d: freed slot still holds taken data", i)
		}
		o.Put(outData, []byte("next"))
	}
	o.mu.Lock()
	if cap(o.items) != firstCap {
		t.Errorf("cap(items) grew from %d to %d with steady length", firstCap, cap(o.items))
	}
	o.mu.Unlock()

	o.Close()
	o.mu.Lock()
	defer o.mu.Unlock()
	if len(o.items) != 0 || cap(o.items) != firstCap {
		t.Errorf("after Close(): len=%d cap=%d, want len=0 cap=%d", len(o.items), cap(o.items), firstCap)
	}
	for i, item := range o.items[:cap(o.items)] {
		if item.data != nil {
			t.Errorf("after Close(): backing slot %d still holds data", i)
		}
	}
}

func TestLatchAndDrain(t *testing.T) {
	l := newLatch()
	if l.IsClosed() {
		t.Errorf("IsClosed() = true on a new latch, want false")
	}
	l.Close()
	l.Close()
	if !l.IsClosed() {
		t.Errorf("IsClosed() = false after Close(), want true")
	}
	select {
	case <-l.Wait():
	default:
		t.Errorf("Wait() is still open after Close()")
	}

	ch := make(chan struct{}, 1)
	drain(ch)
	signal(ch)
	signal(ch)
	drain(ch)
	if hasToken(ch) {
		t.Errorf("channel still has a token after drain()")
	}
}
