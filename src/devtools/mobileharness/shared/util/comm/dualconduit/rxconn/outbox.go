package rxconn

import "sync"

// outItem is a signal that waits to be sent to the remote side.
type outItem struct {
	sig  outSignal
	data []byte
}

// outWork says what the consumer should do next.
type outWork int

const (
	workIdle outWork = iota
	workClosed
	workWND
	workItem
	workEnd
)

// outboxReads is how many data items the outbox holds before Full reports
// true. More reads save wake-ups and CPU time; fewer make a small request on a
// slow path wait a little less. See "Why these values" in rxconn/design.md.
const outboxReads = 4

// outbox is a message queue that holds outbound signals in order, plus a WND
// flag. It shares queueState and wake signaling with inbox, with five intended
// asymmetries:
//
//   - Only the outbox applies back-pressure to its producer (Full and Taken).
//   - Only the outbox has a WND flag that goes before queued items (WNDDue and
//     Urgent). The limit itself lives in recvWindow.
//   - Only the outbox keeps message boundaries: one data item is one payload
//     and one gate slot.
//   - Only the outbox exposes a Closed channel for waits outside the outbox.
//   - The inbox drops its slice when empty (it can hold about
//     window/readBufferSize chunks), while the outbox keeps its backing array
//     (a few items).
type outbox struct {
	// wake gets a token on Put, End, WNDDue and Close. urgent gets one on
	// WNDDue and Close, so a consumer waiting for a gate slot leaves that
	// wait. taken gets a token when Pop takes a data item. Only the consumer
	// waits on wake and urgent, and only the producer on taken.
	wake, urgent, taken chan struct{}

	mu    sync.Mutex
	items []outItem
	// reads is the number of data items in items, for producer back-pressure.
	reads  int
	wndDue bool
	state  queueState
	closed *latch
}

func newOutbox() *outbox {
	return &outbox{
		wake:   make(chan struct{}, 1),
		urgent: make(chan struct{}, 1),
		taken:  make(chan struct{}, 1),
		closed: newLatch(),
	}
}

// Put appends sig to the item queue, unless the outbox is ended or closed.
func (o *outbox) Put(sig outSignal, data []byte) {
	o.mu.Lock()
	if o.state != queueOpen {
		o.mu.Unlock()
		return
	}
	o.items = append(o.items, outItem{sig: sig, data: data})
	if sig == outData {
		o.reads++
	}
	o.mu.Unlock()
	signal(o.wake)
}

// End sets the end mark behind the items that the outbox holds. It does
// nothing if the mark is already set or the outbox is closed.
func (o *outbox) End() {
	o.mu.Lock()
	if o.state == queueOpen {
		o.state = queueEnded
	}
	o.mu.Unlock()
	signal(o.wake)
}

// Close drops what the outbox holds and makes it accept nothing more.
func (o *outbox) Close() {
	o.mu.Lock()
	clear(o.items)
	o.items = o.items[:0]
	o.reads = 0
	o.wndDue = false
	o.state = queueClosed
	o.closed.Close()
	o.mu.Unlock()
	signal(o.wake)
	signal(o.urgent)
}

// WNDDue notes that a new limit waits to be sent, unless the outbox has ended
// or is closed. End is called only when the Conn enters CLOSED, so no WND is
// queued after it.
func (o *outbox) WNDDue() {
	o.mu.Lock()
	if o.state != queueOpen {
		o.mu.Unlock()
		return
	}
	o.wndDue = true
	o.mu.Unlock()
	signal(o.wake)
	signal(o.urgent)
}

// Next reports what the consumer should do next, decided under one lock in
// priority order: stop (workClosed), send a WND (workWND), send an item
// (workItem), complete the stream (workEnd), or wait on Wake (workIdle).
func (o *outbox) Next() outWork {
	o.mu.Lock()
	defer o.mu.Unlock()
	if o.state == queueClosed {
		return workClosed
	}
	if o.wndDue {
		o.wndDue = false
		drain(o.urgent)
		return workWND
	}
	if len(o.items) > 0 {
		return workItem
	}
	if o.state == queueEnded {
		return workEnd
	}
	return workIdle
}

// Pop removes and returns the oldest queued item.
func (o *outbox) Pop() (outItem, bool) {
	o.mu.Lock()
	if len(o.items) == 0 {
		o.mu.Unlock()
		return outItem{}, false
	}
	item := o.items[0]
	// Shift items down and clear the freed slot so the backing slice is
	// reused without keeping taken data alive.
	last := len(o.items) - 1
	copy(o.items, o.items[1:])
	o.items[last] = outItem{}
	o.items = o.items[:last]
	if item.sig == outData {
		o.reads--
	}
	o.mu.Unlock()
	if item.sig == outData {
		signal(o.taken)
	}
	return item, true
}

// Len returns the number of queued items.
func (o *outbox) Len() int {
	o.mu.Lock()
	defer o.mu.Unlock()
	return len(o.items)
}

// Full reports whether the outbox holds as many data items as it may.
func (o *outbox) Full() bool {
	o.mu.Lock()
	defer o.mu.Unlock()
	return o.reads >= outboxReads
}

// Closed returns a channel that is closed once the outbox is closed.
func (o *outbox) Closed() <-chan struct{} { return o.closed.Wait() }

// IsClosed reports whether the outbox is closed.
func (o *outbox) IsClosed() bool { return o.closed.IsClosed() }

// Wake returns a channel that gets a token on Put, End, WNDDue and Close.
func (o *outbox) Wake() <-chan struct{} { return o.wake }

// Urgent returns a channel that gets a token on WNDDue and Close.
func (o *outbox) Urgent() <-chan struct{} { return o.urgent }

// Taken returns a channel that gets a token when Pop takes a data item.
func (o *outbox) Taken() <-chan struct{} { return o.taken }
