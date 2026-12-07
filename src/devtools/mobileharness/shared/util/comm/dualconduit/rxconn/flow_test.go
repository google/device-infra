package rxconn

import (
	"context"
	"errors"
	"fmt"
	"net"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/jjeffcaii/reactor-go/scheduler"
	"github.com/rsocket/rsocket-go/payload"
	"github.com/rsocket/rsocket-go/rx"
)

// The tests in this file cover flow control (protocol 2) and the parts that
// every protocol got with it: the inbox with its writer, the sender, and the
// gate. Each test plays the remote side and the local peer of one Conn, step
// by step.

const (
	// win is the window of the Conn under test: the smallest one. One step
	// of it is one payload of the largest size.
	win = MinWindow
	// peerWin is the window that the fake remote side gives.
	peerWin = 1 << 20
)

// x returns n bytes of data.
func x(n int) string { return strings.Repeat("x", n) }

func (p *fakePeer) sendWND(limit uint64) {
	p.in.Next(payload.New(nil, wndMetadata(limit)))
}

// sendOpening plays the payload that opens a stream of protocol 2: data and
// the first limit of the Requester.
func (p *fakePeer) sendOpening(data string, limit uint64) {
	p.in.Next(payload.New([]byte(data), wndMetadata(limit)))
}

// fakeGate is a gate whose slots the test hands out.
type fakeGate struct {
	slots chan struct{}

	mu       sync.Mutex
	taken    int
	released int
	onTake   func()
}

func newFakeGate() *fakeGate { return &fakeGate{slots: make(chan struct{}, 1024)} }

func (g *fakeGate) Take(leave <-chan struct{}) bool {
	select {
	case <-g.slots:
		g.mu.Lock()
		g.taken++
		onTake := g.onTake
		g.mu.Unlock()
		if onTake != nil {
			onTake()
		}
		return true
	case <-leave:
		return false
	}
}

// setOnTake makes the gate call fn each time a sender has got a slot, before
// the sender goes on.
func (g *fakeGate) setOnTake(fn func()) {
	g.mu.Lock()
	g.onTake = fn
	g.mu.Unlock()
}

func (g *fakeGate) Release() {
	g.mu.Lock()
	g.released++
	g.mu.Unlock()
	g.slots <- struct{}{}
}

// grant makes n slots free.
func (g *fakeGate) grant(n int) {
	for range n {
		g.slots <- struct{}{}
	}
}

func (g *fakeGate) counts() (taken, released int) {
	g.mu.Lock()
	defer g.mu.Unlock()
	return g.taken, g.released
}

// fakeMetricsCounts holds the counters recorded by fakeMetrics so snapshot
// returns them without copying a sync.Mutex.
type fakeMetricsCounts struct {
	// creditWaiting and inboxFull are the numbers of waits and of full
	// inboxes that are going on now. creditWaits and fulls count how many
	// began.
	creditWaiting, creditWaits int
	inboxFull, fulls           int
	inboxBytes, minInboxBytes  int
	protocolErrors             int
	// leftBehind counts the payloads reported as not delivered inside
	// their hand-over, and givenUp those that the sender gave up on.
	leftBehind, givenUp int
}

// fakeMetrics records what a Conn reports.
type fakeMetrics struct {
	mu sync.Mutex
	fakeMetricsCounts
}

func (m *fakeMetrics) CreditWait(waiting bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if waiting {
		m.creditWaiting++
		m.creditWaits++
	} else {
		m.creditWaiting--
	}
}

func (m *fakeMetrics) InboxFull(full bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if full {
		m.inboxFull++
		m.fulls++
	} else {
		m.inboxFull--
	}
}

func (m *fakeMetrics) InboxBytes(delta int) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.inboxBytes += delta
	if m.inboxBytes < m.minInboxBytes {
		m.minInboxBytes = m.inboxBytes
	}
}

func (m *fakeMetrics) ProtocolError() {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.protocolErrors++
}

func (m *fakeMetrics) LeftBehind(givenUp bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if givenUp {
		m.givenUp++
	} else {
		m.leftBehind++
	}
}

func (m *fakeMetrics) snapshot() fakeMetricsCounts {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.fakeMetricsCounts
}

// eventually waits until cond holds.
func eventually(t *testing.T, what string, cond func() bool) {
	t.Helper()
	for deadline := time.Now().Add(waitTime); time.Now().Before(deadline); time.Sleep(time.Millisecond) {
		if cond() {
			return
		}
	}
	t.Fatalf("%s: not within %v", what, waitTime)
}

// holdConn is a local socket whose writes wait until the test lets them go.
// It stands for a local peer that does not read.
//
// It does not embed the TCP connection: net.Buffers would then write to the
// connection behind it and pass Write by.
type holdConn struct {
	net.Conn
	tcp *net.TCPConn
	// release is closed when writes may go on, and closed when the
	// connection is closed.
	release, closed chan struct{}
	releaseOnce     sync.Once
	closeOnce       sync.Once

	mu sync.Mutex
	// writeErr, if not nil, is what every write returns.
	writeErr error
}

func newHoldConn(tcp *net.TCPConn) *holdConn {
	return &holdConn{Conn: tcp, tcp: tcp, release: make(chan struct{}), closed: make(chan struct{})}
}

func (c *holdConn) Write(b []byte) (int, error) {
	select {
	case <-c.release:
	case <-c.closed:
		return 0, net.ErrClosed
	}
	c.mu.Lock()
	err := c.writeErr
	c.mu.Unlock()
	if err != nil {
		return 0, err
	}
	return c.tcp.Write(b)
}

func (c *holdConn) Close() error {
	c.closeOnce.Do(func() { close(c.closed) })
	return c.tcp.Close()
}

func (c *holdConn) CloseWrite() error       { return c.tcp.CloseWrite() }
func (c *holdConn) SetLinger(sec int) error { return c.tcp.SetLinger(sec) }
func (c *holdConn) letGo()                  { c.releaseOnce.Do(func() { close(c.release) }) }
func (c *holdConn) failWrites(err error) {
	c.mu.Lock()
	c.writeErr = err
	c.mu.Unlock()
	c.letGo()
}

// flowOpts says how a Conn of protocol 2 is set up for a test.
type flowOpts struct {
	gate    *fakeGate
	metrics *fakeMetrics
	// hold: the local socket takes no write until the test lets it go.
	hold bool
	// protocol is the protocol of the conduit. 0 here means protocol 2.
	protocol int32
	// protocol0: the conduit speaks protocol 0.
	protocol0 bool
}

func (o flowOpts) options() []Option {
	protocol := int32(2)
	if o.protocol != 0 {
		protocol = o.protocol
	}
	if o.protocol0 {
		protocol = 0
	}
	opts := []Option{WithConduit("test"), WithProtocol(protocol), WithWindow(win)}
	if o.gate != nil {
		opts = append(opts, WithGate(o.gate))
	}
	if o.metrics != nil {
		opts = append(opts, WithMetrics(o.metrics))
	}
	return opts
}

// flowHarness is a harness whose Conn speaks protocol 2, unless its options
// say otherwise.
type flowHarness struct {
	*harness
	// held is the local socket of the Conn, if its writes are held.
	held *holdConn
	// dialled is closed when the dial of a Responder may return, and
	// dialErr is what it returns then, if not nil. dialCtxDone is closed
	// when the context of the dial has ended.
	dialled     chan struct{}
	dialErr     error
	dialCtxDone chan struct{}
}

func (h *flowHarness) localSocket(o flowOpts) net.Conn {
	if o.hold {
		h.held = newHoldConn(h.sock)
		return h.held
	}
	return h.sock
}

// newFlowRequester returns a harness whose Conn is a Requester in INIT.
func newFlowRequester(t *testing.T, o flowOpts) *flowHarness {
	t.Helper()
	h := &flowHarness{harness: newHarness(t)}
	h.conn = Open(h.ctx, h.localSocket(o), h.peer.open, o.options()...)
	h.requester = true
	return h
}

// newFlowResponder returns a harness whose Conn is a Responder that is
// connecting to its destination. The dial returns when the test calls
// connect.
func newFlowResponder(t *testing.T, o flowOpts) *flowHarness {
	t.Helper()
	h := &flowHarness{harness: newHarness(t), dialled: make(chan struct{}), dialCtxDone: make(chan struct{})}
	sock := h.localSocket(o)
	dial := func(ctx context.Context) (net.Conn, error) {
		context.AfterFunc(ctx, func() { close(h.dialCtxDone) })
		select {
		case <-h.dialled:
		case <-ctx.Done():
			return nil, ctx.Err()
		}
		if h.dialErr != nil {
			return nil, h.dialErr
		}
		return sock, nil
	}
	conn, out := AcceptDial(h.ctx, dial, h.peer.incoming(), o.options()...)
	h.conn = conn
	h.peer.subscribe(out, rx.RequestMax)
	return h
}

// connect lets the dial of a Responder return.
func (h *flowHarness) connect() { close(h.dialled) }

func openingOf(data string) string { return fmt.Sprintf("open:%d:%s", win, data) }
func wndOf(limit int) string       { return fmt.Sprintf("WND:%d", limit) }

// establish brings the Conn to the point where both sides may send data: the
// stream is open, the destination is connected, and each side has a limit
// from the other. The payload that opened the stream was "hello".
func (h *flowHarness) establish() {
	h.t.Helper()
	if h.requester {
		h.write("hello")
		h.peer.mustReceive(openingOf("hello"))
		h.peer.confirm()
		h.peer.sendWND(5 + peerWin)
		return
	}
	h.connect()
	h.peer.sendOpening("hello", peerWin)
	if h.held != nil {
		h.held.letGo()
	}
	if got, _, err := readLocal(h.local, 5, false); err != nil || got != "hello" {
		h.t.Fatalf("readLocal() = (%q, %v), want (\"hello\", nil)", got, err)
	}
	h.peer.mustReceive(wndOf(5 + win))
}

// reachFlow brings the Conn into state s.
func (h *flowHarness) reachFlow(s State) {
	h.t.Helper()
	h.establish()
	running := runningOf(h.conn)
	switch s {
	case StateHalfClosedLocal:
		h.inject(evLFin)
		h.peer.mustReceive("FIN")
	case StateHalfClosedRemote:
		h.peer.sendMarker("dcon:fin")
	case StateClosed:
		h.peer.sendMarker("dcon:rst")
		h.peer.mustReceive("complete")
	}
	if got := waitState(h.conn, s); got != s {
		h.t.Fatalf("reachFlow(%v): State() = %v, want %v", s, got, s)
	}
	if s == StateHalfClosedRemote {
		waitWriterReturned(h.t, h.conn, running)
	}
}

// mustEnd checks that the stream ends once the remote side has completed
// its direction.
func (h *flowHarness) mustEnd() {
	h.t.Helper()
	if h.peer.isOpened() || !h.requester {
		h.peer.in.Complete()
	}
	if !waitReturns(h.conn, waitTime) {
		h.t.Fatalf("Wait() did not return within %v", waitTime)
	}
}

func (h *flowHarness) mustReadLocal(want string) {
	h.t.Helper()
	if got, _, err := readLocal(h.local, len(want), false); err != nil || got != want {
		h.t.Fatalf("readLocal() = (%.40q, %v), want (%.40q, nil)", got, err, want)
	}
}

func (h *flowHarness) mustSeeLocalEnd(wantData, wantEnd string) {
	h.t.Helper()
	if got, end, err := readLocal(h.local, 0, true); err != nil || got != wantData || end != wantEnd {
		h.t.Fatalf("readLocal() = (%.40q, %q, %v), want (%.40q, %q, nil)", got, end, err, wantData, wantEnd)
	}
}

// ---- protocol 2: the rules ----

// TestFlow_OpeningPayload covers rule 2: the payload that opens a stream has
// data and the first limit of the Requester, and the read that fills it
// needs no credit.
func TestFlow_OpeningPayload(t *testing.T) {
	tests := []struct {
		name string
		data string
	}{
		{name: "one_byte", data: "a"},
		{name: "some_bytes", data: "hello"},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			h := newFlowRequester(t, flowOpts{})

			h.write(tc.data)

			h.peer.mustReceive(openingOf(tc.data))
		})
	}
}

// TestFlow_OpeningPayloadIsAtMost32KiB covers a client that sends more than
// one payload holds before the stream is open.
func TestFlow_OpeningPayloadIsAtMost32KiB(t *testing.T) {
	t.Parallel()
	h := newFlowRequester(t, flowOpts{})

	h.write(x(readBufferSize + 100))

	select {
	case got := <-h.peer.sent:
		data, ok := strings.CutPrefix(got, fmt.Sprintf("open:%d:", win))
		if !ok || len(data) == 0 || len(data) > readBufferSize {
			t.Errorf("peer received %.40q with %d bytes of data, want the opening payload with 1 to %d bytes", got, len(data), readBufferSize)
		}
	case <-time.After(waitTime):
		t.Fatalf("peer received nothing within %v, want the opening payload", waitTime)
	}
	h.peer.mustReceive()
}

// TestFlow_RequesterWaitsForTheFirstWND covers rule 3: after the payload that
// opens the stream, the Requester sends no data until the first WND of the
// Responder has arrived. The REQUEST_N alone does not let it go on.
func TestFlow_RequesterWaitsForTheFirstWND(t *testing.T) {
	t.Parallel()
	h := newFlowRequester(t, flowOpts{})
	h.write("hello")
	h.peer.mustReceive(openingOf("hello"))
	h.write("more")
	h.peer.mustReceive()

	h.peer.confirm()
	h.peer.mustReceive()

	h.peer.sendWND(5 + peerWin)
	h.peer.mustReceive("data:more")
}

// TestFlow_ReaderStopsAtTheLimit covers rule 1: a side never sends data
// beyond the highest limit that it has received.
func TestFlow_ReaderStopsAtTheLimit(t *testing.T) {
	roles := []struct {
		name string
		new  func(*testing.T, flowOpts) *flowHarness
		// sent is how many bytes the Conn has sent when it is established.
		sent int
	}{
		{name: "requester", new: newFlowRequester, sent: 5},
		{name: "responder", new: newFlowResponder, sent: 0},
	}
	for _, role := range roles {
		t.Run(role.name, func(t *testing.T) {
			t.Parallel()
			h := role.new(t, flowOpts{})
			// The remote side gives room for 10 bytes of data.
			if h.requester {
				h.write("hello")
				h.peer.mustReceive(openingOf("hello"))
				h.peer.confirm()
				h.peer.sendWND(uint64(role.sent + 10))
			} else {
				h.connect()
				h.peer.sendOpening("hello", uint64(role.sent+10))
				h.mustReadLocal("hello")
				h.peer.mustReceive(wndOf(5 + win))
			}

			h.write(x(25))

			h.peer.mustReceive("data:" + x(10))

			// A WND that is not higher changes nothing.
			h.peer.sendWND(uint64(role.sent + 10))
			h.peer.sendWND(uint64(role.sent + 5))
			h.peer.mustReceive()

			h.peer.sendWND(uint64(role.sent + 22))
			h.peer.mustReceive("data:" + x(12))

			h.peer.sendWND(uint64(role.sent + 1000))
			h.peer.mustReceive("data:" + x(3))
		})
	}
}

// TestFlow_ResponderFirstWND covers rule 4: the Responder sends its first WND
// when it has connected to the destination and has written the payload that
// opened the stream. Its limit is the size of that payload plus the window.
func TestFlow_ResponderFirstWND(t *testing.T) {
	t.Parallel()
	h := newFlowResponder(t, flowOpts{hold: true})
	h.peer.sendOpening("hello", peerWin)
	// Not before the destination is connected.
	h.peer.mustReceive()

	h.connect()
	// Not before the payload is written.
	h.peer.mustReceive()

	h.held.letGo()
	h.mustReadLocal("hello")
	h.peer.mustReceive(wndOf(5 + win))
}

// TestFlow_ResponderSendsOnceItHasTheOpeningPayload covers rule 5, and a
// connect that ends before the payload that opens the stream has arrived:
// rsocket-go delivers that payload only when the REQUEST_N is written.
func TestFlow_ResponderSendsOnceItHasTheOpeningPayload(t *testing.T) {
	t.Parallel()
	h := newFlowResponder(t, flowOpts{})
	h.connect()
	// The destination speaks first. The Responder has no limit yet.
	h.write("early")
	h.peer.mustReceive()

	h.peer.sendOpening("hello", peerWin)

	h.mustReadLocal("hello")
	// The Responder needs no WND after the opening payload to start. Its
	// first WND and its data are not in a fixed order.
	got, extra, timedOut := h.peer.checkSent("", "")
	want1, want2 := []string{wndOf(5 + win), "data:early"}, []string{"data:early", wndOf(5 + win)}
	if timedOut || extra != "" || !(equalStrings(got, want1) || equalStrings(got, want2)) {
		t.Errorf("peer received (%v, extra=%q, timeout=%t), want %v in any order", got, extra, timedOut, want1)
	}
}

// TestFlow_WhenAWNDIsDue covers the WNDs after the first one: the receiver
// tells a new limit when one step of its window has been written to its
// local peer, and the limit is what was written plus the window.
func TestFlow_WhenAWNDIsDue(t *testing.T) {
	roles := []struct {
		name string
		new  func(*testing.T, flowOpts) *flowHarness
		// written is how many bytes the Conn has written when it is
		// established.
		written int
	}{
		{name: "requester", new: newFlowRequester, written: 0},
		{name: "responder", new: newFlowResponder, written: 5},
	}
	for _, role := range roles {
		t.Run(role.name, func(t *testing.T) {
			t.Parallel()
			h := role.new(t, flowOpts{})
			h.establish()
			const step = win / wndSteps

			h.peer.send(x(step - 1))
			h.mustReadLocal(x(step - 1))
			h.peer.mustReceive()

			h.peer.send("y")
			h.mustReadLocal("y")
			h.peer.mustReceive(wndOf(role.written + step + win))

			h.peer.send(x(step))
			h.mustReadLocal(x(step))
			h.peer.mustReceive(wndOf(role.written + 2*step + win))
		})
	}
}

// TestFlow_MultipleWNDsCoalesceToNewestNoted covers several WNDDue calls
// before the sender runs: once the sender is unblocked it sends one WND
// carrying the newest recvWindow.Noted() limit.
func TestFlow_MultipleWNDsCoalesceToNewestNoted(t *testing.T) {
	t.Parallel()
	h := newFlowRequester(t, flowOpts{})
	h.write("hello")
	h.peer.mustReceive(openingOf("hello"))

	const step = win / wndSteps
	// The sender waits for peer confirmation while the writer delivers two
	// steps to the local socket, triggering two WNDDue calls.
	h.peer.send(x(step))
	h.mustReadLocal(x(step))
	h.peer.send(x(step))
	h.mustReadLocal(x(step))
	eventually(t, "recvWindow noted the newest limit", func() bool {
		return h.conn.rcv.Noted() == uint64(2*step+win)
	})
	h.peer.mustReceive()

	h.peer.confirm()

	h.peer.mustReceive(wndOf(2*step + win))
	h.peer.mustReceive()
}

// TestFlow_NothingFollowsComplete covers a stream that ends while a WND is
// due. The last data is written to the local peer, which makes a WND due, and
// the end of the inbound data closes the stream right behind it. The WND
// goes out before the Complete, and nothing goes out after the Complete.
func TestFlow_NothingFollowsComplete(t *testing.T) {
	t.Parallel()
	h := newFlowRequester(t, flowOpts{hold: true})
	h.establish()
	if err := h.local.CloseWrite(); err != nil {
		t.Fatalf("local.CloseWrite() unexpected error: %v", err)
	}
	h.peer.mustReceive("FIN")

	// One step of data and the end arrive while the local peer takes
	// nothing.
	const step = win / wndSteps
	h.peer.send(x(step))
	h.peer.sendMarker("dcon:fin")
	h.peer.mustReceive()

	h.held.letGo()
	h.mustSeeLocalEnd(x(step), "eof")
	// mustReceive also fails if anything follows.
	h.peer.mustReceive(wndOf(step+win), "complete")
	h.mustEnd()
}

// TestFlow_ProtocolError covers rule 7: what breaks the protocol, and what
// the Conn does then. It resets the one stream: the remote side is sent the
// RST marker and Complete, and the local peer sees a reset, not a clean end.
func TestFlow_ProtocolError(t *testing.T) {
	type breakFn func(h *flowHarness)
	requesterCases := []struct {
		name string
		do   breakFn
	}{
		{name: "data_beyond_the_limit", do: func(h *flowHarness) { h.peer.send(x(win + 1)) }},
		{name: "wnd_with_a_short_limit", do: func(h *flowHarness) { h.peer.sendMarker("dcon:wnd\x00\x00\x00\x01") }},
		{name: "wnd_with_a_long_limit", do: func(h *flowHarness) { h.peer.sendMarker("dcon:wnd123456789") }},
		{name: "wnd_with_no_limit", do: func(h *flowHarness) { h.peer.sendMarker("dcon:wnd") }},
		{name: "wnd_with_data", do: func(h *flowHarness) { h.peer.sendOpening("data", 1<<30) }},
		{name: "wnd_with_oversized_data", do: func(h *flowHarness) { h.peer.sendOpening(x(readBufferSize+1), 1<<30) }},
	}
	for _, tc := range requesterCases {
		t.Run("requester_"+tc.name, func(t *testing.T) {
			t.Parallel()
			m := &fakeMetrics{}
			h := newFlowRequester(t, flowOpts{metrics: m})
			h.establish()

			tc.do(h)

			h.peer.mustReceive("RST", "complete")
			h.mustSeeLocalEnd("", "reset")
			if got := h.conn.State(); got != StateClosed {
				t.Errorf("State() = %v, want %v", got, StateClosed)
			}
			if got := m.snapshot().protocolErrors; got != 1 {
				t.Errorf("protocol errors reported = %d, want 1", got)
			}
			h.mustEnd()
		})
	}

	responderCases := []struct {
		name string
		do   breakFn
	}{
		{name: "opening_payload_with_no_limit", do: func(h *flowHarness) { h.peer.send("hello") }},
		{name: "opening_payload_with_no_data", do: func(h *flowHarness) { h.peer.sendWND(peerWin) }},
		{name: "opening_payload_with_too_much_data", do: func(h *flowHarness) { h.peer.sendOpening(x(readBufferSize+1), peerWin) }},
		{name: "opening_payload_with_a_short_limit", do: func(h *flowHarness) {
			h.peer.in.Next(payload.New([]byte("hello"), []byte("dcon:wnd\x00\x01")))
		}},
		{name: "opening_payload_that_is_another_marker", do: func(h *flowHarness) { h.peer.sendMarker("dcon:fin") }},
		{name: "data_before_the_first_wnd", do: func(h *flowHarness) {
			h.peer.sendOpening("hello", peerWin)
			h.peer.send("x")
		}},
	}
	for _, tc := range responderCases {
		t.Run("responder_"+tc.name, func(t *testing.T) {
			t.Parallel()
			m := &fakeMetrics{}
			// The destination is not connected yet, so the Responder has
			// given no WND.
			h := newFlowResponder(t, flowOpts{metrics: m})

			tc.do(h)

			h.peer.mustReceive("RST", "complete")
			if got := h.conn.State(); got != StateClosed {
				t.Errorf("State() = %v, want %v", got, StateClosed)
			}
			// The connect ends with the stream.
			select {
			case <-h.dialCtxDone:
			case <-time.After(waitTime):
				t.Errorf("the context of the dial did not end within %v", waitTime)
			}
			if got := m.snapshot().protocolErrors; got != 1 {
				t.Errorf("protocol errors reported = %d, want 1", got)
			}
			h.mustEnd()
		})
	}
}

// TestFlow_ProtocolErrorInEachState covers the cell of R_PROTO_ERR in every
// state in which the stream is open on the remote side.
func TestFlow_ProtocolErrorInEachState(t *testing.T) {
	t.Parallel()
	roles := []struct {
		name string
		new  func(*testing.T, flowOpts) *flowHarness
	}{
		{"requester", newFlowRequester},
		{"responder", newFlowResponder},
	}
	for _, role := range roles {
		for _, s := range []State{StateEstablished, StateHalfClosedLocal, StateHalfClosedRemote} {
			t.Run(role.name+"_"+s.String(), func(t *testing.T) {
				t.Parallel()
				h := role.new(t, flowOpts{})
				h.reachFlow(s)

				h.peer.sendMarker("dcon:wnd")

				h.peer.mustReceive("RST", "complete")
				if got := waitState(h.conn, StateClosed); got != StateClosed {
					t.Fatalf("State() = %v, want %v", got, StateClosed)
				}
				// The local peer sees a reset, unless it had been sent
				// everything and the end before.
				wantEnd := "reset"
				if s == StateHalfClosedRemote {
					wantEnd = "eof"
				}
				h.mustSeeLocalEnd("", wantEnd)
				h.mustEnd()
				if _, err := h.sock.Write([]byte("z")); !errors.Is(err, net.ErrClosed) {
					t.Errorf("sock.Write after R_PROTO_ERR returned %v, want %v", err, net.ErrClosed)
				}
			})
		}
		t.Run(role.name+"_CLOSED", func(t *testing.T) {
			t.Parallel()
			m := &fakeMetrics{}
			h := role.new(t, flowOpts{metrics: m})
			h.reachFlow(StateClosed)

			// A payload that arrives after CLOSED is dropped.
			h.peer.sendMarker("dcon:wnd")
			if st := h.conn.handle(t.Context(), evRProtoErr, nil); !st.valid || st.next != StateClosed || st.out != outNone {
				t.Errorf("handle(CLOSED, R_PROTO_ERR) = %+v, want a valid no-op", st)
			}

			h.peer.mustReceive()
			if got := m.snapshot().protocolErrors; got != 0 {
				t.Errorf("protocol errors reported = %d, want 0", got)
			}
			h.mustEnd()
		})
	}
}

// TestFlow_WNDChangesNoState covers rule 8. A WND for a direction that has
// ended is ignored.
func TestFlow_WNDChangesNoState(t *testing.T) {
	t.Parallel()
	roles := []struct {
		name string
		new  func(*testing.T, flowOpts) *flowHarness
	}{
		{"requester", newFlowRequester},
		{"responder", newFlowResponder},
	}
	for _, role := range roles {
		for _, s := range []State{StateEstablished, StateHalfClosedLocal, StateHalfClosedRemote, StateClosed} {
			t.Run(role.name+"_"+s.String(), func(t *testing.T) {
				t.Parallel()
				h := role.new(t, flowOpts{})
				h.reachFlow(s)

				h.peer.sendWND(1 << 40)

				h.peer.mustReceive()
				if got := h.conn.State(); got != s {
					t.Errorf("State() after a WND = %v, want %v", got, s)
				}
			})
		}
	}
}

// ---- the inbox and the writer ----

// TestFlow_EndStaysBehindTheData covers the end of the inbound data, which
// goes through the inbox: the local peer gets all the data first and then the
// end, also when a Complete arrives right behind the FIN marker.
func TestFlow_EndStaysBehindTheData(t *testing.T) {
	tests := []struct {
		name string
		// end plays the end of the inbound data.
		end func(h *flowHarness)
		o   flowOpts
	}{
		{name: "fin_marker", end: func(h *flowHarness) { h.peer.sendMarker("dcon:fin") }},
		{name: "fin_marker_then_complete", end: func(h *flowHarness) {
			h.peer.sendMarker("dcon:fin")
			h.peer.in.Complete()
		}},
		{name: "complete_alone_on_protocol_0", end: func(h *flowHarness) { h.peer.in.Complete() }, o: flowOpts{protocol0: true}},
		{name: "complete_alone", end: func(h *flowHarness) { h.peer.in.Complete() }, o: flowOpts{protocol: 1}},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			o := tc.o
			o.hold = true
			h := newFlowRequester(t, o)
			h.write("hello")
			<-h.peer.sent
			h.peer.confirm()

			h.peer.send("abc")
			h.peer.send("def")
			tc.end(h)

			// The local peer does not read: nothing is applied yet.
			time.Sleep(quietTime)
			if got := h.conn.State(); got != StateEstablished {
				t.Fatalf("State() while the data waits in the inbox = %v, want %v", got, StateEstablished)
			}

			h.held.letGo()

			h.mustSeeLocalEnd("abcdef", "eof")
			if got := waitState(h.conn, StateHalfClosedRemote); got != StateHalfClosedRemote {
				t.Errorf("State() = %v, want %v", got, StateHalfClosedRemote)
			}
		})
	}
}

// TestFlow_ResetEmptiesTheInbox covers every reset: it is applied at once,
// and what waits in the inbox is dropped. So a stream whose local peer does
// not read can always be freed at once.
func TestFlow_ResetEmptiesTheInbox(t *testing.T) {
	tests := []struct {
		ev       event
		wantSent []string
	}{
		{ev: evRRst, wantSent: []string{"complete"}},
		{ev: evRFail},
		{ev: evCClose},
		{ev: evLRst, wantSent: []string{"RST", "complete"}},
		{ev: evRProtoErr, wantSent: []string{"RST", "complete"}},
	}
	for _, tc := range tests {
		t.Run(tc.ev.String(), func(t *testing.T) {
			t.Parallel()
			m := &fakeMetrics{}
			h := newFlowRequester(t, flowOpts{hold: true, metrics: m})
			h.establish()
			h.peer.send(x(1000))
			h.peer.send(x(1000))
			eventually(t, "the inbox holds the data", func() bool { return m.snapshot().inboxBytes == 2000 })

			if tc.ev == evRProtoErr {
				h.peer.sendMarker("dcon:wnd")
			} else {
				h.inject(tc.ev)
			}

			h.peer.mustReceive(tc.wantSent...)
			if got := waitState(h.conn, StateClosed); got != StateClosed {
				t.Fatalf("State() = %v, want %v", got, StateClosed)
			}
			if tc.ev != evLRst {
				h.mustSeeLocalEnd("", "reset")
			}
			eventually(t, "the inbox is reported empty", func() bool { return m.snapshot().inboxBytes == 0 })
			if tc.ev != evRFail {
				h.mustEnd()
			} else if !waitReturns(h.conn, waitTime) {
				t.Errorf("Wait() did not return within %v", waitTime)
			}
		})
	}
}

// TestFlow_CompleteThenFailedWrite covers a Complete that arrives while data
// still waits in the inbox, and a write of that data that then fails. That
// rsocket-go has ended the inbound direction is noted when the Complete
// arrives: if it waited in the inbox, the stream would never end.
func TestFlow_CompleteThenFailedWrite(t *testing.T) {
	t.Parallel()
	h := newFlowRequester(t, flowOpts{hold: true})
	h.establish()
	h.peer.send("abc")
	h.peer.sendMarker("dcon:fin")
	h.peer.in.Complete()

	h.held.failWrites(errors.New("broken pipe"))

	h.peer.mustReceive("RST", "complete")
	if !waitReturns(h.conn, waitTime) {
		t.Errorf("Wait() did not return within %v", waitTime)
	}
}

// TestFlow_WriterDoesNotWaitForTheSender covers the two directions of a
// stream: what arrives reaches the local peer also while nothing can be sent.
func TestFlow_WriterDoesNotWaitForTheSender(t *testing.T) {
	t.Parallel()
	g := newFakeGate()
	g.grant(1)
	h := newFlowRequester(t, flowOpts{gate: g})
	h.establish()
	// The sender waits for a slot with data in hand.
	h.write("stuck")
	h.peer.mustReceive()

	h.peer.send("response")

	h.mustReadLocal("response")
	h.peer.mustReceive()
}

// ---- the sender and the gate ----

// TestFlow_WNDGoesBeforeData covers the one thing that may pass the data of
// a stream: a WND needs no slot of the gate, and it is sent while data waits
// for one.
func TestFlow_WNDGoesBeforeData(t *testing.T) {
	t.Parallel()
	g := newFakeGate()
	// One slot, for the payload that opens the stream.
	g.grant(1)
	h := newFlowRequester(t, flowOpts{gate: g})
	h.establish()
	h.write("data")
	h.peer.mustReceive()

	// The local peer takes one step of the window: a WND is due.
	h.peer.send(x(win / wndSteps))
	h.mustReadLocal(x(win / wndSteps))

	h.peer.mustReceive(wndOf(win/wndSteps + win))
	if taken, _ := g.counts(); taken != 1 {
		t.Errorf("slots taken = %d, want 1: the WND needs none", taken)
	}

	g.grant(1)
	h.peer.mustReceive("data:data")
}

// TestFlow_DataQueuePassesTheGateInOrder covers what needs a slot: every
// queued item (data, FIN, RST) takes a slot in order, and the end mark
// (Complete) stays behind all queued items without taking an extra slot.
func TestFlow_DataQueuePassesTheGateInOrder(t *testing.T) {
	tests := []struct {
		name string
		// end is how the local peer ends its direction after its data.
		end event
		// steps lists what arrives for each granted slot, in order.
		steps [][]string
	}{
		{name: "data_then_fin", end: evLFin, steps: [][]string{{"data:data"}, {"FIN"}}},
		{name: "data_then_rst_and_complete", end: evLRst, steps: [][]string{{"data:data"}, {"RST", "complete"}}},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			g := newFakeGate()
			g.grant(1)
			h := newFlowRequester(t, flowOpts{gate: g})
			h.establish()

			h.write("data")
			// The data is read before the local peer ends its direction: a
			// reset would take unread data with it.
			eventually(t, "the data is read into the data queue", func() bool { return h.conn.out.Len() > 0 })
			h.inject(tc.end)
			h.peer.mustReceive()

			for i, want := range tc.steps {
				g.grant(1)
				h.peer.mustReceive(want...)
				if taken, _ := g.counts(); taken != i+2 {
					t.Errorf("slots taken after %v = %d, want %d", want, taken, i+2)
				}
			}
		})
	}
}

// TestFlow_ReaderReadsAFewReadsAhead covers the size of the data queue. While
// the sender waits for a slot of the gate, the reader reads on until the
// queue holds outboxReads reads, and then stops. So a stream whose sender
// cannot send holds a few reads and no more, also on a conduit that has no
// window. When slots come, every byte arrives.
func TestFlow_ReaderReadsAFewReadsAhead(t *testing.T) {
	tests := []struct {
		name     string
		protocol int32
	}{
		{name: "protocol_2", protocol: 2},
		// Protocol 1 support.
		{name: "protocol_1", protocol: 1},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			g := newFakeGate()
			// One slot, for the payload that opens the stream.
			g.grant(1)
			h := newFlowRequester(t, flowOpts{gate: g, protocol: tc.protocol})
			if tc.protocol == 2 {
				h.establish()
			} else {
				h.write("hello")
				h.peer.mustReceive("data:hello")
				h.peer.confirm()
			}

			// More than the queue may hold. The write ends only when the
			// reader has read it all, so it runs on a goroutine of its own.
			total := (outboxReads + 4) * readBufferSize
			written := make(chan error, 1)
			go func() {
				_, err := h.local.Write([]byte(x(total)))
				written <- err
			}()

			queued := func() (reads, size int) {
				o := h.conn.out
				o.mu.Lock()
				defer o.mu.Unlock()
				for _, item := range o.items {
					if item.sig == outData {
						reads++
						size += len(item.data)
					}
				}
				return reads, size
			}
			eventually(t, "the data queue is full", h.conn.out.Full)
			// Nothing is sent without a slot, and the reader reads no more.
			h.peer.mustReceive()
			reads, size := queued()
			if reads != outboxReads {
				t.Errorf("reads in the data queue with no slot = %d, want %d", reads, outboxReads)
			}
			if size > outboxReads*readBufferSize || size >= total {
				t.Errorf("bytes in the data queue with no slot = %d, want at most %d and less than the %d written", size, outboxReads*readBufferSize, total)
			}

			g.grant(512)
			for got := 0; got < total; {
				select {
				case s := <-h.peer.sent:
					data, ok := strings.CutPrefix(s, "data:")
					if !ok || strings.Trim(data, "x") != "" {
						t.Fatalf("peer received %.40q, want only data of the local peer", s)
					}
					got += len(data)
				case <-time.After(waitTime):
					t.Fatalf("peer received %d bytes before timeout (%v), want %d", got, waitTime, total)
				}
			}
			if err := <-written; err != nil {
				t.Errorf("local.Write() unexpected error: %v", err)
			}
			h.peer.mustReceive()
		})
	}
}

// TestFlow_SenderOutlivesClosed covers a Conn that is CLOSED with its last
// signals still to send. The event that closes a Conn queues them (or sets
// the end mark) in the same step, so the sender must not take CLOSED as a
// reason to stop.
func TestFlow_SenderOutlivesClosed(t *testing.T) {
	tests := []struct {
		name     string
		state    State
		withData bool
		ev       event
		want     []string
	}{
		{name: "local_reset", state: StateEstablished, ev: evLRst, want: []string{"RST", "complete"}},
		{name: "last_fin", state: StateHalfClosedRemote, ev: evLFin, want: []string{"FIN", "complete"}},
		{name: "remote_reset", state: StateEstablished, withData: true, ev: evRRst, want: []string{"data:data", "complete"}},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			g := newFakeGate()
			g.grant(1)
			h := newFlowRequester(t, flowOpts{gate: g})
			h.reachFlow(tc.state)
			if tc.withData {
				h.write("data")
				eventually(t, "the data is read into the data queue", func() bool { return h.conn.out.Len() > 0 })
			}

			h.inject(tc.ev)

			if got := waitState(h.conn, StateClosed); got != StateClosed {
				t.Fatalf("State() = %v, want %v", got, StateClosed)
			}
			// All slots are taken: nothing leaves yet, and nothing is lost.
			h.peer.mustReceive()
			if waitReturns(h.conn, quietTime) {
				t.Fatalf("Wait() returned with signals still to send")
			}

			// One slot for the queued item (RST, FIN, or data); Complete
			// follows on workEnd without taking a slot.
			g.grant(1)

			h.peer.mustReceive(tc.want...)
			h.mustEnd()
		})
	}
}

// TestFlow_SlotThatGivesNoFrameIsGivenBack covers a sender that has taken a
// slot when its outbox is closed. Slots become free only when a frame is
// written, so a slot that is kept for no frame would be lost until the next
// frame of another stream.
func TestFlow_SlotThatGivesNoFrameIsGivenBack(t *testing.T) {
	t.Parallel()
	g := newFakeGate()
	g.grant(1)
	h := newFlowRequester(t, flowOpts{gate: g})
	h.establish()
	h.write("data")
	h.peer.mustReceive()
	// The conduit closes at the moment at which the sender gets its slot:
	// the data is dropped, and the slot gives no frame.
	g.setOnTake(func() {
		h.cancel()
		<-h.conn.out.Closed()
	})

	g.grant(1)

	if !waitReturns(h.conn, waitTime) {
		t.Fatalf("Wait() did not return within %v", waitTime)
	}
	h.peer.mustReceive()
	if taken, released := g.counts(); taken != 2 || released != 1 {
		t.Errorf("slots taken = %d, given back = %d, want 2 and 1", taken, released)
	}
}

// ---- how a stream starts ----

// TestFlow_StreamThatNeverOpens covers a client that connects and goes away
// without sending, as a port check does. No stream is opened, and nothing of
// the Conn stays: a sender or a writer would wait for ever, since nothing is
// queued and nothing is silenced.
func TestFlow_StreamThatNeverOpens(t *testing.T) {
	for _, ev := range []event{evLFin, evLRst, evCClose} {
		t.Run(ev.String(), func(t *testing.T) {
			t.Parallel()
			h := newFlowRequester(t, flowOpts{})

			h.inject(ev)

			if !waitReturns(h.conn, waitTime) {
				t.Fatalf("Wait() did not return within %v", waitTime)
			}
			if h.peer.isOpened() {
				t.Errorf("the stream was opened, want none")
			}
			h.peer.mustReceive()
		})
	}
}

// TestFlow_ResponderSendsNothingBeforeItsRequestIsWritten covers a Responder
// whose connect fails at once. Its RST and Complete must not leave before its
// REQUEST_N: the Requester would forget the stream, drop the REQUEST_N, and
// wait for it without end.
func TestFlow_ResponderSendsNothingBeforeItsRequestIsWritten(t *testing.T) {
	t.Parallel()
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	p := newFakePeer(t)
	requestWritten := make(chan struct{})
	// As in rsocket-go, the subscription of a Responder runs on another
	// goroutine, and its request for inbound payloads returns only when the
	// REQUEST_N is written: here, when the test says so.
	incoming := p.in.DoOnRequest(func(int) { <-requestWritten }).SubscribeOn(scheduler.Elastic())
	dial := func(context.Context) (net.Conn, error) { return nil, errors.New("connection refused") }

	conn, out := AcceptDial(ctx, dial, incoming, WithProtocol(2), WithWindow(win))
	p.subscribe(out, rx.RequestMax)
	if got := waitState(conn, StateClosed); got != StateClosed {
		t.Fatalf("State() after the failed connect = %v, want %v", got, StateClosed)
	}

	// The Conn is CLOSED with RST and Complete queued. Neither may leave.
	p.mustReceive()

	close(requestWritten)

	p.mustReceive("RST", "complete")
	p.in.Complete()
	if !waitReturns(conn, waitTime) {
		t.Errorf("Wait() did not return within %v", waitTime)
	}
}

// TestFlow_ResponderConnect covers a Responder of protocol 2, which exists
// before it has a socket.
func TestFlow_ResponderConnect(t *testing.T) {
	t.Run("connect_fails", func(t *testing.T) {
		t.Parallel()
		h := newFlowResponder(t, flowOpts{})
		h.peer.sendOpening("hello", peerWin)
		h.dialErr = errors.New("connection refused")

		h.connect()

		// The stream is answered as a failure of the local connection is.
		// No reader was started, and the stream ends all the same.
		h.peer.mustReceive("RST", "complete")
		h.mustEnd()
	})

	t.Run("fin_waits_behind_the_opening_payload", func(t *testing.T) {
		t.Parallel()
		h := newFlowResponder(t, flowOpts{})
		h.peer.sendOpening("hello", peerWin)
		h.peer.sendMarker("dcon:fin")
		h.peer.in.Complete()
		if got := h.conn.State(); got != StateEstablished {
			t.Fatalf("State() during the connect = %v, want %v", got, StateEstablished)
		}

		h.connect()

		h.mustSeeLocalEnd("hello", "eof")
		if got := waitState(h.conn, StateHalfClosedRemote); got != StateHalfClosedRemote {
			t.Errorf("State() = %v, want %v", got, StateHalfClosedRemote)
		}
		h.peer.mustReceive(wndOf(5 + win))
		// The destination can still answer.
		h.write("answer")
		h.peer.mustReceive("data:answer")
		h.inject(evLFin)
		h.peer.mustReceive("FIN", "complete")
	})

	for _, ev := range []event{evRRst, evRFail, evCClose} {
		t.Run(ev.String()+"_ends_the_connect", func(t *testing.T) {
			t.Parallel()
			h := newFlowResponder(t, flowOpts{})
			h.peer.sendOpening("hello", peerWin)

			h.inject(ev)

			// The stream ends with no socket: nothing touches one, also not
			// the log line of the stream.
			if got := waitState(h.conn, StateClosed); got != StateClosed {
				t.Fatalf("State() = %v, want %v", got, StateClosed)
			}
			select {
			case <-h.dialCtxDone:
			case <-time.After(waitTime):
				t.Errorf("the context of the dial did not end within %v", waitTime)
			}
			if ev == evRRst {
				h.peer.mustReceive("complete")
				h.peer.in.Complete()
			}
			if !waitReturns(h.conn, waitTime) {
				t.Errorf("Wait() did not return within %v", waitTime)
			}
		})
	}

	t.Run("socket_that_comes_back_after_the_stream_closed_is_reset", func(t *testing.T) {
		t.Parallel()
		h := newHarness(t)
		release := make(chan struct{})
		// A dial that does not look at its context.
		dial := func(context.Context) (net.Conn, error) {
			<-release
			return h.sock, nil
		}
		conn, out := AcceptDial(h.ctx, dial, h.peer.incoming(), WithProtocol(2), WithWindow(win))
		h.conn = conn
		h.peer.subscribe(out, rx.RequestMax)
		h.peer.sendOpening("hello", peerWin)
		h.peer.sendMarker("dcon:rst")
		h.peer.mustReceive("complete")

		close(release)

		if got, end, err := readLocal(h.local, 0, true); err != nil || got != "" || end != "reset" {
			t.Errorf("readLocal() = (%q, %q, %v), want (\"\", \"reset\", nil)", got, end, err)
		}
		h.peer.in.Complete()
		if !waitReturns(conn, waitTime) {
			t.Errorf("Wait() did not return within %v", waitTime)
		}
	})
}

// TestFlow_ResetAtTheMomentOfTheInstall runs a reset from the remote side
// against the return of the connect, many times. Whichever comes first, the
// socket is closed and the stream ends: the check of the state and the
// install of the socket are one step.
func TestFlow_ResetAtTheMomentOfTheInstall(t *testing.T) {
	t.Parallel()
	const rounds = 1000
	lis, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("net.Listen unexpected error: %v", err)
	}
	defer lis.Close()
	go func() {
		for {
			c, err := lis.Accept()
			if err != nil {
				return
			}
			// The destination only waits for the end.
			go func() {
				defer c.Close()
				_, _ = c.Read(make([]byte, 16))
			}()
		}
	}()

	for round := range rounds {
		p := newFakePeer(t)
		ctx, cancel := context.WithCancel(t.Context())
		var sock net.Conn
		connected, release := make(chan struct{}), make(chan struct{})
		// A dial that does not look at its context, so that the socket comes
		// back whatever has happened to the stream.
		dialFailed := make(chan error, 1)
		dial := func(context.Context) (net.Conn, error) {
			c, err := net.Dial("tcp", lis.Addr().String())
			if err != nil {
				dialFailed <- err
				return nil, err
			}
			sock = c
			close(connected)
			<-release
			return c, nil
		}
		conn, out := AcceptDial(ctx, dial, p.incoming(), WithProtocol(2), WithWindow(win))
		p.subscribe(out, rx.RequestMax)
		p.sendOpening("hello", peerWin)
		select {
		case <-connected:
		case err := <-dialFailed:
			t.Fatalf("round %d: net.Dial() to the test listener got unexpected error: %v", round, err)
		case <-time.After(waitTime):
			t.Fatalf("round %d: the Responder did not dial within %v", round, waitTime)
		}

		// The two run against each other, and take turns in going first.
		if round%2 == 0 {
			go close(release)
			p.sendMarker("dcon:rst")
		} else {
			go p.sendMarker("dcon:rst")
			close(release)
		}
		eventually(t, "the Conn is CLOSED", func() bool { return conn.State() == StateClosed })
		p.in.Complete()

		if !waitReturns(conn, waitTime) {
			t.Fatalf("round %d: Wait() did not return within %v", round, waitTime)
		}
		if _, err := sock.Write([]byte("z")); !errors.Is(err, net.ErrClosed) {
			t.Fatalf("round %d: sock.Write after the stream ended returned %v, want %v", round, err, net.ErrClosed)
		}
		cancel()
	}
}

// ---- waits ----

// TestFlow_ResetWhileReaderWaitsForCredit covers a stream that ends while its
// reader has no credit.
func TestFlow_ResetWhileReaderWaitsForCredit(t *testing.T) {
	for _, ev := range []event{evRRst, evRFail, evCClose} {
		t.Run(ev.String(), func(t *testing.T) {
			t.Parallel()
			h := newFlowRequester(t, flowOpts{})
			h.write("hello")
			h.peer.mustReceive(openingOf("hello"))
			h.peer.confirm()
			h.write("more")

			h.inject(ev)

			if ev == evRRst {
				h.peer.mustReceive("complete")
				h.peer.in.Complete()
			}
			h.mustSeeLocalEnd("", "reset")
			if !waitReturns(h.conn, waitTime) {
				t.Errorf("Wait() did not return within %v", waitTime)
			}
		})
	}
}

// TestFlow_ClientLeavesWhileUploadWaitsForCredit covers a known limit: a
// local peer that goes away while its Conn has no credit is noticed only when
// credit comes, or when the conduit closes. The Conn does not read its socket
// without credit, and has no timer for this case.
func TestFlow_ClientLeavesWhileUploadWaitsForCredit(t *testing.T) {
	setup := func(t *testing.T) *flowHarness {
		h := newFlowRequester(t, flowOpts{})
		h.write("hello")
		h.peer.mustReceive(openingOf("hello"))
		h.peer.confirm()
		h.write("more")
		h.inject(evLFin)
		h.peer.mustReceive()
		if got := h.conn.State(); got != StateEstablished {
			t.Fatalf("State() with no credit = %v, want %v", got, StateEstablished)
		}
		return h
	}
	t.Run("credit_comes", func(t *testing.T) {
		t.Parallel()
		h := setup(t)

		h.peer.sendWND(5 + peerWin)

		h.peer.mustReceive("data:more", "FIN")
	})
	t.Run("conduit_closes", func(t *testing.T) {
		t.Parallel()
		h := setup(t)

		h.inject(evCClose)

		if !waitReturns(h.conn, waitTime) {
			t.Errorf("Wait() did not return within %v", waitTime)
		}
	})
}

// ---- metrics ----

// TestFlow_MetricsLeftBehind covers what a Conn does about a payload that is
// not delivered inside its hand-over. Here the payload has no request: the
// remote side has asked for two payloads only. The sender looks again,
// reports the payload, gives up after a second, reports that too, and gives
// the slot of the payload back to the gate: no flush will. The payload goes
// out when it is requested.
func TestFlow_MetricsLeftBehind(t *testing.T) {
	t.Parallel()
	m := &fakeMetrics{}
	g := newFakeGate()
	g.grant(100)
	h := newFlowRequester(t, flowOpts{metrics: m, protocol: 1, gate: g})
	h.write("hello")
	h.peer.mustReceive("data:hello")
	// A second payload is requested, and no more.
	h.peer.su.Request(1)
	h.write("b")
	h.peer.mustReceive("data:b")
	if got := m.snapshot(); got.leftBehind != 0 || got.givenUp != 0 {
		t.Fatalf("after two payloads that were delivered at once: left behind = %d, given up = %d, want 0 and 0", got.leftBehind, got.givenUp)
	}
	if _, released := g.counts(); released != 0 {
		t.Fatalf("slots given back after two payloads that were delivered = %d, want 0", released)
	}

	h.write("c")
	eventually(t, "the third payload is reported as left behind", func() bool { return m.snapshot().leftBehind == 1 })
	eventually(t, "the sender is reported to have given up on it", func() bool { return m.snapshot().givenUp == 1 })
	eventually(t, "the slot of the payload is given back", func() bool {
		_, released := g.counts()
		return released == 1
	})
	h.peer.mustReceive()

	h.peer.su.Request(10)
	h.peer.mustReceive("data:c")
	// The check is still on. The next payload is delivered at once, so
	// nothing more is reported and no slot is given back.
	h.write("d")
	h.peer.mustReceive("data:d")
	if got := m.snapshot(); got.leftBehind != 1 || got.givenUp != 1 {
		t.Errorf("at the end: left behind = %d, given up = %d, want 1 and 1", got.leftBehind, got.givenUp)
	}
	if _, released := g.counts(); released != 1 {
		t.Errorf("slots given back at the end = %d, want 1", released)
	}
}

// TestFlow_MetricsCreditWait covers the time that a reader waits for credit.
// The first wait of a stream is not counted: on a Requester it is the time
// until the destination is connected, and on a Responder the time until the
// payload that opens the stream arrives.
func TestFlow_MetricsCreditWait(t *testing.T) {
	t.Run("requester", func(t *testing.T) {
		t.Parallel()
		m := &fakeMetrics{}
		h := newFlowRequester(t, flowOpts{metrics: m})
		h.write("hello")
		h.peer.mustReceive(openingOf("hello"))
		h.peer.confirm()
		h.write(x(30))
		// The wait for the first WND.
		h.peer.mustReceive()
		if got := m.snapshot(); got.creditWaits != 0 {
			t.Fatalf("credit waits before the first WND = %d, want 0", got.creditWaits)
		}

		h.peer.sendWND(5 + 10)
		h.peer.mustReceive("data:" + x(10))

		eventually(t, "the reader is reported as waiting for credit", func() bool { return m.snapshot().creditWaiting == 1 })

		h.peer.sendWND(5 + 1000)
		h.peer.mustReceive("data:" + x(20))

		eventually(t, "the wait for credit is reported as over", func() bool { return m.snapshot().creditWaiting == 0 })
		if got := m.snapshot().creditWaits; got != 1 {
			t.Errorf("credit waits = %d, want 1", got)
		}
	})

	t.Run("responder", func(t *testing.T) {
		t.Parallel()
		m := &fakeMetrics{}
		h := newFlowResponder(t, flowOpts{metrics: m})
		h.connect()
		h.write(x(30))
		// The wait for the payload that opens the stream.
		h.peer.mustReceive()
		if got := m.snapshot(); got.creditWaits != 0 {
			t.Fatalf("credit waits before the opening payload = %d, want 0", got.creditWaits)
		}

		h.peer.sendOpening("hello", 10)
		h.mustReadLocal("hello")

		eventually(t, "the reader is reported as waiting for credit", func() bool { return m.snapshot().creditWaiting == 1 })
	})

	t.Run("wait_ends_with_the_stream", func(t *testing.T) {
		t.Parallel()
		m := &fakeMetrics{}
		h := newFlowRequester(t, flowOpts{metrics: m})
		h.write("hello")
		h.peer.mustReceive(openingOf("hello"))
		h.peer.confirm()
		h.peer.sendWND(5)
		h.peer.sendWND(6)
		h.write(x(30))
		h.peer.mustReceive("data:x")
		eventually(t, "the reader is reported as waiting for credit", func() bool { return m.snapshot().creditWaiting == 1 })

		h.inject(evCClose)

		eventually(t, "the wait for credit is reported as over", func() bool { return m.snapshot().creditWaiting == 0 })
	})
}

// TestFlow_MetricsInbox covers the bytes that an inbox holds, and the time in
// which it is nearly full: three quarters of the window or more.
func TestFlow_MetricsInbox(t *testing.T) {
	t.Parallel()
	m := &fakeMetrics{}
	h := newFlowRequester(t, flowOpts{hold: true, metrics: m})
	h.establish()
	const quarter = win / 4

	h.peer.send(x(quarter))
	h.peer.send(x(quarter))
	if got := m.snapshot(); got.inboxBytes != 2*quarter || got.inboxFull != 0 {
		t.Errorf("after half a window: inbox bytes = %d, full = %d, want %d and 0", got.inboxBytes, got.inboxFull, 2*quarter)
	}

	h.peer.send(x(quarter))
	if got := m.snapshot(); got.inboxBytes != 3*quarter || got.inboxFull != 1 {
		t.Errorf("after three quarters of a window: inbox bytes = %d, full = %d, want %d and 1", got.inboxBytes, got.inboxFull, 3*quarter)
	}

	h.held.letGo()
	h.mustReadLocal(x(3 * quarter))

	eventually(t, "the inbox is reported empty and not full", func() bool {
		got := m.snapshot()
		return got.inboxBytes == 0 && got.inboxFull == 0
	})
	if got := m.snapshot().fulls; got != 1 {
		t.Errorf("times the inbox became full = %d, want 1", got)
	}
}

// Protocol 0 and 1 support: streams of protocol 0 and 1 have no credit and no
// window, so they report only the bytes of their inbox.
func TestFlow_MetricsOnOldProtocols(t *testing.T) {
	for _, o := range []flowOpts{{protocol: 1}, {protocol0: true}} {
		t.Run(fmt.Sprintf("protocol0=%t", o.protocol0), func(t *testing.T) {
			t.Parallel()
			m := &fakeMetrics{}
			o.metrics = m
			o.hold = true
			h := newFlowRequester(t, o)
			h.write("hello")
			h.peer.mustReceive("data:hello")
			h.peer.confirm()

			// More than the window setting: an old stream has no limit.
			for range 5 {
				h.peer.send(x(win / 4))
			}

			if got := m.snapshot(); got.inboxBytes != 5*(win/4) || got.fulls != 0 || got.creditWaits != 0 || got.protocolErrors != 0 {
				t.Errorf("metrics = %+v, want %d inbox bytes and nothing else", got, 5*(win/4))
			}
			if got := h.conn.State(); got != StateEstablished {
				t.Errorf("State() = %v, want %v", got, StateEstablished)
			}
			h.held.letGo()
			h.mustReadLocal(x(5 * (win / 4)))
			eventually(t, "the inbox is reported empty", func() bool { return m.snapshot().inboxBytes == 0 })
		})
	}
}

// ---- old protocols ----

// Protocol 0 and 1 support: a conduit of protocol 0 or 1 sends no WND and puts
// no limit on what it opens a stream with.
func TestFlow_OldProtocolsSendNoWND(t *testing.T) {
	for _, o := range []flowOpts{{protocol: 1}, {protocol0: true}} {
		t.Run(fmt.Sprintf("protocol0=%t", o.protocol0), func(t *testing.T) {
			t.Parallel()
			h := newFlowRequester(t, o)
			h.write("hello")
			h.peer.mustReceive("data:hello")
			h.peer.confirm()

			for range 8 {
				h.peer.send(x(win / 4))
				h.mustReadLocal(x(win / 4))
			}

			h.peer.mustReceive()
		})
	}
}

// Protocol 1 support: a WND that arrives on a conduit of protocol 1 is an
// unknown marker and is ignored.
func TestFlow_WNDOnAnOldConduitIsIgnored(t *testing.T) {
	t.Parallel()
	h := newFlowRequester(t, flowOpts{protocol: 1})
	h.write("hello")
	h.peer.mustReceive("data:hello")
	h.peer.confirm()

	h.peer.sendWND(1)
	h.peer.sendMarker("dcon:wnd")

	h.write("more")
	h.peer.mustReceive("data:more")
	if got := h.conn.State(); got != StateEstablished {
		t.Errorf("State() = %v, want %v", got, StateEstablished)
	}
}

// Protocol 1 support: the one timing that changed for old streams is that the
// Responder may read from its destination before its REQUEST_N is written, as
// much as the data queue holds. What it reads waits in the data queue, so
// nothing changes on the network.
func TestFlow_OldResponderReadsBeforeItsRequestIsWritten(t *testing.T) {
	t.Parallel()
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	local, sock := tcpPair(t)
	p := newFakePeer(t)
	requestWritten := make(chan struct{})
	incoming := p.in.DoOnRequest(func(int) { <-requestWritten }).SubscribeOn(scheduler.Elastic())
	conn, out := Accept(ctx, sock, incoming, WithWindow(win))
	p.subscribe(out, rx.RequestMax)

	if _, err := local.Write([]byte("early")); err != nil {
		t.Fatalf("local.Write() unexpected error: %v", err)
	}
	eventually(t, "the chunk is read into the data queue", func() bool { return conn.out.Len() > 0 })
	p.mustReceive()

	close(requestWritten)

	p.mustReceive("data:early")
}

// slowResetConn wraps a *net.TCPConn and delays inside SetLinger(0) to expose
// any race where Conn.Wait returns before handle finishes resetting the socket
// and clearing inbox metrics.
type slowResetConn struct {
	*net.TCPConn
	blockWrite chan struct{}
	writeHit   chan struct{}
	resetDone  atomic.Bool
	resetDelay time.Duration
}

func (c *slowResetConn) Write(p []byte) (int, error) {
	select {
	case c.writeHit <- struct{}{}:
	default:
	}
	<-c.blockWrite
	return c.TCPConn.Write(p)
}

func (c *slowResetConn) SetLinger(sec int) error {
	if sec == 0 {
		time.Sleep(c.resetDelay)
		err := c.TCPConn.SetLinger(sec)
		c.resetDone.Store(true)
		return err
	}
	return c.TCPConn.SetLinger(sec)
}

// TestFlow_WaitDoesNotReturnBeforeCloseCleanup verifies that Conn.Wait does
// not return before handle() has finished stats.close() and sock.Apply(localReset).
func TestFlow_WaitDoesNotReturnBeforeCloseCleanup(t *testing.T) {
	t.Parallel()
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	local, rawSock := tcpPair(t)
	defer local.Close()
	sock := &slowResetConn{
		TCPConn:    rawSock,
		blockWrite: make(chan struct{}),
		writeHit:   make(chan struct{}, 1),
		resetDelay: 40 * time.Millisecond,
	}
	m := &fakeMetrics{}
	p := newFakePeer(t)
	conn, out := Accept(ctx, sock, p.incoming(), WithProtocol(2), WithWindow(win), WithMetrics(m))
	p.subscribe(out, rx.RequestMax)

	// Send opening payload plus a Complete while the writer is blocked in Write,
	// so c.inFinished is already true when C_CLOSE arrives.
	p.sendOpening("hello", peerWin)
	select {
	case <-sock.writeHit:
	case <-time.After(waitTime):
		t.Fatalf("writer did not enter Write within %v", waitTime)
	}
	p.in.Complete()
	eventually(t, "inbound Flux is marked finished", func() bool {
		return conn.inFinished.Load()
	})

	// Trigger C_CLOSE while still ESTABLISHED (so handle runs localReset ->
	// SetLinger(0)), wait until handle has transitioned to CLOSED, and only
	// then unblock Write so read/write/send exit while sock.Apply is sleeping.
	cancel()
	if got := waitState(conn, StateClosed); got != StateClosed {
		t.Fatalf("State() after cancel = %v, want %v", got, StateClosed)
	}
	close(sock.blockWrite)

	if !waitReturns(conn, waitTime) {
		t.Fatalf("Wait() did not return within %v", waitTime)
	}
	if !sock.resetDone.Load() {
		t.Errorf("Wait() returned before sock.Apply(localReset) finished")
	}
	if got := m.snapshot().inboxBytes; got != 0 {
		t.Errorf("inboxBytes after Wait() = %d, want 0", got)
	}
}

// TestFlow_AcceptDialCCloseSendsNothing checks that cancelling the conduit
// context while AcceptDial is dialing closes via C_CLOSE (silencing the
// outbox) rather than racing dial cancellation into L_RST.
func TestFlow_AcceptDialCCloseSendsNothing(t *testing.T) {
	t.Parallel()
	for round := range 50 {
		ctx, cancel := context.WithCancel(t.Context())
		p := newFakePeer(t)
		dialing := make(chan struct{})
		dial := func(dialCtx context.Context) (net.Conn, error) {
			close(dialing)
			<-dialCtx.Done()
			return nil, dialCtx.Err()
		}
		conn, out := AcceptDial(ctx, dial, p.incoming(), WithProtocol(2), WithWindow(win))
		p.subscribe(out, rx.RequestMax)
		<-dialing

		cancel()
		if !waitReturns(conn, waitTime) {
			t.Fatalf("round %d: Wait() did not return within %v", round, waitTime)
		}
		// C_CLOSE silences the outbox: nothing (no RST, no Complete) may be sent.
		p.mustReceive()
	}
}

// TestFlow_InboxBytesNeverNegative verifies deliver reports +len(data) before
// a fast writer can report -n for the same bytes.
func TestFlow_InboxBytesNeverNegative(t *testing.T) {
	t.Parallel()
	m := &fakeMetrics{}
	h := newFlowRequester(t, flowOpts{metrics: m})
	h.write("go")
	h.peer.mustReceive(openingOf("go"))
	h.peer.confirm()

	const chunks = 300
	const chunkSize = 512
	readDone := make(chan error, 1)
	go func() {
		buf := make([]byte, 4096)
		total := 0
		for total < chunks*chunkSize {
			n, err := h.local.Read(buf)
			total += n
			if err != nil {
				readDone <- err
				return
			}
		}
		readDone <- nil
	}()

	payloadStr := x(chunkSize)
	for range chunks {
		h.peer.send(payloadStr)
	}
	select {
	case err := <-readDone:
		if err != nil {
			t.Fatalf("local read unexpected error: %v", err)
		}
	case <-time.After(waitTime):
		t.Fatalf("local reader did not receive all %d bytes within %v", chunks*chunkSize, waitTime)
	}
	h.inject(evCClose)
	if !waitReturns(h.conn, waitTime) {
		t.Fatalf("Wait() did not return within %v", waitTime)
	}
	snap := m.snapshot()
	if snap.minInboxBytes < 0 {
		t.Errorf("inbox_bytes went negative (min = %d), want >= 0 at all times", snap.minInboxBytes)
	}
	if snap.inboxBytes != 0 {
		t.Errorf("final inbox_bytes = %d, want 0", snap.inboxBytes)
	}
}
