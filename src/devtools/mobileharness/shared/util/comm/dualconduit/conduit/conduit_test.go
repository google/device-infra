package conduit

import (
	"bytes"
	"context"
	"errors"
	"log/slog"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	dconpb "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dconpb"
	"github.com/rsocket/rsocket-go/payload"
	"github.com/rsocket/rsocket-go"
	"github.com/rsocket/rsocket-go/rx/flux"
	"github.com/rsocket/rsocket-go/rx/mono"
	"go.opentelemetry.io/otel/trace"
	"go.opentelemetry.io/otel"
)

func TestConduitCloseViaPumpCtx(t *testing.T) {
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()

	removed := make(chan struct{})
	mrs := newMockRSocket()

	c := New(ctx, "test-id", nil, mrs, func() {
		close(removed)
	}, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))

	if c.ID != "test-id" {
		t.Errorf("New() ID = %v, want %v", c.ID, "test-id")
	}

	// Terminate parent context to trigger watcher closure.
	cancel()

	// Wait for conduit close via context.
	select {
	case <-removed:
		// Success
	case <-time.After(1 * time.Second):
		t.Errorf("after parent context cancel, onRemove called = %v, want %v", false, true)
	}

	select {
	case <-c.Context().Done():
		// Success
	case <-time.After(1 * time.Second):
		t.Errorf("after parent context cancel, c.Context().Done() closed = %v, want %v", false, true)
	}

	select {
	case <-mrs.CloseChan:
		// RSocket was successfully closed.
	case <-time.After(1 * time.Second):
		t.Errorf("after parent context cancel, underlying RSocket closed = %v, want %v", false, true)
	}
}

func TestConduitCloseViaRSocket(t *testing.T) {
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()

	removed := make(chan struct{})
	mrs := newMockRSocket()

	c := New(ctx, "test-id2", nil, mrs, func() {
		close(removed)
	}, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))

	// Simulate RSocket connection drop.
	mrs.Close()

	// Wait for conduit close via RSocket watcher.
	select {
	case <-removed:
		// Success
	case <-time.After(1 * time.Second):
		t.Errorf("after RSocket close, onRemove called = %v, want %v", false, true)
	}

	select {
	case <-c.Context().Done():
		// Conduit context is triggered internally via c.cancel().
	case <-time.After(1 * time.Second):
		t.Errorf("after RSocket close, c.Context().Done() closed = %v, want %v", false, true)
	}
}

func TestConduitExplicitClose(t *testing.T) {
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()

	removed := false
	mrs := newMockRSocket()

	c := New(ctx, "test-id3", nil, mrs, func() {
		removed = true
	}, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))

	// Explicitly close the Conduit.
	if err := c.Close(); err != nil {
		t.Errorf("Close() err = %v, want %v", err, nil)
	}

	// Verify Context (Pump) is cancelled.
	select {
	case <-c.Context().Done():
		// pumpCtx was successfully cancelled.
	default:
		t.Errorf("after explicit Close(), c.Context().Done() closed = %v, want %v", false, true)
	}

	// Verify RSocket is closed.
	select {
	case <-mrs.CloseChan:
		// RSocket was successfully closed.
	default:
		t.Errorf("after explicit Close(), underlying RSocket closed = %v, want %v", false, true)
	}

	// Verify onRemove was called.
	if !removed {
		t.Errorf("after explicit Close(), onRemove called = %v, want %v", removed, true)
	}
}

func TestConduitCloseIdempotent(t *testing.T) {
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()

	removedCount := 0
	mrs := newMockRSocket()

	c := New(ctx, "test-id4", nil, mrs, func() {
		removedCount++
	}, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))

	// Explicitly close the Conduit multiple times.
	if err := c.Close(); err != nil {
		t.Errorf("Close() err = %v, want %v", err, nil)
	}
	if err := c.Close(); err != nil {
		t.Errorf("second Close() err = %v, want %v", err, nil)
	}

	// Verify onRemove was called exactly once.
	if removedCount != 1 {
		t.Errorf("after multiple Close(), onRemove call count = %v, want %v", removedCount, 1)
	}
}

func TestConduitBrokenCounter(t *testing.T) {
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()

	mrs := newMockRSocket()
	meter := otel.Meter("test-conduit")
	counter, _ := meter.Int64Counter("test.broken_count")

	meta := &dconpb.EstablishConduitRequest{
		InstanceId:          "dialer-123",
		DestinationEndpoint: "localhost:8080",
		EntryPort:           9000,
		Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
	}

	c := New(ctx, "test-id-broken", meta, mrs, nil, nil, trace.SpanContext{}, nil, counter, WithLink(linkFor(mrs), nil))
	if err := c.Close(); err != nil {
		t.Errorf("Close() err = %v, want %v", err, nil)
	}
}

// fakeLink is a test link. Close runs closeFn (if set); flush runs the hook
// registered by OnFlush.
type fakeLink struct {
	onFlush atomic.Pointer[func()]
	closeFn func() error
}

func (l *fakeLink) OnFlush(fn func()) { l.onFlush.Store(&fn) }

func (l *fakeLink) Close() error {
	if l.closeFn != nil {
		return l.closeFn()
	}
	return nil
}

func (l *fakeLink) flush() {
	if fn := l.onFlush.Load(); fn != nil {
		(*fn)()
	}
}

// linkFor returns a fakeLink whose Close closes rs, mimicking a transport
// close that causes rsocket-go to close the RSocket and report OnClose.
func linkFor(rs interface{ Close() error }) *fakeLink {
	return &fakeLink{closeFn: rs.Close}
}

var _ rsocket.CloseableRSocket = (*mockRSocket)(nil)

// mockRSocket implements rsocket.CloseableRSocket but does practically nothing and exposes a close chan.
type mockRSocket struct {
	CloseChan chan struct{}
}

func newMockRSocket() *mockRSocket {
	return &mockRSocket{CloseChan: make(chan struct{})}
}

func (m *mockRSocket) Close() error {
	select {
	case <-m.CloseChan:
	default:
		close(m.CloseChan)
	}
	return nil
}

func (m *mockRSocket) OnClose(cb func(error)) {
	go func() {
		<-m.CloseChan
		cb(nil)
	}()
}

func (m *mockRSocket) FireAndForget(msg payload.Payload)             {}
func (m *mockRSocket) MetadataPush(msg payload.Payload)              {}
func (m *mockRSocket) RequestResponse(msg payload.Payload) mono.Mono { return mono.Empty() }
func (m *mockRSocket) RequestStream(msg payload.Payload) flux.Flux   { return flux.Empty() }
func (m *mockRSocket) RequestChannel(msgs flux.Flux) flux.Flux {
	return flux.Empty()
}

// TestConduitClose_DoesNotWaitForStuckStream covers a stream that never ends,
// as one that is blocked in rsocket-go does. Close must give up waiting for
// it, so that the conduit is removed and its session can replace it.
func TestConduitClose_DoesNotWaitForStuckStream(t *testing.T) {
	removed := make(chan struct{})
	mc, l := newMockCloseable(rsocket.NewAbstractSocket())
	c := New(t.Context(), "stuck-stream", nil, mc, func() { close(removed) }, nil, trace.SpanContext{}, nil, nil, WithLink(l, nil))
	c.streamWait = 50 * time.Millisecond
	if !c.streamStarted() {
		t.Fatalf("streamStarted() = false on an open conduit, want true")
	}

	start := time.Now()
	closed := make(chan struct{})
	go func() {
		c.Close()
		close(closed)
	}()

	select {
	case <-closed:
	case <-time.After(5 * time.Second):
		t.Fatalf("Close() did not return within 5s with one stream that never ends")
	}
	if waited := time.Since(start); waited < c.streamWait {
		t.Errorf("Close() returned after %v, want it to wait %v for the stream", waited, c.streamWait)
	}
	select {
	case <-removed:
	default:
		t.Errorf("Close() returned without removing the conduit")
	}
	if got := c.ActiveStreams(); got != 1 {
		t.Errorf("ActiveStreams() after Close() = %d, want 1", got)
	}
	if c.streamStarted() {
		t.Errorf("streamStarted() = true after Close(), want false")
	}

	// The stream may still end later.
	c.streamFinished()
	if got := c.ActiveStreams(); got != 0 {
		t.Errorf("ActiveStreams() after the stream ended = %d, want 0", got)
	}
}

// TestConduitClose_StepsRunInOrder checks the order of the closing steps and
// the state in each of them: the peer is signalled while the context is still
// alive; then the context ends and the entry point closes; the connection is
// closed only when the streams have ended; and the conduit leaves the manager
// last, when it is CLOSED.
func TestConduitClose_StepsRunInOrder(t *testing.T) {
	var (
		mu    sync.Mutex
		steps []string
	)
	record := func(step string) {
		mu.Lock()
		defer mu.Unlock()
		steps = append(steps, step)
	}
	mrs := newMockRSocket()
	l := &fakeLink{closeFn: func() error {
		record("connection closed")
		return mrs.Close()
	}}
	var c *Conduit
	onRemove := func() {
		if got := c.State(); got != StateClosed {
			t.Errorf("State() when the conduit leaves the manager = %v, want %v", got, StateClosed)
		}
		record("removed")
	}
	beforeClose := func() {
		if got := c.State(); got != StateClosing {
			t.Errorf("State() when the peer is signalled = %v, want %v", got, StateClosing)
		}
		if c.streamStarted() {
			t.Errorf("streamStarted() = true once closing has begun, want false")
		}
		if err := c.Context().Err(); err != nil {
			t.Errorf("Context() ended before the peer was signalled: %v", err)
		}
		record("peer signalled")
	}
	c = New(t.Context(), "steps", nil, mrs, onRemove, beforeClose, trace.SpanContext{}, nil, nil, WithLink(l, nil))
	entryClosed := make(chan struct{})
	c.AtEntryClose(func() {
		if c.Context().Err() == nil {
			t.Errorf("the entry point closed before Context() ended")
		}
		record("entry closed")
		close(entryClosed)
	})
	// A stream that ends when the context of the conduit has ended.
	if !c.streamStarted() {
		t.Fatalf("streamStarted() = false on an open conduit, want true")
	}
	go func() {
		<-c.Context().Done()
		<-entryClosed
		record("stream ended")
		c.streamFinished()
	}()
	if got := c.State(); got != StateActive {
		t.Errorf("State() before Close() = %v, want %v", got, StateActive)
	}

	c.Close()

	want := []string{"peer signalled", "entry closed", "stream ended", "connection closed", "removed"}
	mu.Lock()
	defer mu.Unlock()
	if !slices.Equal(steps, want) {
		t.Errorf("Close() ran the steps %q, want %q", steps, want)
	}
	// What registers after the entry point has closed is closed at once.
	late := false
	c.AtEntryClose(func() { late = true })
	if !late {
		t.Errorf("AtEntryClose() on a closed conduit did not run the function")
	}
}

// TestConduitClose_LostConnectionSkipsPeerSignal covers a conduit whose
// connection is lost. There is nobody to signal, so closing must not spend
// the pause of the signal: the session waits for this conduit to be removed
// before it reconnects.
func TestConduitClose_LostConnectionSkipsPeerSignal(t *testing.T) {
	var signalled atomic.Bool
	mrs := newMockRSocket()
	c := New(t.Context(), "lost", nil, mrs, nil, func() { signalled.Store(true) }, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))

	// The connection closes: rsocket-go calls the OnClose callback.
	mrs.Close()

	select {
	case <-c.Done():
	case <-time.After(5 * time.Second):
		t.Fatalf("conduit is %v 5s after its connection was lost, want %v", c.State(), StateClosed)
	}
	if signalled.Load() {
		t.Errorf("the peer was signalled over a connection that was already lost")
	}
}

// TestConduit_ConnectionLostSkipsPeerSignal covers an owner that gives the
// connection up itself, as a dialer does when the keep-alive lifetime runs
// out. rsocket-go reports that close too, but later. The conduit must close
// as one whose connection is lost: no signal to the peer, the reason on its
// trace, and one log line.
func TestConduit_ConnectionLostSkipsPeerSignal(t *testing.T) {
	logs := captureLogs(t)
	var signalled atomic.Bool
	mrs := newMockRSocket()
	c := New(t.Context(), "given-up", nil, mrs, nil, func() { signalled.Store(true) }, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))

	reason := errors.New("nothing was received")
	c.ConnectionLost(reason)
	// The report of rsocket-go, and a second call, change nothing.
	c.ConnectionLost(errors.New("another reason"))

	select {
	case <-c.Done():
	case <-time.After(5 * time.Second):
		t.Fatalf("conduit is %v 5s after ConnectionLost(), want %v", c.State(), StateClosed)
	}
	if signalled.Load() {
		t.Errorf("the peer was signalled over a connection that was given up")
	}
	if err := c.telemetry.Error(); !errors.Is(err, reason) {
		t.Errorf("telemetry.Error() after ConnectionLost(%v) = %v, want that error", reason, err)
	}
	if got := strings.Count(logs.String(), socketClosedLog); got != 1 {
		t.Errorf("%q logged %d times, want once; log:\n%s", socketClosedLog, got, logs.String())
	}
}

// step6RSocket is an RSocket for the tests of the last step of closing. It
// counts the calls of Close, and it reports a close to the conduit only when
// the test says so.
type step6RSocket struct {
	*mockRSocket
	// block, if not nil, holds every Close up until it is closed.
	block chan struct{}

	mu        sync.Mutex
	callbacks []func(error)
	closes    int
}

func (r *step6RSocket) OnClose(cb func(error)) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.callbacks = append(r.callbacks, cb)
}

func (r *step6RSocket) Close() error {
	r.mu.Lock()
	r.closes++
	r.mu.Unlock()
	if r.block != nil {
		<-r.block
	}
	return nil
}

// reportClosed does what rsocket-go does when its loops have ended.
func (r *step6RSocket) reportClosed() {
	r.mu.Lock()
	callbacks := slices.Clone(r.callbacks)
	r.mu.Unlock()
	for _, cb := range callbacks {
		cb(nil)
	}
}

func (r *step6RSocket) closeCalls() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.closes
}

// closeWithin closes c and fails the test if that takes longer than limit.
// It returns how long it took.
func closeWithin(t *testing.T, c *Conduit, limit time.Duration) time.Duration {
	t.Helper()
	start := time.Now()
	closed := make(chan struct{})
	go func() {
		c.Close()
		close(closed)
	}()
	select {
	case <-closed:
	case <-time.After(limit):
		t.Fatalf("Close() did not return within %v; state %v", limit, c.State())
	}
	return time.Since(start)
}

// TestConduitClose_ClosesTheTransportAndLeavesTheRSocketToRSocketGo covers
// the last step of closing on a conduit that was given the close of its
// transport: the conduit closes the transport, rsocket-go closes the RSocket
// itself and reports it, and the conduit does not close the RSocket a second
// time. The close is the conduit's own, not a lost connection.
func TestConduitClose_ClosesTheTransportAndLeavesTheRSocketToRSocketGo(t *testing.T) {
	rs := &step6RSocket{mockRSocket: newMockRSocket()}
	var transportCloses atomic.Int32
	closeTransport := func() error {
		transportCloses.Add(1)
		rs.reportClosed()
		return nil
	}
	c := New(t.Context(), "step6", nil, rs, nil, nil, trace.SpanContext{}, nil, nil, WithLink(&fakeLink{closeFn: closeTransport}, nil))
	c.socketWait = time.Minute

	closeWithin(t, c, 5*time.Second)
	if got := transportCloses.Load(); got != 1 {
		t.Errorf("transport closed %d times, want once", got)
	}
	if got := rs.closeCalls(); got != 0 {
		t.Errorf("RSocket.Close() called %d times, want never: rsocket-go had closed it", got)
	}
	if c.connLost.Load() {
		t.Errorf("connLost = true after Close(), want false: the conduit closed the transport itself")
	}
}

// TestConduitClose_TransportDoneEndsTheWaitForTheRSocket covers a connection
// whose handling has returned without a report from rsocket-go, as when the
// SETUP was refused: the conduit closes the RSocket itself, and does not wait
// for the time limit.
func TestConduitClose_TransportDoneEndsTheWaitForTheRSocket(t *testing.T) {
	rs := &step6RSocket{mockRSocket: newMockRSocket()}
	transportDone := make(chan struct{})
	closeTransport := func() error {
		close(transportDone)
		return nil
	}
	c := New(t.Context(), "step6", nil, rs, nil, nil, trace.SpanContext{}, nil, nil, WithLink(&fakeLink{closeFn: closeTransport}, transportDone))
	c.socketWait = time.Minute

	closeWithin(t, c, 5*time.Second)
	if got := rs.closeCalls(); got != 1 {
		t.Errorf("RSocket.Close() called %d times, want once", got)
	}
}

// TestConduitClose_RSocketThatNeverClosesDoesNotHoldClosing covers an
// rsocket-go that does not report the close and whose Close does not return:
// it is held up in its own close of the connection. The conduit waits for
// the time limit, calls Close without waiting for it, and is CLOSED and
// removed all the same, so that its session can replace it.
func TestConduitClose_RSocketThatNeverClosesDoesNotHoldClosing(t *testing.T) {
	rs := &step6RSocket{mockRSocket: newMockRSocket(), block: make(chan struct{})}
	t.Cleanup(func() { close(rs.block) })
	removed := make(chan struct{})
	c := New(t.Context(), "step6", nil, rs, func() { close(removed) }, nil, trace.SpanContext{}, nil, nil, WithLink(&fakeLink{}, nil))
	c.socketWait = 50 * time.Millisecond

	took := closeWithin(t, c, 5*time.Second)
	if took < c.socketWait {
		t.Errorf("Close() returned after %v, want it to wait %v for rsocket-go", took, c.socketWait)
	}
	select {
	case <-removed:
	default:
		t.Errorf("Close() returned without removing the conduit")
	}
	for deadline := time.Now().Add(5 * time.Second); rs.closeCalls() == 0 && time.Now().Before(deadline); time.Sleep(time.Millisecond) {
	}
	if got := rs.closeCalls(); got != 1 {
		t.Errorf("RSocket.Close() called %d times within 5s, want once", got)
	}
}

// TestConduitBeginClose_ReturnsAtOnce covers a close that is triggered on a
// goroutine of rsocket-go, which must not wait for the steps of closing.
func TestConduitBeginClose_ReturnsAtOnce(t *testing.T) {
	release := make(chan struct{})
	mrs := newMockRSocket()
	c := New(t.Context(), "begin", nil, mrs, nil, func() { <-release }, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))

	returned := make(chan struct{})
	go func() {
		c.BeginClose()
		c.BeginClose()
		close(returned)
	}()
	select {
	case <-returned:
	case <-time.After(5 * time.Second):
		t.Fatalf("BeginClose() did not return within 5s while a closing step was blocked")
	}
	if got := c.State(); got != StateClosing {
		t.Errorf("State() after BeginClose() = %v, want %v", got, StateClosing)
	}

	close(release)
	select {
	case <-c.Done():
	case <-time.After(5 * time.Second):
		t.Fatalf("conduit is %v 5s after the closing step was released, want %v", c.State(), StateClosed)
	}
}

// TestConduitIfActive checks that what IfActive runs is in place before the
// conduit can begin to close, and that it runs nothing once closing has
// begun.
func TestConduitIfActive(t *testing.T) {
	mrs := newMockRSocket()
	c := New(t.Context(), "claim", nil, mrs, nil, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))
	closing := make(chan struct{})
	ran := c.IfActive(func() {
		go func() {
			c.BeginClose()
			close(closing)
		}()
		// BeginClose cannot enter CLOSING while this function runs.
		select {
		case <-closing:
			t.Errorf("BeginClose() returned while the function of IfActive was running")
		case <-time.After(100 * time.Millisecond):
		}
	})
	if !ran {
		t.Errorf("IfActive() = false on an ACTIVE conduit, want true")
	}
	waitClosed(t, c.Done(), "the close of the conduit")
	if c.IfActive(func() { t.Errorf("IfActive() ran its function on a closed conduit") }) {
		t.Errorf("IfActive() = true on a closed conduit, want false")
	}
}

// waitClosed fails the test if ch is not closed within 5 s.
func waitClosed(t *testing.T, ch <-chan struct{}, what string) {
	t.Helper()
	select {
	case <-ch:
	case <-time.After(5 * time.Second):
		t.Fatalf("%s did not happen within 5s", what)
	}
}

// TestConduitClose_EntryPointClosesInReverseOrder checks that the parts of
// the entry point are taken down in the reverse order of their set-up: the
// acceptor relies on it to take the endpoint of a reverse conduit out of the
// mesh before the entry port closes.
func TestConduitClose_EntryPointClosesInReverseOrder(t *testing.T) {
	mrs := newMockRSocket()
	c := New(t.Context(), "order", nil, mrs, nil, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))
	var order []string
	c.AtEntryClose(func() { order = append(order, "listener") })
	c.AtEntryClose(func() { order = append(order, "mesh endpoint") })

	c.Close()

	if want := []string{"mesh endpoint", "listener"}; !slices.Equal(order, want) {
		t.Errorf("Close() closed the entry point in the order %q, want %q", order, want)
	}
}

// closeReportingRSocket is an RSocket that calls its OnClose callbacks from
// Close, with the error that the test gives it. rsocket-go calls them the
// same way whether the connection was closed from this side or was lost.
type closeReportingRSocket struct {
	*mockRSocket
	closeErr error

	mu        sync.Mutex
	callbacks []func(error)
	closed    bool
}

func (r *closeReportingRSocket) OnClose(cb func(error)) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.callbacks = append(r.callbacks, cb)
}

func (r *closeReportingRSocket) Close() error {
	r.mu.Lock()
	if r.closed {
		r.mu.Unlock()
		return nil
	}
	r.closed = true
	callbacks := r.callbacks
	r.mu.Unlock()
	for _, cb := range callbacks {
		cb(r.closeErr)
	}
	return nil
}

// logBuffer collects log output from several goroutines.
type logBuffer struct {
	mu  sync.Mutex
	buf bytes.Buffer
}

func (b *logBuffer) Write(p []byte) (int, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.buf.Write(p)
}

func (b *logBuffer) String() string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.buf.String()
}

// captureLogs sends the log output of the test to the returned buffer.
func captureLogs(t *testing.T) *logBuffer {
	t.Helper()
	logs := &logBuffer{}
	previous := slog.Default()
	slog.SetDefault(slog.New(slog.NewTextHandler(logs, nil)))
	t.Cleanup(func() { slog.SetDefault(previous) })
	return logs
}

// socketClosedLog is what the conduit logs when its connection closed under
// it. Operators read it as "the connection was lost".
const socketClosedLog = "Conduit underlying socket closed"

// TestConduitClose_OwnCloseOfConnectionIsNotLostConnection covers the last
// step of closing, in which the conduit closes its connection itself.
// rsocket-go reports that close like any other, but nothing was lost: the
// conduit must not log a lost connection or record it.
func TestConduitClose_OwnCloseOfConnectionIsNotLostConnection(t *testing.T) {
	logs := captureLogs(t)
	rs := &closeReportingRSocket{mockRSocket: newMockRSocket(), closeErr: errors.New("use of closed network connection")}
	c := New(t.Context(), "clean", nil, rs, nil, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(rs), nil))

	if err := c.Close(); err != nil {
		t.Fatalf("Close() got unexpected error: %v", err)
	}
	if c.connLost.Load() {
		t.Errorf("connLost = true after Close(), want false: the conduit closed the connection itself")
	}
	if err := c.telemetry.Error(); err != nil {
		t.Errorf("telemetry.Error() after Close() = %v, want nil", err)
	}
	if got := logs.String(); strings.Contains(got, socketClosedLog) {
		t.Errorf("Close() logged %q, want that only for a connection that closed under the conduit; log:\n%s", socketClosedLog, got)
	}
}

// TestConduitClose_LostConnectionIsLoggedAndRecorded is the other case: the
// connection closes while the conduit is ACTIVE.
func TestConduitClose_LostConnectionIsLoggedAndRecorded(t *testing.T) {
	logs := captureLogs(t)
	wantErr := errors.New("i/o timeout")
	rs := &closeReportingRSocket{mockRSocket: newMockRSocket(), closeErr: wantErr}
	c := New(t.Context(), "lost", nil, rs, nil, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(rs), nil))

	// The connection closes: rsocket-go calls the OnClose callbacks.
	rs.Close()

	select {
	case <-c.Done():
	case <-time.After(5 * time.Second):
		t.Fatalf("conduit is %v 5s after its connection was lost, want %v", c.State(), StateClosed)
	}
	if !c.connLost.Load() {
		t.Errorf("connLost = false after the connection was lost, want true")
	}
	if err := c.telemetry.Error(); !errors.Is(err, wantErr) {
		t.Errorf("telemetry.Error() after the connection was lost = %v, want %v", err, wantErr)
	}
	if got := logs.String(); !strings.Contains(got, socketClosedLog) {
		t.Errorf("a lost connection was not logged as %q; log:\n%s", socketClosedLog, got)
	}
}

// TestConduit_LostAndLostErr checks Lost and LostErr across a clean close, a
// lost connection with an error (where only the first call counts), and a lost
// connection with a nil error.
func TestConduit_LostAndLostErr(t *testing.T) {
	t.Run("clean_close_is_not_lost", func(t *testing.T) {
		rs := &closeReportingRSocket{mockRSocket: newMockRSocket(), closeErr: errors.New("use of closed network connection")}
		c := New(t.Context(), "clean", nil, rs, nil, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(rs), nil))
		select {
		case <-c.Lost():
			t.Fatalf("Lost() closed on an active conduit")
		default:
		}
		if err := c.LostErr(); err != nil {
			t.Errorf("LostErr() on an active conduit = %v, want nil", err)
		}
		if err := c.Close(); err != nil {
			t.Fatalf("Close() unexpected error: %v", err)
		}
		select {
		case <-c.Lost():
			t.Errorf("Lost() closed after clean Close(), want open")
		default:
		}
		if err := c.LostErr(); err != nil {
			t.Errorf("LostErr() after clean Close() = %v, want nil", err)
		}
	})

	t.Run("first_error_wins", func(t *testing.T) {
		mrs := newMockRSocket()
		c := New(t.Context(), "lost-err", nil, mrs, nil, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))
		first := errors.New("first error")
		c.ConnectionLost(first)
		// Lost is closed synchronously before closing finishes.
		select {
		case <-c.Lost():
		default:
			t.Errorf("Lost() not closed when ConnectionLost returned")
		}
		c.ConnectionLost(errors.New("second error"))
		if err := c.LostErr(); !errors.Is(err, first) {
			t.Errorf("LostErr() = %v, want %v", err, first)
		}
		waitClosed(t, c.Done(), "conduit close")
	})

	t.Run("first_nil_error_wins", func(t *testing.T) {
		mrs := newMockRSocket()
		c := New(t.Context(), "lost-nil", nil, mrs, nil, nil, trace.SpanContext{}, nil, nil, WithLink(linkFor(mrs), nil))
		c.ConnectionLost(nil)
		c.ConnectionLost(errors.New("late error"))
		select {
		case <-c.Lost():
		default:
			t.Errorf("Lost() not closed after ConnectionLost(nil)")
		}
		if err := c.LostErr(); err != nil {
			t.Errorf("LostErr() after ConnectionLost(nil) = %v, want nil", err)
		}
		waitClosed(t, c.Done(), "conduit close")
	})
}
