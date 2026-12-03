// Package rxconn implements one end of a DualConduit stream so that the local
// TCP connection and the remote end behave as one TCP connection: it moves
// bytes in both directions, carries FIN and reset across, applies flow control
// on protocol 2, starts the stream on either side, and ends once with full
// cleanup.
//
// Conn follows one pattern: sources produce events (the local socket, decoded
// inbound payloads, and context cancellation), handle applies the transition
// table in state.go, and actions go to the sinks (the outbox and the local
// socket). Three worker loops move data between one source and one sink and
// report events: the reader reads the local socket, the sender hands payloads
// to rsocket-go, and the writer writes inbound bytes to the local socket.
// Components never call each other; only Conn knows them all.
//
// Confirmation is not a sixth state of the transition table. Waiting for the
// peer to confirm the stream is orthogonal to the five states (the stream can
// still end or handle remote signals while unconfirmed). On protocol 2 the
// send window enforces it by holding credit at zero until the first WND
// arrives; on protocol 0 and 1 the ready latch holds the Requester's reader
// after the first payload.
//
// Each file has one responsibility:
//   - state.go: the five-state transition table and shared event/localOp types.
//   - wire.go: the wire codec for inbound payloads and outbound payloads.
//   - localsocket.go (with tcpstate_*.go): the local TCP adapter (L_* events,
//     batch writes, local ops, and late-reset watching).
//   - queue.go: shared queue state, latches, and wakeup signals.
//   - outbox.go: queued outbound items, end mark, and coalesced WND flag.
//   - inbox.go: queued inbound bytes and end mark.
//   - window.go: protocol 2 send/receive windows and window policy.
//   - rxshield.go: workarounds around rsocket-go and reactor-go.
//   - protocol0.go: compatibility translation for protocol 0 peers.
//   - refuse.go: answers a stream when no Conn can be created.
//   - conn.go: Conn, the coordinator, plus its lifetime and inboxStats types.
package rxconn

import (
	"context"
	"log/slog"
	"math"
	"net"
	"sync"
	"sync/atomic"

	"github.com/rsocket/rsocket-go/payload"
	"github.com/rsocket/rsocket-go/rx/flux"
)

const (
	// readBufferSize is the most that one read of the local socket takes,
	// and so the most data that one payload carries.
	readBufferSize = 32 * 1024

	// DefaultWindow is the window of a stream when none is set: how many
	// bytes a side is ready to hold for one direction of one stream.
	DefaultWindow = 32 << 20
	// MinWindow is the smallest window: one step of the window policy is
	// then one payload of the largest size. With less, a WND would be due
	// before the whole payload that opens a stream is written.
	MinWindow = wndSteps * readBufferSize
)

// invalidEvents counts events that arrived in a state in which they cannot
// occur. They are logged and ignored; tests check that there are none.
var invalidEvents atomic.Int64

// InvalidEvents returns how many events arrived in a state in which they
// cannot occur, across all Conns in this process.
func InvalidEvents() int64 { return invalidEvents.Load() }

// Gate limits how many items of data queues are inside rsocket-go at one
// time. All streams of a conduit share one.
type Gate interface {
	// Take waits for a free slot and takes it. It returns false, with no
	// slot, if leave becomes readable first.
	Take(leave <-chan struct{}) bool
	// Release gives back a slot that was taken and not used.
	Release()
}

// Metrics receives what the streams of a conduit report. Its methods are
// called from several goroutines and must not block.
type Metrics interface {
	// CreditWait is called when a reader starts (true) and stops (false)
	// waiting for credit.
	CreditWait(waiting bool)
	// InboxFull is called when an inbox becomes nearly full (true) and when
	// it no longer is (false). Nearly full is three quarters of the window.
	InboxFull(full bool)
	// InboxBytes is called when the inboxes hold delta more bytes.
	InboxBytes(delta int)
	// ProtocolError is called when a stream ends because the remote side
	// broke the protocol.
	ProtocolError()
	// LeftBehind is called when reactor-go had not passed a payload on to
	// rsocket-go when the hand-over returned (false), and when the sender
	// gave up on such a payload (true).
	LeftBehind(givenUp bool)
}

type connConfig struct {
	conduit  string
	protocol int32
	window   int
	gate     Gate
	metrics  Metrics
}

// Option configures a Conn.
type Option func(*connConfig)

// WithConduit names the conduit of the stream in the Conn's log lines.
func WithConduit(id string) Option {
	return func(cfg *connConfig) { cfg.conduit = id }
}

// WithProtocol tells the Conn which DualConduit protocol its conduit speaks:
// the protocol of the dialer of the conduit. Without this option it is
// protocol 1: the remote side knows the FIN and RST markers, and the stream
// has no flow control. Protocol 2 adds flow control.
//
// A remote side of protocol 0 does not know the markers: for it, Complete
// ends a direction. The Conn then sends Complete where it would send a FIN or
// RST marker. Such a remote side cannot be told about a reset, and it cannot
// be sent anything after the local peer has finished sending.
func WithProtocol(protocol int32) Option {
	return func(cfg *connConfig) { cfg.protocol = protocol }
}

// WithWindow sets the window of the stream: how many bytes this side is
// ready to hold for the data that arrives. A window below MinWindow is
// raised to it. Without this option the window is DefaultWindow.
func WithWindow(bytes int) Option {
	return func(cfg *connConfig) { cfg.window = max(bytes, MinWindow) }
}

// WithGate makes the Conn take a slot of g for each item of its data queue
// that it hands to rsocket-go.
func WithGate(g Gate) Option {
	return func(cfg *connConfig) { cfg.gate = g }
}

// WithMetrics makes the Conn report to m.
func WithMetrics(m Metrics) Option {
	return func(cfg *connConfig) { cfg.metrics = m }
}

// Conn coordinates one local TCP connection and one RSocket stream. It is the
// same on both sides of the stream, apart from how it starts: see Open, Accept
// and AcceptDial.
//
// Conn also keeps the RSocket plumbing (outFlux, subscribe, and the request
// hooks that close ready); this is a known leftover, kept here because its
// hooks call back into Conn.
type Conn struct {
	// Stream state. mu guards state and sock and is not held during socket or
	// Flux calls. closed is the waitable form of state == StateClosed.
	mu     sync.Mutex
	state  State
	sock   *localSocket
	closed *latch

	// Parts.
	out   *outbox
	in    *inbox
	snd   *sendWindow
	rcv   *recvWindow
	stats *inboxStats

	// Settings and collaborators.
	conduit  string
	protocol int32
	p0       protocol0
	gate     Gate
	metrics  Metrics

	// Inbound. inMu serializes the inbound Flux callbacks and guards
	// awaitOpening.
	inMu         sync.Mutex
	awaitOpening bool

	// Start-up.
	ready *latch

	// Lifetime.
	life       *lifetime
	inFinished atomic.Bool

	// RSocket plumbing.
	pipes chan *outPipe

	invalid atomic.Int64
}

func newConn(conn net.Conn, requester bool, opts []Option) *Conn {
	cfg := connConfig{
		// Protocol 1 support: default to protocol 1 for callers that omit WithProtocol.
		protocol: 1,
		window:   DefaultWindow,
	}
	for _, opt := range opts {
		opt(&cfg)
	}
	state := StateEstablished
	if requester {
		state = StateInit
	}
	var sock *localSocket
	if conn != nil {
		sock = newLocalSocket(conn)
	}
	c := &Conn{
		state:        state,
		sock:         sock,
		closed:       newLatch(),
		out:          newOutbox(),
		in:           newInbox(),
		conduit:      cfg.conduit,
		protocol:     cfg.protocol,
		gate:         cfg.gate,
		metrics:      cfg.metrics,
		// Protocol 0 and 1 support: protocol 2 Responders always await an opening payload.
		awaitOpening: !requester && cfg.protocol >= 2,
		ready:        newLatch(),
		life:         newLifetime(),
		pipes:        make(chan *outPipe, 1),
	}
	// Protocol 0 and 1 support: protocol 2 always has send and receive windows.
	threshold := math.MaxInt
	if c.protocol >= 2 {
		c.snd = newSendWindow()
		c.rcv = newRecvWindow(newWindowPolicy(cfg.window), requester)
		threshold = cfg.window / 4 * 3
	}
	c.stats = newInboxStats(c.metrics, threshold)
	return c
}

// Open starts the Conn of the side that opens the stream (the Requester) and
// returns at once. conn is the connection of the client. It should be a
// *net.TCPConn (or implement CloseWrite, SetLinger, and syscall.Conn) so
// half-close and TCP reset propagation take effect.
//
// The RSocket stream is created with open only when the client sends its
// first bytes; open gets the outgoing Flux and returns the incoming one. ctx
// is the context of the stream: when it ends, the stream ends (C_CLOSE).
func Open(ctx context.Context, conn net.Conn, open func(flux.Flux) flux.Flux, opts ...Option) *Conn {
	c := newConn(conn, true, opts)
	c.start(func() { c.read(ctx, open) })
	go c.watchContext(ctx)
	return c
}

// Accept starts the Conn of the side that accepted the stream (the
// Responder). Protocol 0 and 1 support: protocol 2 Responders use AcceptDial.
// conn is the connection to the destination and has the same TCP socket
// expectations as in Open. Accept subscribes to incoming, the Flux of the
// stream that arrived, and returns the outgoing Flux. ctx is the context of
// the stream: when it ends, the stream ends (C_CLOSE).
func Accept(ctx context.Context, conn net.Conn, incoming flux.Flux, opts ...Option) (*Conn, flux.Flux) {
	c := newConn(conn, false, opts)
	return c, c.accept(ctx, incoming, nil, func() { c.read(ctx, nil) })
}

// AcceptDial starts the Conn of a Responder whose destination is not
// connected yet. It is for a conduit of protocol 2, on which the window of
// the stream, and not the request for payloads, holds the Requester back
// until the destination is connected.
//
// AcceptDial subscribes to incoming and returns at once. The Conn then calls
// dial, on a goroutine of its own, with a context that ends when the stream
// is closed. The Conn owns the connection that dial returns and closes it.
// If dial fails, the Conn answers the stream as it answers a failure of its
// local connection: with the RST marker.
func AcceptDial(ctx context.Context, dial func(context.Context) (net.Conn, error), incoming flux.Flux, opts ...Option) (*Conn, flux.Flux) {
	c := newConn(nil, false, opts)
	return c, c.accept(ctx, incoming, dial)
}

// accept starts the sender, the writer, and any extra goroutines of a
// Responder, subscribes to incoming, and returns its outgoing Flux.
//
// It subscribes to incoming before it returns. rsocket-go hands the frames of
// all streams of a conduit to their Conns on one goroutine, and that goroutine
// waits until a stream that has arrived is subscribed to.
func (c *Conn) accept(ctx context.Context, incoming flux.Flux, dial func(context.Context) (net.Conn, error), extra ...func()) flux.Flux {
	fns := append([]func(){
		func() { c.send(ctx, nil) },
		func() { c.write(ctx, dial) },
	}, extra...)
	c.start(fns...)
	c.subscribe(ctx, incoming, c.ready.Close)
	out := c.outFlux(nil)
	go c.watchContext(ctx)
	return out
}

// start takes a hold for each fn, then runs each on a goroutine of its own
// that releases its hold when fn returns. The holds are all taken before any
// fn starts, so the stream cannot end in between.
func (c *Conn) start(fns ...func()) {
	for range fns {
		c.life.hold()
	}
	for _, fn := range fns {
		go func() {
			defer c.life.release()
			fn()
		}()
	}
}

// State returns the current state.
func (c *Conn) State() State {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.state
}

// InvalidEvents returns how many events arrived on c in a state in which they
// cannot occur.
func (c *Conn) InvalidEvents() int64 { return c.invalid.Load() }

// Wait blocks until the stream has ended: the Conn is CLOSED, the goroutines
// that move its data have returned, and its inbound Flux has ended.
func (c *Conn) Wait() {
	<-c.life.Wait()
}

// socket returns the local socket, or nil if the Conn has none yet.
func (c *Conn) socket() *localSocket {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.sock
}

// handle applies ev to the state machine: it changes the state, queues the
// signals for the remote side and applies the change to the local socket,
// except for writing data, which the caller does. It returns the cell of the
// transition table that was applied.
func (c *Conn) handle(ctx context.Context, ev event, data []byte) step {
	c.mu.Lock()
	from := c.state
	st := transitions[from][ev]
	if !st.valid {
		c.mu.Unlock()
		c.countInvalid(ctx, ev, from)
		return step{next: from}
	}
	c.state = st.next
	if st.silent {
		c.out.Close()
	} else {
		if st.out != outNone {
			c.out.Put(st.out, data)
		}
		if st.complete {
			c.out.End()
		}
	}
	justClosed := st.next == StateClosed && from != StateClosed
	if justClosed {
		c.closed.Close()
	}
	// The socket is read in the step that changes the state. A Conn that
	// has none yet is CLOSED before its destination is connected: the
	// writer then finds the Conn CLOSED and lets the destination go.
	sock := c.sock
	c.mu.Unlock()

	if justClosed {
		// Release the state machine's hold after inbox cleanup, socket
		// close/reset, and close logging have finished.
		defer c.life.release()
		// Whatever closes a Conn that still has a writer is a reset: what
		// has arrived and is not written yet is dropped.
		c.in.Close()
		c.stats.close()
		if ev == evRProtoErr && c.metrics != nil {
			c.metrics.ProtocolError()
		}
	}
	if !sock.Apply(st.local) {
		slog.WarnContext(ctx, "rxconn: local connection does not support CloseWrite", "conduit", c.conduit)
	}
	if justClosed {
		c.logClosed(ctx, ev, from, sock)
	}
	if ev == evLFin && st.next == StateHalfClosedLocal && sock != nil {
		go func() {
			if sock.WatchReset() {
				c.handle(ctx, evLRst, nil)
			}
		}()
	}
	return st
}

// countInvalid records an event that cannot occur in the state from.
func (c *Conn) countInvalid(ctx context.Context, ev event, from State) {
	c.invalid.Add(1)
	invalidEvents.Add(1)
	slog.ErrorContext(ctx, "rxconn: event cannot occur in this state; ignored", "event", ev.String(), "state", from.String(), "conduit", c.conduit)
}

// logClosed writes the log line of a stream that has ended. sock is the local
// socket, or nil for a Conn whose destination was not connected.
func (c *Conn) logClosed(ctx context.Context, cause event, from State, sock *localSocket) {
	level, how := slog.LevelWarn, "failed"
	switch {
	case from == StateInit && (cause == evLFin || cause == evLRst):
		level, how = slog.LevelDebug, "unopened"
	case cause == evLFin || cause == evRFin:
		level, how = slog.LevelDebug, "clean"
	case cause == evRProtoErr:
		level = slog.LevelError
	}
	attrs := []any{"how", how, "cause", cause.String(), "state", from.String(), "conduit", c.conduit}
	if sock != nil {
		attrs = append(attrs, "local", sock.LocalAddr(), "remote", sock.RemoteAddr())
	}
	slog.Log(ctx, level, "rxconn: stream ended", attrs...)
}

// watchContext turns the end of the stream's context into C_CLOSE.
func (c *Conn) watchContext(ctx context.Context) {
	select {
	case <-ctx.Done():
		c.handle(ctx, evCClose, nil)
		// Once the payload in hand is done, nothing uses the inbound Flux
		// any more.
		c.inMu.Lock()
		c.finishInbound()
		c.inMu.Unlock()
	case <-c.life.Wait():
	}
}

// ---- outbound: local socket to remote side ----

// read is the reader: it reads the local socket and puts what it reads into
// the data queue, at most outboxReads reads ahead of the sender. On a conduit
// of protocol 2 it reads only while the Conn has credit. open is the function
// that creates the stream, on a Requester, and nil on a Responder.
func (c *Conn) read(ctx context.Context, open func(flux.Flux) flux.Flux) {
	sock := c.socket()
	if open != nil {
		// INIT: wait for the first bytes. Until then nothing but this Conn
		// knows the stream. The first read needs no credit: no limit is
		// known yet.
		n, more := c.readOnce(ctx, sock, readBufferSize)
		if c.out.Len() == 0 {
			// The Conn closed in INIT: there is no stream, nothing is sent,
			// and nothing would ever wake a sender or a writer.
			c.finishInbound()
			return
		}
		c.snd.Open(n)
		c.start(
			func() { c.send(ctx, open) },
			func() { c.write(ctx, nil) },
		)
		if !more || !c.waitTaken() {
			return
		}
		// Protocol 0 and 1 support: the local socket is not read between the
		// first payload and the first REQUEST_N, which the Responder sends when
		// its destination is connected.
		if c.protocol < 2 {
			select {
			case <-c.ready.Wait():
			case <-c.closed.Wait():
				return
			}
		}
	}
	for {
		size, ok := c.waitMayRead()
		if !ok {
			return
		}
		n, more := c.readOnce(ctx, sock, size)
		c.snd.Sent(n)
		if !more || !c.waitTaken() {
			return
		}
	}
}

// waitMayRead waits until the reader has credit to read the local socket, and
// returns how many bytes it may read. It reports false if the Conn is CLOSED.
func (c *Conn) waitMayRead() (size int, ok bool) {
	// A wait for credit is reported, but not the first one of a stream: on a
	// Requester that is the time until the destination is connected, and on
	// a Responder the time until the payload that opens the stream arrives.
	reported := false
	for {
		if c.closed.IsClosed() {
			if reported {
				c.metrics.CreditWait(false)
			}
			return 0, false
		}
		if credit := c.snd.Credit(); credit > 0 {
			if reported {
				c.metrics.CreditWait(false)
			}
			return min(credit, readBufferSize), true
		}
		if !reported && c.metrics != nil && c.snd.Told() {
			reported = true
			c.metrics.CreditWait(true)
		}
		select {
		case <-c.snd.Raised():
		case <-c.closed.Wait():
		}
	}
}

// readOnce reads at most size bytes from the local socket and applies the
// result. It returns how many bytes it read, and whether there is more to
// read.
func (c *Conn) readOnce(ctx context.Context, sock *localSocket, size int) (n int, more bool) {
	// rsocket-go keeps the buffer until its frame is written, so every read
	// has a buffer of its own.
	buf := make([]byte, size)
	n, ev := sock.Read(buf)
	if n > 0 {
		c.handle(ctx, evLData, buf[:n])
	}
	if ev != evLData {
		c.handle(ctx, ev, nil)
		return n, false
	}
	return n, true
}

// waitTaken waits while the data queue is full, until the sender has taken
// data out of it, so that the queue never holds more than outboxReads reads.
// It reports false if the Conn or outbox is closed.
func (c *Conn) waitTaken() bool {
	for c.out.Full() {
		select {
		case <-c.out.Taken():
		case <-c.out.Closed():
			return false
		case <-c.closed.Wait():
			return false
		}
	}
	return true
}

// outFlux returns the outgoing Flux and delivers its sending end to the sender
// through c.pipes. onRequest, if not nil, is called with the count of each
// request for payloads. This RSocket plumbing is kept in Conn as a known
// leftover because its hooks call back into Conn.
func (c *Conn) outFlux(onRequest func(n int)) flux.Flux {
	return safeOutFlux(func(pipe *outPipe) {
		if c.metrics != nil {
			pipe.onLeftBehind = c.metrics.LeftBehind
		}
		c.pipes <- pipe
	}, onRequest)
}

// send is the sender: the only goroutine of the stream that hands payloads to
// rsocket-go. It sends a WND first, without a slot of the gate, and then the
// items of the data queue in order, each with a slot. open is the function
// that creates the stream, on a Requester, and nil on a Responder.
//
// A Conn that is CLOSED still sends what it has queued: the RST marker and
// end mark are set by the event that closes it. So every wait of the sender
// ends when the outbox is closed, and not when the Conn is CLOSED. The one
// wait that closing the outbox does not end is inside rsocket-go, when its
// send queue is full: that one ends when the connection closes.
func (c *Conn) send(ctx context.Context, open func(flux.Flux) flux.Flux) {
	if c.out.IsClosed() {
		return
	}
	if open != nil {
		// On the Requester the first request comes from rsocket-go itself
		// (n == 1) and covers the payload that opens the stream. Once the
		// requested total reaches 2 (the Responder's REQUEST_N, or a single
		// unlimited request in tests), more may be sent.
		var demand atomic.Int64
		out := c.outFlux(func(n int) {
			if n > 0 && demand.Add(int64(n)) >= 2 {
				c.ready.Close()
			}
		})
		c.subscribe(ctx, open(out), nil)
	}
	// Wait until the outgoing Flux has a subscriber.
	var pipe *outPipe
	select {
	case pipe = <-c.pipes:
	case <-c.out.Closed():
		return
	}

	if open != nil {
		// Exactly one payload is handed to RSocket until the remote side
		// has requested more, so that nothing waits inside rsocket-go, where
		// it is not safe. On protocol 2 it carries the first limit for the
		// remote side.
		for handed := false; !handed; {
			if c.out.IsClosed() {
				return
			}
			var done bool
			// Protocol 0 and 1 support: on protocol 2 the opening payload always carries WND.
			if handed, done = c.sendItem(ctx, pipe, c.protocol >= 2); done {
				return
			}
		}
	}
	// A Responder requests before it sends anything, so that the first
	// REQUEST_N reaches the Requester before any other signal of the
	// stream. Subscribing first is not enough: rsocket-go runs the
	// subscription of a Responder on another goroutine. If the Complete of a
	// short stream overtook the request, rsocket-go on the Requester would
	// forget the stream, drop the request, and the Requester would wait for
	// it for good. This holds for a WND too.
	select {
	case <-c.ready.Wait():
	case <-c.out.Closed():
		return
	}

	for {
		switch c.out.Next() {
		case workClosed:
			return
		case workWND:
			pipe.Next(ctx, encodeWND(c.rcv.Noted()), c.out.Closed())
		case workIdle:
			<-c.out.Wake()
		case workItem:
			if _, done := c.sendItem(ctx, pipe, false); done {
				return
			}
		case workEnd:
			if !c.p0.completed {
				pipe.Complete(ctx, c.out.Closed())
			}
			return
		}
	}
}

// sendItem takes a slot of the gate and hands the next item of the outbox to
// rsocket-go. While it waits for a slot, the item stays in the queue, and
// sendItem leaves the wait when a WND comes up or the outbox is closed. It
// reports whether it handed an item over, and whether the sender is done:
// nothing follows Complete.
//
// opening: the item opens a stream of protocol 2, and carries the first limit
// of this side for the remote side.
func (c *Conn) sendItem(ctx context.Context, pipe *outPipe, opening bool) (handed, done bool) {
	if c.gate != nil && !c.gate.Take(c.out.Urgent()) {
		return false, false
	}
	item, ok := c.out.Pop()
	sig, send := item.sig, ok
	if ok {
		// Protocol 0 support: without it, the signal is sent as it is.
		sig, send = c.p0.translate(c.protocol, item.sig)
	}
	if !send {
		// The slot gives no frame: the outbox was closed.
		if c.gate != nil {
			c.gate.Release()
		}
		return ok, false
	}
	var p payload.Payload
	switch sig {
	case outData:
		if opening {
			p = encodeOpening(item.data, c.rcv.Noted())
		} else {
			p = encodeData(item.data)
		}
	case outFin:
		p = encodeFIN()
	case outRst:
		p = encodeRST()
	case outComplete:
		pipe.Complete(ctx, c.out.Closed())
		return true, true
	}
	if passedOn := pipe.Next(ctx, p, c.out.Closed()); !passedOn && c.gate != nil {
		// The slot gave no frame: rsocket-go has not got the payload, so no
		// flush of this payload would give the slot back.
		c.gate.Release()
	}
	return true, false
}

// ---- inbound: remote side to local socket ----

// subscribe subscribes the Conn to the inbound Flux. onRequested, if not nil,
// is called when the request for inbound payloads has been written.
func (c *Conn) subscribe(ctx context.Context, incoming flux.Flux, onRequested func()) {
	safeSubscribe(ctx, incoming, inboundHandler{
		onRequested: onRequested,
		onNext:      func(p payload.Payload) { c.onNext(ctx, p) },
		onComplete:  func() { c.onComplete(ctx) },
		onError:     func(err error) { c.onError(ctx, err) },
	})
}

// onNext handles a payload that arrived. It runs on the goroutine that
// handles the frames of all streams of the conduit, so it never waits: data
// goes into the inbox, a limit to the send window, and a reset is applied.
func (c *Conn) onNext(ctx context.Context, p payload.Payload) {
	c.inMu.Lock()
	defer c.inMu.Unlock()
	// After CLOSED, payloads can still arrive until the remote side has
	// reacted. They are dropped without being looked at: rsocket-go may
	// already have released them.
	if c.closed.IsClosed() {
		return
	}
	defer func() {
		// rsocket-go releases the payloads of a stream when its connection
		// closes, also one that is being handled, and using a released
		// payload panics.
		if r := recover(); r != nil {
			slog.WarnContext(ctx, "rxconn: payload dropped, it was released while being handled", "panic", r, "conduit", c.conduit)
		}
	}()
	msg, err := decode(p)
	if c.awaitOpening {
		// The payload that opens a stream of protocol 2 is the only one
		// with data and a limit.
		c.awaitOpening = false
		if err != nil || msg.kind != msgOpening || len(msg.data) > readBufferSize {
			c.protocolError(ctx, "the payload that opens the stream must have 1 byte to 32 KiB of data and a limit", p)
			return
		}
		c.rcv.Opening(len(msg.data))
		c.snd.Raise(msg.limit)
		c.deliver(ctx, msg.data)
		return
	}
	if err != nil {
		// Protocol 0 and 1 support: decode returns errors only for WND format
		// rules; on protocol 0 and 1 WND is an unknown marker and is ignored.
		if c.protocol >= 2 {
			c.protocolError(ctx, err.Error(), p)
		}
		return
	}
	switch msg.kind {
	case msgOpening:
		// Protocol 0 and 1 support: on protocol 2 a WND marker with data after
		// the opening payload is always a protocol error.
		if c.protocol >= 2 {
			c.protocolError(ctx, "a WND marker must have no data", p)
		}
	case msgWND:
		c.snd.Raise(msg.limit)
	case msgData:
		if !c.rcv.Received(len(msg.data)) {
			c.protocolError(ctx, "data beyond the limit that the remote side was given", p)
			return
		}
		c.deliver(ctx, msg.data)
	case msgFIN:
		// The end of the inbound data is applied by the writer, when it has
		// written the data in front of it.
		c.in.End()
	case msgRST:
		c.handle(ctx, evRRst, nil)
	case msgIgnored:
		switch msg.reason {
		case ignoreMarkerData:
			slog.WarnContext(ctx, "rxconn: marker with non-empty data ignored", "marker", string(msg.marker), "bytes", len(msg.data), "conduit", c.conduit)
		case ignoreUnknownMarker:
			slog.DebugContext(ctx, "rxconn: unknown marker ignored", "marker", string(msg.marker), "conduit", c.conduit)
		}
	}
}

// deliver puts a copy of data into the inbox. rsocket-go frees a payload when
// the next one of its stream arrives, so the data itself cannot be kept.
// stats.add(+n) runs before in.Put so a fast writer cannot report -n for the
// same bytes first; if Put refuses the data, the addition is taken back.
func (c *Conn) deliver(ctx context.Context, data []byte) {
	c.stats.add(len(data))
	state := c.in.Put(data)
	if state != queueOpen {
		c.stats.add(-len(data))
	}
	if state == queueEnded {
		// Data behind the end of the inbound data cannot occur.
		c.countInvalid(ctx, evRData, c.State())
	}
}

// protocolError ends the stream because the remote side broke protocol 2.
func (c *Conn) protocolError(ctx context.Context, rule string, p payload.Payload) {
	meta, _ := p.Metadata()
	slog.ErrorContext(ctx, "rxconn: the remote side broke the protocol, the stream is reset", "rule", rule, "bytes", len(p.Data()), "metadata_bytes", len(meta), "conduit", c.conduit)
	c.handle(ctx, evRProtoErr, nil)
}

// onComplete handles the Complete of the remote side. A Complete says two
// things. rsocket-go has ended the inbound direction of the stream: that is
// noted here, in every state. And, unless a FIN or RST marker came before it,
// the inbound data ends here: that goes through the inbox, like the FIN
// marker, so that it does not overtake data that is still to be written.
func (c *Conn) onComplete(ctx context.Context) {
	c.inMu.Lock()
	defer c.inMu.Unlock()
	c.in.End()
	c.finishInbound()
}

func (c *Conn) onError(ctx context.Context, err error) {
	slog.DebugContext(ctx, "rxconn: inbound Flux failed", "error", err, "conduit", c.conduit)
	c.handle(ctx, evRFail, nil)
	// rsocket-go can call this while a payload is still being handled. The
	// inbound direction is finished once that payload is done.
	c.inMu.Lock()
	c.finishInbound()
	c.inMu.Unlock()
}

// write is the writer: it writes what has arrived to the local socket, in
// the order in which it arrived, and applies the end of the inbound data when
// it reaches it. It never calls rsocket-go, so a slow network does not stop
// it. A Conn that was started with AcceptDial connects to its destination
// here first.
func (c *Conn) write(ctx context.Context, dial func(context.Context) (net.Conn, error)) {
	if dial != nil && !c.connect(ctx, dial) {
		return
	}
	sock := c.socket()
	// The window policy says how much one write takes at most.
	chunk := c.rcv.MaxWrite()
	var batch inboxBatch
	for {
		state := c.in.Take(&batch, chunk)
		if batch.Len() == 0 {
			switch state {
			case queueClosed:
				return
			case queueEnded:
				c.handle(ctx, evRFin, nil)
				return
			}
			<-c.in.Wake()
			continue
		}
		if st := c.handle(ctx, evRData, nil); st.local != localWrite {
			batch.Release()
			return
		}
		err := sock.Write(batch.Buffers())
		n := batch.Len()
		if err != nil {
			// A failed write means the local connection is gone.
			c.handle(ctx, evLRst, nil)
			batch.Release()
			return
		}
		batch.Release()
		c.stats.add(-n)
		if c.rcv.Written(n) {
			c.out.WNDDue()
		}
	}
}

// connect connects to the destination and installs the connection as the
// local socket of the Conn. Then it starts the reader. It reports false if
// the Conn has no socket: the dial failed, or the Conn was CLOSED meanwhile.
func (c *Conn) connect(ctx context.Context, dial func(context.Context) (net.Conn, error)) bool {
	// The dial ends when the stream is closed, by whatever closes it.
	// Detach from ctx's direct cancellation so C_CLOSE transitions the state
	// and closes the outbox before dialCtx cancels and returns an error.
	dialCtx, cancel := context.WithCancel(context.WithoutCancel(ctx))
	defer cancel()
	go func() {
		select {
		case <-c.closed.Wait():
			cancel()
		case <-dialCtx.Done():
		}
	}()
	conn, err := dial(dialCtx)
	if err != nil {
		// The destination cannot be reached. That is a failure of the local
		// connection at the start of the stream: the remote side is sent
		// the RST marker.
		c.handle(ctx, evLRst, nil)
		return false
	}
	// The check of the state and the install are one step: a reset that
	// comes before it finds the Conn without a socket and makes it CLOSED,
	// and one that comes after it finds the socket.
	sock := newLocalSocket(conn)
	c.mu.Lock()
	if c.state == StateClosed {
		c.mu.Unlock()
		sock.Apply(localReset)
		return false
	}
	c.sock = sock
	c.mu.Unlock()
	c.start(func() { c.read(ctx, nil) })
	return true
}

func (c *Conn) finishInbound() {
	if c.inFinished.CompareAndSwap(false, true) {
		c.life.release()
	}
}

// lifetime tracks when a stream has ended.
//
// holds counts what still holds the stream: the state machine until its close
// cleanup is done, the inbound Flux until it is no longer used, and each
// running goroutine. The stream has ended when nothing holds it.
type lifetime struct {
	mu    sync.Mutex
	holds int
	ended *latch
}

func newLifetime() *lifetime {
	return &lifetime{
		holds: 2,
		ended: newLatch(),
	}
}

func (l *lifetime) hold() {
	l.mu.Lock()
	l.holds++
	l.mu.Unlock()
}

func (l *lifetime) release() {
	l.mu.Lock()
	l.holds--
	done := l.holds == 0
	l.mu.Unlock()
	if done {
		l.ended.Close()
	}
}

func (l *lifetime) Wait() <-chan struct{} { return l.ended.Wait() }

func (l *lifetime) count() int {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.holds
}

// inboxStats tracks the bytes held in a stream's inbox and reports them to
// Metrics. A nil inboxStats does nothing.
type inboxStats struct {
	metrics   Metrics
	threshold int

	mu     sync.Mutex
	held   int
	full   bool
	closed bool
}

func newInboxStats(m Metrics, threshold int) *inboxStats {
	if m == nil {
		return nil
	}
	return &inboxStats{metrics: m, threshold: threshold}
}

// add reports that the inbox holds delta more bytes.
func (s *inboxStats) add(delta int) {
	if s == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return
	}
	s.held += delta
	s.metrics.InboxBytes(delta)
	if full := s.held >= s.threshold; full != s.full {
		s.full = full
		s.metrics.InboxFull(full)
	}
}

// close reports that the inbox holds nothing any more.
func (s *inboxStats) close() {
	if s == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return
	}
	s.closed = true
	s.metrics.InboxBytes(-s.held)
	s.held = 0
	if s.full {
		s.full = false
		s.metrics.InboxFull(false)
	}
}
