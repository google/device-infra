package dialer

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net"
	"runtime"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/nettest"
	dconpb "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dconpb"
	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/session"
	dcontransport "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/transport"
	"github.com/rsocket/rsocket-go/core"
	rsockettransport "github.com/rsocket/rsocket-go/core/transport"
	"github.com/rsocket/rsocket-go/payload"
	"github.com/rsocket/rsocket-go"
	"github.com/rsocket/rsocket-go/rx/flux"
	"github.com/rsocket/rsocket-go/rx/mono"
	"github.com/rsocket/rsocket-go/rx"
	"go.opentelemetry.io/otel/trace"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
	"google.golang.org/protobuf/proto"
)

func TestConnectTimeoutFor(t *testing.T) {
	tests := []struct {
		name      string
		keepAlive time.Duration
		want      time.Duration
	}{
		{name: "default keep-alive", keepAlive: 20 * time.Second, want: 10 * time.Second},
		{name: "long keep-alive", keepAlive: 60 * time.Second, want: 10 * time.Second},
		{name: "short keep-alive", keepAlive: 4 * time.Second, want: 2 * time.Second},
		{name: "unset keep-alive", keepAlive: 0, want: 10 * time.Second},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			s := &Service{}
			if got := s.connectTimeoutFor(tc.keepAlive); got != tc.want {
				t.Errorf("connectTimeoutFor(%v) = %v, want %v", tc.keepAlive, got, tc.want)
			}
		})
	}
}

// TestCheckConnection_DialNeverCompletes covers an acceptor that cannot be
// reached: every dial hangs until its context ends. Each attempt must be given
// up after the connect timeout instead of waiting for the transport's own,
// much longer, handshake timeout.
func TestCheckConnection_DialNeverCompletes(t *testing.T) {
	t.Parallel()
	ctx, cancel := context.WithTimeout(t.Context(), 30*time.Second)
	defer cancel()

	hangingDial := func(ctx context.Context) (*rsockettransport.Transport, error) {
		<-ctx.Done()
		return nil, ctx.Err()
	}
	s, err := New(ctx, "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return hangingDial, nil
	}, RetryPolicy{}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	s.connectTimeout = 50 * time.Millisecond

	start := time.Now()
	err = s.CheckConnection(ctx)
	elapsed := time.Since(start)
	if err == nil {
		t.Fatal("CheckConnection() succeeded, want an error")
	}
	// Three attempts with 1s and 2s backoff in between take a little over 3s.
	if elapsed > 10*time.Second {
		t.Errorf("CheckConnection() took %v, want it to give up within 10s", elapsed)
	}
}

// TestCloseTrackingRSocket_OnClose checks that a callback is called with the
// close error whether it is registered before or after the connection
// closed. An acceptor that rejects the setup closes the connection before the
// conduit registers its callback.
func TestCloseTrackingRSocket_OnClose(t *testing.T) {
	closeErr := errors.New("rejected setup")
	for _, tc := range []struct {
		name          string
		registerFirst bool
	}{
		{name: "registered_before_close", registerFirst: true},
		{name: "registered_after_close", registerFirst: false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			r := &closeTrackingRSocket{}
			got := make(chan error, 1)
			onClose := func(err error) { got <- err }
			if tc.registerFirst {
				r.OnClose(onClose)
				r.handleClose(closeErr)
			} else {
				r.handleClose(closeErr)
				r.OnClose(onClose)
			}

			select {
			case err := <-got:
				if !errors.Is(err, closeErr) {
					t.Errorf("OnClose callback got %v, want %v", err, closeErr)
				}
			case <-time.After(5 * time.Second):
				t.Errorf("OnClose callback was not called within 5s")
			}
		})
	}
}

// TestNew_KeepAliveInterval covers the keep-alive interval a dialer starts
// with. Without an interval it uses one that fits the keep-alive lifetime,
// and an interval that does not fit is refused: with it, an idle conduit
// would be closed whenever one keep-alive frame is late.
func TestNew_KeepAliveInterval(t *testing.T) {
	newTransporter := func() (rsockettransport.ClientTransporter, error) {
		return nil, errors.New("not used")
	}
	tests := []struct {
		name     string
		interval time.Duration
		// want is the interval of the Service. 0 means New must fail.
		want time.Duration
	}{
		{name: "unset uses the default", interval: 0, want: 20 * time.Second},
		{name: "default of the dialer binary", interval: 20 * time.Second, want: 20 * time.Second},
		{name: "short", interval: time.Second, want: time.Second},
		{name: "just below half the lifetime", interval: keepAliveLifetime/2 - time.Millisecond, want: keepAliveLifetime/2 - time.Millisecond},
		{name: "half the lifetime", interval: keepAliveLifetime / 2},
		{name: "longer than the lifetime", interval: 60 * time.Second},
		{name: "negative", interval: -time.Second},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			s, err := New(t.Context(), "test-host", "127.0.0.1", newTransporter, RetryPolicy{}, tc.interval)
			if tc.want == 0 {
				if err == nil {
					t.Fatalf("New() with keep-alive interval %v succeeded, want an error (lifetime %v)", tc.interval, keepAliveLifetime)
				}
				return
			}
			if err != nil {
				t.Fatalf("New() with keep-alive interval %v got unexpected error: %v", tc.interval, err)
			}
			if s.KeepAliveTickPeriod != tc.want {
				t.Errorf("New() with keep-alive interval %v: KeepAliveTickPeriod = %v, want %v", tc.interval, s.KeepAliveTickPeriod, tc.want)
			}
		})
	}
}

// goroutinesIn returns how many goroutines of the process have any of
// functions in their stack.
func goroutinesIn(functions ...string) int {
	buf := make([]byte, 1<<20)
	for {
		n := runtime.Stack(buf, true)
		if n < len(buf) {
			buf = buf[:n]
			break
		}
		buf = make([]byte, 2*len(buf))
	}
	count := 0
	for _, g := range strings.Split(string(buf), "\n\n") {
		for _, fn := range functions {
			if strings.Contains(g, fn) {
				count++
				break
			}
		}
	}
	return count
}

// TestFailedDials_LeaveNoGoroutine covers a dialer that cannot reach its
// acceptor, as during a network outage. A dial that fails must leave nothing
// behind, for a conduit as for the pre-flight and health check.
//
// In version 0.2.0 and older each failed dial left one goroutine for good:
// the scavenger (purgePeriodically / purgeStaleWorkers) of a pool that
// rsocket-go creates before it dials. A worker that had lost its acceptor for
// a few hours had hundreds of them.
func TestFailedDials_LeaveNoGoroutine(t *testing.T) {
	const dials = 20
	// scavengers matches the pool scavenger goroutine across ants versions
	// (purgePeriodically in older v2, purgeStaleWorkers in v2.12+).
	scavengers := []string{"purgePeriodically", "purgeStaleWorkers"}
	refusedDial := func(context.Context) (*rsockettransport.Transport, error) {
		return nil, errors.New("connection refused")
	}
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return refusedDial, nil
	}, RetryPolicy{}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	establish := func() {
		t.Helper()
		_, err := s.EstablishConduit(t.Context(), &dconpb.EstablishConduitRequest{
			Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
			EntryPort:           1,
			DestinationEndpoint: "127.0.0.1:1",
		})
		if err == nil {
			t.Fatalf("EstablishConduit() succeeded although every dial is refused")
		}
	}

	// The first dial starts what the process keeps for good (ants' default
	// pool and reactor-go's elastic scheduler pool, spawned asynchronously).
	// Wait for both scavengers to enter their loops before sampling before.
	establish()
	for deadline := time.Now().Add(2 * time.Second); goroutinesIn(scavengers...) < 2 && time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
	}
	before := goroutinesIn(scavengers...)

	for range dials {
		establish()
	}
	// The pre-flight and health check makes three attempts.
	if err := s.CheckConnection(t.Context()); err == nil {
		t.Fatalf("CheckConnection() succeeded although every dial is refused")
	}

	if after := goroutinesIn(scavengers...); after > before {
		t.Errorf("%d failed dials left %d more ants scavenger goroutines (%d before, %d after), want none", dials+3, after-before, before, after)
	}
}

// TestEstablishConduit_AcceptorSilentAfterSetup covers a path to the acceptor
// that dies right after the connection has opened: the SETUP frame is sent,
// and nothing ever comes back. The dialer must close such a conduit when its
// keep-alive lifetime has run out, so that its session can replace it.
//
// In version 0.2.0 and older no lifetime ran before the first frame arrived,
// and the conduit stayed until the operating system gave up on the
// connection, after about 15 minutes.
func TestEstablishConduit_AcceptorSilentAfterSetup(t *testing.T) {
	t.Parallel()
	const (
		lifetime = 600 * time.Millisecond
		limit    = 5 * time.Second
	)
	// An acceptor that reads what it is sent and answers nothing.
	lis, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("net.Listen got unexpected error: %v", err)
	}
	defer lis.Close()
	go func() {
		for {
			conn, err := lis.Accept()
			if err != nil {
				return
			}
			go func() {
				defer conn.Close()
				buf := make([]byte, 4096)
				for {
					if _, err := conn.Read(buf); err != nil {
						return
					}
				}
			}()
		}
	}()
	entry, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("net.Listen got unexpected error: %v", err)
	}
	entryPort := entry.Addr().(*net.TCPAddr).Port
	entry.Close()

	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return rsocket.TCPClient().SetAddr(lis.Addr().String()).Build(), nil
	}, RetryPolicy{}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	s.keepAliveLifetime = lifetime

	start := time.Now()
	resp, err := s.EstablishConduit(t.Context(), &dconpb.EstablishConduitRequest{
		Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
		EntryPort:           int32(entryPort),
		DestinationEndpoint: "127.0.0.1:1",
	})
	if err != nil {
		t.Fatalf("EstablishConduit() got unexpected error: %v", err)
	}

	for time.Since(start) < limit {
		if _, err := s.Manager.Conduit(resp.ConduitId); err != nil {
			if got := time.Since(start); got < lifetime/2 {
				t.Errorf("conduit closed after %v, want not before the lifetime of %v", got, lifetime)
			}
			return
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Errorf("conduit to an acceptor that never answers is still open after %v, want it closed after the lifetime of %v", limit, lifetime)
}

// stalledRSocket is a connection whose send queue is full: MetadataPush does
// not return until the connection is closed.
type stalledRSocket struct {
	pushing chan struct{}
	closed  chan struct{}
}

func (r stalledRSocket) MetadataPush(payload.Payload) {
	close(r.pushing)
	<-r.closed
}

// TestSendCloseSignal_DoesNotWaitForStalledConnection covers the CLOSE signal
// of a reverse conduit on a connection that has stalled. Sending it must not
// hold up closing: a conduit that does not finish closing is never replaced.
func TestSendCloseSignal_DoesNotWaitForStalledConnection(t *testing.T) {
	rs := stalledRSocket{pushing: make(chan struct{}), closed: make(chan struct{})}
	defer close(rs.closed)
	returned := make(chan struct{})
	start := time.Now()
	go func() {
		sendCloseSignal(t.Context(), rs, "stalled")
		close(returned)
	}()

	select {
	case <-returned:
		if got := time.Since(start); got < reverseConduitCloseSignalDelay {
			t.Errorf("sendCloseSignal() returned after %v, want it to pause for %v", got, reverseConduitCloseSignalDelay)
		}
	case <-time.After(5 * time.Second):
		t.Fatalf("sendCloseSignal() did not return within 5s on a connection that has stalled")
	}
	select {
	case <-rs.pushing:
	case <-time.After(5 * time.Second):
		t.Errorf("sendCloseSignal() did not send the signal")
	}
}

// testAcceptor is an RSocket server that accepts every connection, as an
// acceptor does for a forward conduit, and answers the probe of the health
// check. A test can make it lose connections.
type testAcceptor struct {
	addr string
	// accepted counts the TCP connections that the server has accepted.
	accepted atomic.Int32
	// dying is how many of the next connections are lost right after they
	// have opened.
	dying atomic.Int32
	// pushLocator makes the server send a locator on every conduit, as an
	// acceptor does for a reverse conduit.
	pushLocator atomic.Bool

	// answered counts the streams whose answer has left the server.
	answered atomic.Int32

	pushMu sync.Mutex
	// onPush is called with the metadata of each METADATA_PUSH frame that a
	// dialer sends.
	onPush func(metadata string)

	mu   sync.Mutex
	open map[net.Conn]bool
}

// trackingListener hands the connections it accepts to its testAcceptor.
type trackingListener struct {
	net.Listener
	acc *testAcceptor
}

type trackedConn struct {
	net.Conn
	acc *testAcceptor
}

func (c trackedConn) Close() error {
	c.acc.mu.Lock()
	delete(c.acc.open, c.Conn)
	c.acc.mu.Unlock()
	return c.Conn.Close()
}

func (l trackingListener) Accept() (net.Conn, error) {
	conn, err := l.Listener.Accept()
	if err != nil {
		return nil, err
	}
	n := l.acc.accepted.Add(1)
	l.acc.mu.Lock()
	l.acc.open[conn] = true
	l.acc.mu.Unlock()
	if l.acc.dying.Add(-1) >= 0 {
		// The delay differs from one connection to the next, so that the
		// loss hits the dialer at different points of its work.
		time.AfterFunc(time.Duration(n%20)*25*time.Microsecond, func() { conn.Close() })
	}
	return trackedConn{Conn: conn, acc: l.acc}, nil
}

// setOnPush sets the function that is called with the metadata of each
// METADATA_PUSH frame that a dialer sends.
func (a *testAcceptor) setOnPush(fn func(metadata string)) {
	a.pushMu.Lock()
	defer a.pushMu.Unlock()
	a.onPush = fn
}

func (a *testAcceptor) pushed(msg payload.Payload) {
	metadata, _ := msg.Metadata()
	a.pushMu.Lock()
	fn := a.onPush
	a.pushMu.Unlock()
	if fn != nil {
		fn(string(metadata))
	}
}

// answerBytes is how much the server answers to every stream: more than the
// buffers of a local connection take.
const answerBytes = 32 << 20

// answer answers a stream with answerBytes of data, as a destination does
// that sends a file.
func (a *testAcceptor) answer(incoming flux.Flux) flux.Flux {
	incoming.Subscribe(context.Background(),
		rx.OnSubscribe(func(_ context.Context, su rx.Subscription) { su.Request(rx.RequestMax) }))
	return flux.Create(func(_ context.Context, sink flux.Sink) {
		go func() {
			// The connection may close under the stream.
			defer func() { _ = recover() }()
			chunk := make([]byte, 64<<10)
			for sent := 0; sent < answerBytes; sent += len(chunk) {
				sink.Next(payload.New(chunk, nil))
			}
			a.answered.Add(1)
		}()
	})
}

// loseAll loses every open connection, as a network failure does.
func (a *testAcceptor) loseAll() {
	a.mu.Lock()
	defer a.mu.Unlock()
	for conn := range a.open {
		conn.Close()
	}
}

// openConns returns the number of connections that the server has not closed
// and that have not been lost.
func (a *testAcceptor) openConns() int {
	a.mu.Lock()
	defer a.mu.Unlock()
	return len(a.open)
}

func startTestAcceptor(t *testing.T) *testAcceptor {
	t.Helper()
	lis, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("net.Listen got unexpected error: %v", err)
	}
	acc := &testAcceptor{addr: lis.Addr().String(), open: make(map[net.Conn]bool)}
	locator, err := proto.Marshal(&dconpb.EstablishConduitResponse{
		ServiceLocator: &dconpb.ServiceLocator{Locator: &dconpb.ServiceLocator_Sni{Sni: "svc.test.dcon"}},
	})
	if err != nil {
		t.Fatalf("proto.Marshal got unexpected error: %v", err)
	}
	go func() {
		_ = rsocket.Receive().
			Acceptor(func(_ context.Context, setup payload.SetupPayload, rs rsocket.CloseableRSocket) (rsocket.RSocket, error) {
				if setup.DataUTF8() != probeSignal {
					if acc.pushLocator.Load() {
						go rs.MetadataPush(payload.New(nil, locator))
					}
					return rsocket.NewAbstractSocket(rsocket.MetadataPush(acc.pushed), rsocket.RequestChannel(acc.answer)), nil
				}
				return rsocket.NewAbstractSocket(rsocket.RequestResponse(func(msg payload.Payload) mono.Mono {
					return mono.Just(payload.New([]byte("ACK "+msg.DataUTF8()), nil))
				})), nil
			}).
			Transport(func(context.Context) (rsockettransport.ServerTransport, error) {
				return rsockettransport.NewTCPServerTransport(func(context.Context) (net.Listener, error) {
					return trackingListener{Listener: lis, acc: acc}, nil
				}), nil
			}).
			Serve(t.Context())
	}()
	t.Cleanup(func() { lis.Close() })
	return acc
}

func freeTCPPort(t *testing.T) int {
	t.Helper()
	lis, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("net.Listen got unexpected error: %v", err)
	}
	defer lis.Close()
	return lis.Addr().(*net.TCPAddr).Port
}

func forwardSessionRequest(entryPort int) *dconpb.EstablishSessionRequest {
	return &dconpb.EstablishSessionRequest{
		EstablishConduitRequest: &dconpb.EstablishConduitRequest{
			Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
			EntryPort:           int32(entryPort),
			DestinationEndpoint: "127.0.0.1:1",
		},
		AutoReconnect: true,
	}
}

// TestSessionReconnect_ConnectionThatDiesAtOnceIsReplaced covers a network
// that flaps: the connection of a forward session is lost, and each new one
// is lost again right after it has opened, many times over. When the network
// is back, the session must have a conduit again.
//
// In version 0.2.0 and older a new conduit was recorded in its session only
// after it had been established. If its connection was lost in between,
// nobody was told, the session kept the ID of a conduit that no longer
// existed, and its port stayed dead until the dialer was restarted.
func TestSessionReconnect_ConnectionThatDiesAtOnceIsReplaced(t *testing.T) {
	t.Parallel()
	const dying = 500
	acc := startTestAcceptor(t)
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return rsocket.TCPClient().SetAddr(acc.addr).Build(), nil
	}, RetryPolicy{Strategy: &ConstantBackoff{Interval: time.Millisecond}}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	entryPort := freeTCPPort(t)
	if _, err := s.EstablishSession(t.Context(), forwardSessionRequest(entryPort)); err != nil {
		t.Fatalf("EstablishSession() got unexpected error: %v", err)
	}
	if err := s.CheckSessions(); err != nil {
		t.Fatalf("CheckSessions() after EstablishSession() got unexpected error: %v", err)
	}

	acc.dying.Store(dying)
	acc.loseAll()

	// The network is back when the acceptor has lost the last of these
	// connections. From then on the session must get a conduit whose entry
	// port works.
	const limit = time.Minute
	working := func() error {
		if left := acc.dying.Load(); left > 0 {
			return fmt.Errorf("the session stopped reconnecting: the acceptor has seen %d connections and would still lose %d", acc.accepted.Load(), left)
		}
		if err := s.CheckSessions(); err != nil {
			return err
		}
		conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", entryPort), time.Second)
		if err != nil {
			return fmt.Errorf("entry port: %v", err)
		}
		return conn.Close()
	}
	for deadline := time.Now().Add(limit); time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
		if working() == nil {
			return
		}
	}
	t.Errorf("%v after the connection was lost, the session has no working conduit: %v", limit, working())
}

// TestTeardownSession_ReconnectInFlightLeavesNoConduit covers a session that
// is torn down while it reconnects, with a connection attempt in flight that
// completes only afterwards. The conduit of that attempt belongs to no
// session, so it must be closed again: nobody else would ever close it, and
// it would keep the entry port.
func TestTeardownSession_ReconnectInFlightLeavesNoConduit(t *testing.T) {
	acc := startTestAcceptor(t)
	var slow atomic.Bool
	dialing, gate := make(chan struct{}, 16), make(chan struct{})
	var gateOnce sync.Once
	openGate := func() { gateOnce.Do(func() { close(gate) }) }
	t.Cleanup(openGate)
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		dial := rsocket.TCPClient().SetAddr(acc.addr).Build()
		return func(ctx context.Context) (*rsockettransport.Transport, error) {
			if slow.Load() {
				// A dial that completes late, whatever happens to its
				// context meanwhile.
				dialing <- struct{}{}
				<-gate
				ctx = context.WithoutCancel(ctx)
			}
			return dial(ctx)
		}, nil
	}, RetryPolicy{Strategy: &ConstantBackoff{Interval: time.Millisecond}}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	entryPort := freeTCPPort(t)
	resp, err := s.EstablishSession(t.Context(), forwardSessionRequest(entryPort))
	if err != nil {
		t.Fatalf("EstablishSession() got unexpected error: %v", err)
	}

	// The connection is lost, and the session starts to reconnect. The
	// acceptor can only lose a connection that it has accepted.
	for deadline := time.Now().Add(5 * time.Second); acc.openConns() == 0 && time.Now().Before(deadline); time.Sleep(time.Millisecond) {
	}
	slow.Store(true)
	acc.loseAll()
	select {
	case <-dialing:
	case <-time.After(5 * time.Second):
		t.Fatalf("the session did not start to reconnect within 5s after its connection was lost")
	}

	if _, err := s.TeardownSession(t.Context(), &dconpb.TeardownSessionRequest{SessionId: resp.SessionId}); err != nil {
		t.Fatalf("TeardownSession() got unexpected error: %v", err)
	}
	// Only now does the attempt that was in flight get its connection.
	openGate()

	const limit = 5 * time.Second
	entryFree := func() bool {
		lis, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", entryPort))
		if err != nil {
			return false
		}
		lis.Close()
		return true
	}
	for deadline := time.Now().Add(limit); time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
		if acc.accepted.Load() >= 2 && acc.openConns() == 0 && entryFree() {
			return
		}
	}
	t.Errorf("%v after TeardownSession(): the acceptor has seen %d connections and %d are still open, entry port free = %t; want the late connection closed and the entry port free", limit, acc.accepted.Load(), acc.openConns(), entryFree())
}

// TestCheckSessions covers the part of the health check that looks at the
// forward ports: a forward session without an ACTIVE conduit is a port that
// does not work.
func TestCheckSessions(t *testing.T) {
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return nil, errors.New("not used")
	}, RetryPolicy{}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	if err := s.CheckSessions(); err != nil {
		t.Errorf("CheckSessions() without sessions got unexpected error: %v", err)
	}

	// A reverse session is not a forward port.
	reverse := &dconpb.EstablishSessionRequest{EstablishConduitRequest: &dconpb.EstablishConduitRequest{
		Type: dconpb.EstablishConduitRequest_CONDUIT_TYPE_REVERSE,
	}}
	if got, _ := s.Sessions.Claim(session.New(t.Context(), "reverse", reverse, []string{"gone"})); got != session.Created {
		t.Fatalf("Sessions.Claim() = %v, want Created", got)
	}
	if err := s.CheckSessions(); err != nil {
		t.Errorf("CheckSessions() with a reverse session without conduit got unexpected error: %v", err)
	}

	// A forward session that is being established has had no conduit yet.
	if got, _ := s.Sessions.Claim(session.New(t.Context(), "new", forwardSessionRequest(8008), nil)); got != session.Created {
		t.Fatalf("Sessions.Claim() = %v, want Created", got)
	}
	if err := s.CheckSessions(); err != nil {
		t.Errorf("CheckSessions() with a forward session that is being established got unexpected error: %v", err)
	}

	// A forward session whose conduit is missing, as while it reconnects.
	forward := forwardSessionRequest(8006)
	forward.AutoReconnect = false
	if got, _ := s.Sessions.Claim(session.New(t.Context(), "forward", forward, []string{"c1"})); got != session.Created {
		t.Fatalf("Sessions.Claim() = %v, want Created", got)
	}
	if err := s.CheckSessions(); err == nil || !strings.Contains(err.Error(), "8006") {
		t.Errorf("CheckSessions() with a forward session whose conduit is missing = %v, want an error that names port 8006", err)
	}

	// The conduit exists and is ACTIVE.
	inSignal, release := make(chan struct{}), make(chan struct{})
	c, err := s.Manager.Add(t.Context(), "c1", forward.EstablishConduitRequest, nil, func() {
		close(inSignal)
		<-release
	}, trace.SpanContext{})
	if err != nil {
		t.Fatalf("Manager.Add() got unexpected error: %v", err)
	}
	if err := s.CheckSessions(); err != nil {
		t.Errorf("CheckSessions() with an ACTIVE conduit got unexpected error: %v", err)
	}

	// The conduit is closing: it no longer serves its port.
	c.BeginClose()
	waitClosed(t, inSignal, "the closing step of the conduit")
	if err := s.CheckSessions(); err == nil {
		t.Errorf("CheckSessions() with a conduit that is closing succeeded, want an error")
	}
	close(release)
	waitClosed(t, c.Done(), "the close of the conduit")
}

// TestCheckHealth_AcceptorAnswersButForwardPortIsDead covers the failure in
// which the acceptor can be reached and a forward port is dead all the same.
// The health check must report it.
//
// In version 0.2.0 and older the health check only probed the acceptor: a
// worker whose port 8006 was dead passed it every minute for four days.
func TestCheckHealth_AcceptorAnswersButForwardPortIsDead(t *testing.T) {
	acc := startTestAcceptor(t)
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return rsocket.TCPClient().SetAddr(acc.addr).Build(), nil
	}, RetryPolicy{}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	if err := s.CheckHealth(t.Context()); err != nil {
		t.Fatalf("CheckHealth() without sessions got unexpected error: %v", err)
	}

	forward := forwardSessionRequest(8006)
	forward.AutoReconnect = false
	if got, _ := s.Sessions.Claim(session.New(t.Context(), "forward", forward, []string{"gone"})); got != session.Created {
		t.Fatalf("Sessions.Claim() = %v, want Created", got)
	}

	if err := s.CheckHealth(t.Context()); err == nil || !strings.Contains(err.Error(), "8006") {
		t.Errorf("CheckHealth() with a forward port without conduit = %v, want an error that names port 8006", err)
	}
}

// TestTeardownSession_EndsConnectionAttemptInFlight covers a session that is
// torn down while it reconnects and its connection attempt hangs, as it does
// when the acceptor cannot be reached. The attempt must end with the session,
// not run on until the connect timeout.
func TestTeardownSession_EndsConnectionAttemptInFlight(t *testing.T) {
	acc := startTestAcceptor(t)
	var hang atomic.Bool
	dialing, ended := make(chan struct{}, 16), make(chan error, 16)
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		dial := rsocket.TCPClient().SetAddr(acc.addr).Build()
		return func(ctx context.Context) (*rsockettransport.Transport, error) {
			if hang.Load() {
				dialing <- struct{}{}
				<-ctx.Done()
				ended <- ctx.Err()
				return nil, ctx.Err()
			}
			return dial(ctx)
		}, nil
	}, RetryPolicy{Strategy: &ConstantBackoff{Interval: time.Millisecond}}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	resp, err := s.EstablishSession(t.Context(), forwardSessionRequest(freeTCPPort(t)))
	if err != nil {
		t.Fatalf("EstablishSession() got unexpected error: %v", err)
	}
	// The connection is lost, and the session starts to reconnect. The
	// acceptor can only lose a connection that it has accepted.
	for deadline := time.Now().Add(5 * time.Second); acc.openConns() == 0 && time.Now().Before(deadline); time.Sleep(time.Millisecond) {
	}
	hang.Store(true)
	acc.loseAll()
	select {
	case <-dialing:
	case <-time.After(5 * time.Second):
		t.Fatalf("the session did not start to reconnect within 5s after its connection was lost")
	}

	if _, err := s.TeardownSession(t.Context(), &dconpb.TeardownSessionRequest{SessionId: resp.SessionId}); err != nil {
		t.Fatalf("TeardownSession() got unexpected error: %v", err)
	}

	// The connect timeout of the attempt is 10 s.
	const limit = 2 * time.Second
	select {
	case <-ended:
	case <-time.After(limit):
		t.Errorf("the connection attempt is still running %v after TeardownSession(), want it ended with the session", limit)
	}
	// And no further attempt starts.
	select {
	case <-dialing:
		t.Errorf("a new connection attempt started after TeardownSession()")
	case <-time.After(300 * time.Millisecond):
	}
}

// TestEstablishSession_FailureLeavesNothingBehind covers a session of two
// conduits of which one is established and the other fails. EstablishSession
// fails, and it must leave neither the session nor the conduit that was
// established, and must not start to reconnect.
func TestEstablishSession_FailureLeavesNothingBehind(t *testing.T) {
	t.Parallel()
	acc := startTestAcceptor(t)
	acc.pushLocator.Store(true)
	var dials atomic.Int32
	failSecond := make(chan struct{})
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		dial := rsocket.TCPClient().SetAddr(acc.addr).Build()
		return func(ctx context.Context) (*rsockettransport.Transport, error) {
			if dials.Add(1) == 2 {
				// The second conduit fails once the first is established.
				<-failSecond
				return nil, errors.New("connection refused")
			}
			return dial(ctx)
		}, nil
	}, RetryPolicy{Strategy: &ConstantBackoff{Interval: time.Millisecond}}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()

	result := make(chan error, 1)
	go func() {
		_, err := s.EstablishSession(t.Context(), reverseSessionRequest(2))
		result <- err
	}()
	// Wait until the first conduit is established and in its session.
	var established []string
	for deadline := time.Now().Add(5 * time.Second); len(established) == 0 && time.Now().Before(deadline); time.Sleep(time.Millisecond) {
		for _, sess := range s.Sessions.Sessions() {
			established = sess.Conduits()
		}
	}
	if len(established) != 1 {
		t.Fatalf("the session has the conduits %v 5s after EstablishSession() began, want one", established)
	}

	close(failSecond)

	select {
	case err := <-result:
		if err == nil {
			t.Fatalf("EstablishSession() succeeded although one of its conduits failed")
		}
	case <-time.After(5 * time.Second):
		t.Fatalf("EstablishSession() did not return within 5s after one of its conduits failed")
	}
	if got := s.Sessions.Sessions(); len(got) != 0 {
		t.Errorf("after EstablishSession() failed, the dialer still has %d session(s), want none", len(got))
	}
	if _, err := s.Manager.Conduit(established[0]); err == nil {
		t.Errorf("after EstablishSession() failed, the conduit that was established is still in the manager")
	}
	for deadline := time.Now().Add(5 * time.Second); acc.openConns() != 0 && time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
	}
	if got := acc.openConns(); got != 0 {
		t.Errorf("after EstablishSession() failed, the acceptor still has %d open connection(s), want none", got)
	}
	// Nothing reconnects.
	time.Sleep(300 * time.Millisecond)
	if got := dials.Load(); got != 2 {
		t.Errorf("the dialer made %d connection attempts, want 2: nothing may reconnect after EstablishSession() failed", got)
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

// reverseSessionRequest returns the request for a session of reverse conduits.
func reverseSessionRequest(conduits int) *dconpb.EstablishSessionRequest {
	return &dconpb.EstablishSessionRequest{
		EstablishConduitRequest: &dconpb.EstablishConduitRequest{
			Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_REVERSE,
			Protocol:            dconpb.EstablishConduitRequest_PROTOCOL_TCP,
			ServerName:          "svc",
			InstanceId:          "test",
			DestinationEndpoint: "127.0.0.1:1",
		},
		ReverseConduitCount: int32(conduits),
		AutoReconnect:       true,
	}
}

// TestTeardownSession_ReverseConduitSignalsBeforeItsStreamsEnd covers the
// teardown of a session of reverse conduits. The entry port of a reverse
// conduit is on the acceptor, so the dialer must send the CLOSE signal while
// the context of the conduit is still alive, and end the streams only after
// it: otherwise the acceptor sends clients into a conduit whose streams the
// dialer has already reset.
func TestTeardownSession_ReverseConduitSignalsBeforeItsStreamsEnd(t *testing.T) {
	acc := startTestAcceptor(t)
	acc.pushLocator.Store(true)
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return rsocket.TCPClient().SetAddr(acc.addr).Build(), nil
	}, RetryPolicy{Strategy: &ConstantBackoff{Interval: time.Millisecond}}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	resp, err := s.EstablishSession(t.Context(), reverseSessionRequest(1))
	if err != nil {
		t.Fatalf("EstablishSession() got unexpected error: %v", err)
	}
	con, err := s.Manager.Conduit(resp.EstablishConduitResponses[0].ConduitId)
	if err != nil {
		t.Fatalf("Manager.Conduit() got unexpected error: %v", err)
	}
	// What the context of the conduit says when the signal reaches the
	// acceptor. The dialer pauses for 100 ms after it has sent the signal.
	contextAtSignal := make(chan error, 1)
	acc.setOnPush(func(metadata string) {
		if metadata == closeSignal {
			select {
			case contextAtSignal <- con.Context().Err():
			default:
			}
		}
	})

	if _, err := s.TeardownSession(t.Context(), &dconpb.TeardownSessionRequest{SessionId: resp.SessionId}); err != nil {
		t.Fatalf("TeardownSession() got unexpected error: %v", err)
	}

	select {
	case err := <-contextAtSignal:
		if err != nil {
			t.Errorf("the context of the conduit had ended (%v) when the CLOSE signal reached the acceptor, want the streams ended only after the signal", err)
		}
	case <-time.After(5 * time.Second):
		t.Errorf("the acceptor got no CLOSE signal within 5s after TeardownSession()")
	}
}

// sessionTestDialer is a dialer with a test acceptor. It counts its connection
// attempts, and fails them while fail is set.
type sessionTestDialer struct {
	*Service
	acc   *testAcceptor
	dials atomic.Int32
	fail  atomic.Bool
	// stop ends the context of the dialer, as its shutdown does.
	stop context.CancelFunc
}

// newSessionTestDialer returns a sessionTestDialer. With pushLocator, its
// acceptor answers every conduit with a locator, as an acceptor does for a
// reverse conduit.
func newSessionTestDialer(t *testing.T, pushLocator bool) *sessionTestDialer {
	t.Helper()
	d := &sessionTestDialer{acc: startTestAcceptor(t)}
	d.acc.pushLocator.Store(pushLocator)
	ctx, stop := context.WithCancel(t.Context())
	t.Cleanup(stop)
	d.stop = stop
	s, err := New(ctx, "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		dial := rsocket.TCPClient().SetAddr(d.acc.addr).Build()
		return func(ctx context.Context) (*rsockettransport.Transport, error) {
			d.dials.Add(1)
			if d.fail.Load() {
				return nil, errors.New("connection refused")
			}
			return dial(ctx)
		}, nil
	}, RetryPolicy{Strategy: &ConstantBackoff{Interval: time.Millisecond}}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	t.Cleanup(s.Manager.Shutdown)
	d.Service = s
	return d
}

// conduitIDs returns the IDs of the conduits of resp.
func conduitIDs(resp *dconpb.EstablishSessionResponse) []string {
	var ids []string
	for _, c := range resp.GetEstablishConduitResponses() {
		ids = append(ids, c.GetConduitId())
	}
	return ids
}

// checkSessions fails the test unless the dialer has exactly the sessions
// of want, with exactly their conduits in the conduit manager, and the
// acceptor has one connection for each of those conduits.
func (d *sessionTestDialer) checkSessions(t *testing.T, want ...*dconpb.EstablishSessionResponse) {
	t.Helper()
	wantSessions := make(map[string]bool)
	wantConduits := 0
	for _, resp := range want {
		wantSessions[resp.GetSessionId()] = true
		wantConduits += len(resp.GetEstablishConduitResponses())
		for _, id := range conduitIDs(resp) {
			if _, err := d.Manager.Conduit(id); err != nil {
				t.Errorf("conduit %s of session %s is not in the manager: %v", id, resp.GetSessionId(), err)
			}
		}
	}
	var got []string
	for _, sess := range d.Sessions.Sessions() {
		got = append(got, sess.ID)
		if !wantSessions[sess.ID] {
			t.Errorf("the dialer has the session %s with the conduits %v, want it torn down", sess.ID, sess.Conduits())
		}
	}
	if len(got) != len(want) {
		t.Errorf("the dialer has the sessions %v, want %d", got, len(want))
	}
	for deadline := time.Now().Add(5 * time.Second); d.acc.openConns() != wantConduits && time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
	}
	if got := d.acc.openConns(); got != wantConduits {
		t.Errorf("the acceptor has %d open connections, want %d", got, wantConduits)
	}
}

// sameIDs reports whether a and b hold the same IDs, in any order.
func sameIDs(a, b []string) bool {
	if len(a) != len(b) {
		return false
	}
	in := make(map[string]bool)
	for _, id := range a {
		in[id] = true
	}
	for _, id := range b {
		if !in[id] {
			return false
		}
	}
	return true
}

// TestEstablishSession_SameRequestKeepsSession covers a client that asks for
// its session again with the same request, as a lab server does when it
// restarts after its process ended without TeardownSession. The key keeps
// its session: the caller gets the same session ID and the conduits that
// run, no conduit is touched, and no connection is made.
//
// In version 0.3.0 and older every request made a new session: each restart
// of the lab server of a worker left two more conduits on its dialer and
// acceptor, and a second forward request for a port failed to listen.
func TestEstablishSession_SameRequestKeepsSession(t *testing.T) {
	for _, tc := range []struct {
		name        string
		pushLocator bool
		request     func(t *testing.T) *dconpb.EstablishSessionRequest
		conduits    int
	}{
		{
			name:        "reverse",
			pushLocator: true,
			request:     func(*testing.T) *dconpb.EstablishSessionRequest { return reverseSessionRequest(2) },
			conduits:    2,
		},
		{
			name:     "forward",
			request:  func(t *testing.T) *dconpb.EstablishSessionRequest { return forwardSessionRequest(freeTCPPort(t)) },
			conduits: 1,
		},
	} {
		t.Run(tc.name, func(t *testing.T) {
			d := newSessionTestDialer(t, tc.pushLocator)
			req := tc.request(t)
			first, err := d.EstablishSession(t.Context(), req)
			if err != nil {
				t.Fatalf("first EstablishSession() got unexpected error: %v", err)
			}

			// Nothing is dialed for a session that is kept, so it does not
			// matter that the acceptor cannot be reached.
			d.fail.Store(true)
			second, err := d.EstablishSession(t.Context(), proto.Clone(req).(*dconpb.EstablishSessionRequest))
			if err != nil {
				t.Fatalf("second EstablishSession() with the same request got unexpected error: %v", err)
			}
			if second.SessionId != first.SessionId {
				t.Errorf("second EstablishSession() returned the session %s, want the session %s of the first request", second.SessionId, first.SessionId)
			}
			if got, want := conduitIDs(second), conduitIDs(first); !sameIDs(got, want) {
				t.Errorf("second EstablishSession() returned the conduits %v, want the running conduits %v of the session", got, want)
			}
			for _, c := range second.GetEstablishConduitResponses() {
				if c.GetServiceLocator() != nil {
					t.Errorf("the reply for a kept session has the locator %v for conduit %s, want none", c.GetServiceLocator(), c.GetConduitId())
				}
			}
			if got := d.dials.Load(); got != int32(tc.conduits) {
				t.Errorf("the dialer made %d connection attempts, want %d: a kept session connects nothing", got, tc.conduits)
			}
			d.checkSessions(t, first)

			// The session ID tears the session down, and frees its key: the
			// next request makes a new session.
			d.fail.Store(false)
			if _, err := d.TeardownSession(t.Context(), &dconpb.TeardownSessionRequest{SessionId: first.SessionId}); err != nil {
				t.Fatalf("TeardownSession() got unexpected error: %v", err)
			}
			third, err := d.EstablishSession(t.Context(), proto.Clone(req).(*dconpb.EstablishSessionRequest))
			if err != nil {
				t.Fatalf("EstablishSession() after TeardownSession() got unexpected error: %v", err)
			}
			if third.SessionId == first.SessionId {
				t.Errorf("EstablishSession() after TeardownSession() returned the session %s that was torn down", first.SessionId)
			}
			d.checkSessions(t, third)
		})
	}
}

// TestEstablishSession_KeptReplyListsOnlyRunningConduits covers a client that
// asks for its session again while one conduit of the session does not run:
// first while the conduit closes after it lost its connection, then while the
// session reconnects it. The session is alive and is kept. The reply lists
// the conduits that run at that moment, so it has fewer conduits than the
// session, and it has the new conduit once the session has reconnected.
func TestEstablishSession_KeptReplyListsOnlyRunningConduits(t *testing.T) {
	d := newSessionTestDialer(t, true)
	req := reverseSessionRequest(2)
	first, err := d.EstablishSession(t.Context(), req)
	if err != nil {
		t.Fatalf("first EstablishSession() got unexpected error: %v", err)
	}
	lostID, runningID := conduitIDs(first)[0], conduitIDs(first)[1]
	lost, err := d.Manager.Conduit(lostID)
	if err != nil {
		t.Fatalf("Manager.Conduit(%s) got unexpected error: %v", lostID, err)
	}
	// The conduit is held in the middle of closing, where it is CLOSING and
	// still in the conduit manager.
	closing, release := make(chan struct{}), make(chan struct{})
	var releaseOnce sync.Once
	releaseConduit := func() { releaseOnce.Do(func() { close(release) }) }
	t.Cleanup(releaseConduit)
	lost.AtEntryClose(func() {
		close(closing)
		<-release
	})
	// again sends the request once more, and returns the conduits of the
	// reply. The reply must be for the session of the first request.
	again := func(when string) []string {
		t.Helper()
		resp, err := d.EstablishSession(t.Context(), proto.Clone(req).(*dconpb.EstablishSessionRequest))
		if err != nil {
			t.Fatalf("EstablishSession() with the same request %s got unexpected error: %v", when, err)
		}
		if resp.SessionId != first.SessionId {
			t.Fatalf("EstablishSession() with the same request %s returned the session %s, want the session %s of the first request", when, resp.SessionId, first.SessionId)
		}
		return conduitIDs(resp)
	}

	// The session cannot reconnect until the test lets it.
	d.fail.Store(true)
	lost.ConnectionLost(errors.New("connection lost in the test"))
	waitClosed(t, closing, "the conduit beginning to close")
	if got, want := again("while a conduit closes"), []string{runningID}; !slices.Equal(got, want) {
		t.Errorf("EstablishSession() with the same request while a conduit closes returned the conduits %v, want only the running conduit %v", got, want)
	}

	releaseConduit()
	waitClosed(t, lost.Done(), "the removal of the conduit")
	if got, want := again("while the session reconnects a conduit"), []string{runningID}; !slices.Equal(got, want) {
		t.Errorf("EstablishSession() with the same request while the session reconnects a conduit returned the conduits %v, want only the running conduit %v", got, want)
	}

	d.fail.Store(false)
	var got []string
	for deadline := time.Now().Add(5 * time.Second); time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
		if got = again("after the session reconnected"); len(got) == 2 {
			break
		}
	}
	if len(got) != 2 || !slices.Contains(got, runningID) || slices.Contains(got, lostID) {
		t.Errorf("EstablishSession() with the same request returned the conduits %v 5s after the session could reconnect, want %s and the new conduit in place of %s", got, runningID, lostID)
	}
}

// TestEstablishSession_OtherValueReplacesSession covers a server that asks
// for its session with another value, as a lab server does that restarts on
// another port. The key gets the new session, and the old one is closed
// first, so that its conduits, which lead to the old destination, are gone
// before the new ones come up. The old conduits are not reconnected, and the
// old session ID no longer names a session.
func TestEstablishSession_OtherValueReplacesSession(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		name     string
		change   func(*dconpb.EstablishSessionRequest)
		conduits int
	}{
		{
			name:     "other_destination",
			change:   func(r *dconpb.EstablishSessionRequest) { r.EstablishConduitRequest.DestinationEndpoint = "127.0.0.1:2" },
			conduits: 2,
		},
		{
			name:     "other_conduit_count",
			change:   func(r *dconpb.EstablishSessionRequest) { r.ReverseConduitCount = 1 },
			conduits: 1,
		},
	} {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			d := newSessionTestDialer(t, true)
			first, err := d.EstablishSession(t.Context(), reverseSessionRequest(2))
			if err != nil {
				t.Fatalf("first EstablishSession() got unexpected error: %v", err)
			}
			// oldAtHandOver counts the conduits of the first session that
			// are still there when a conduit of the second is handed over.
			var oldAtHandOver atomic.Int32
			d.beforeHandOver = func(string) {
				for _, id := range conduitIDs(first) {
					if _, err := d.Manager.Conduit(id); err == nil {
						oldAtHandOver.Add(1)
					}
				}
			}

			req := reverseSessionRequest(2)
			tc.change(req)
			second, err := d.EstablishSession(t.Context(), req)
			if err != nil {
				t.Fatalf("second EstablishSession() got unexpected error: %v", err)
			}

			if second.SessionId == first.SessionId {
				t.Errorf("second EstablishSession() with another value returned the session %s of the first request, want a new session", first.SessionId)
			}
			if got := oldAtHandOver.Load(); got != 0 {
				t.Errorf("%d conduit(s) of the replaced session were still there when a new conduit was handed over, want the old session closed first", got)
			}
			d.checkSessions(t, second)
			for _, id := range conduitIDs(first) {
				if _, err := d.Manager.Conduit(id); err == nil {
					t.Errorf("conduit %s of the replaced session is still in the manager", id)
				}
			}
			// A late teardown with the old ID does not touch the new session.
			if _, err := d.TeardownSession(t.Context(), &dconpb.TeardownSessionRequest{SessionId: first.SessionId}); status.Code(err) != codes.NotFound {
				t.Errorf("TeardownSession() of the replaced session = %v, want NotFound", err)
			}
			d.checkSessions(t, second)
			// The closed conduits are not reconnected.
			time.Sleep(300 * time.Millisecond)
			if got, want := d.dials.Load(), int32(2+tc.conduits); got != want {
				t.Errorf("the dialer made %d connection attempts, want %d: the replaced session must not reconnect", got, want)
			}
		})
	}
}

// TestEstablishSession_KeepsSessionsOfOtherReverseServers covers reverse
// sessions that only one of server name and instance ID tells apart. They
// belong to different servers and are both kept.
func TestEstablishSession_KeepsSessionsOfOtherReverseServers(t *testing.T) {
	for _, tc := range []struct {
		name   string
		change func(*dconpb.EstablishConduitRequest)
	}{
		{name: "other_instance", change: func(r *dconpb.EstablishConduitRequest) { r.InstanceId = "other" }},
		{name: "other_server_name", change: func(r *dconpb.EstablishConduitRequest) { r.ServerName = "other" }},
	} {
		t.Run(tc.name, func(t *testing.T) {
			d := newSessionTestDialer(t, true)
			first, err := d.EstablishSession(t.Context(), reverseSessionRequest(2))
			if err != nil {
				t.Fatalf("first EstablishSession() got unexpected error: %v", err)
			}
			req := reverseSessionRequest(1)
			tc.change(req.EstablishConduitRequest)
			second, err := d.EstablishSession(t.Context(), req)
			if err != nil {
				t.Fatalf("second EstablishSession() got unexpected error: %v", err)
			}
			d.checkSessions(t, first, second)
		})
	}
}

// TestEstablishSession_ReplacesEarlierForwardSessionOfSamePort covers a
// forward session for an entry port that already has one, here with another
// destination. Like a reverse session it replaces the earlier session of its
// key, which is its entry port: the port must lead to the new destination,
// and the earlier conduit must be closed and not reconnected.
func TestEstablishSession_ReplacesEarlierForwardSessionOfSamePort(t *testing.T) {
	t.Parallel()
	d := newSessionTestDialer(t, false)
	entryPort := freeTCPPort(t)
	first, err := d.EstablishSession(t.Context(), forwardSessionRequest(entryPort))
	if err != nil {
		t.Fatalf("first EstablishSession() got unexpected error: %v", err)
	}
	req := forwardSessionRequest(entryPort)
	req.EstablishConduitRequest.DestinationEndpoint = "127.0.0.1:2"
	second, err := d.EstablishSession(t.Context(), req)
	if err != nil {
		t.Fatalf("second EstablishSession() got unexpected error: %v", err)
	}

	d.checkSessions(t, second)
	for _, id := range conduitIDs(first) {
		if _, err := d.Manager.Conduit(id); err == nil {
			t.Errorf("conduit %s of the replaced session is still in the manager", id)
		}
	}
	if sess, err := d.Sessions.Session(second.SessionId); err != nil {
		t.Errorf("Sessions.Session() of the new session got unexpected error: %v", err)
	} else if got := sess.Meta.GetEstablishConduitRequest().GetDestinationEndpoint(); got != "127.0.0.1:2" {
		t.Errorf("the session of port %d leads to %q, want %q", entryPort, got, "127.0.0.1:2")
	}
	if err := d.CheckSessions(); err != nil {
		t.Errorf("CheckSessions() got unexpected error: %v", err)
	}
	conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", entryPort), time.Second)
	if err != nil {
		t.Errorf("the entry port does not accept a connection after the replacement: %v", err)
	} else {
		conn.Close()
	}
	// The closed conduit is not reconnected.
	time.Sleep(300 * time.Millisecond)
	if got := d.dials.Load(); got != 2 {
		t.Errorf("the dialer made %d connection attempts, want 2: the replaced session must not reconnect", got)
	}
}

// TestEstablishSession_KeepsForwardSessionsOfOtherPorts covers the forward
// sessions of the -L flags of the dialer binary: same instance ID, no server
// name, each its own entry port. They have different keys and are all kept.
func TestEstablishSession_KeepsForwardSessionsOfOtherPorts(t *testing.T) {
	d := newSessionTestDialer(t, false)
	var resps []*dconpb.EstablishSessionResponse
	for i := 0; i < 4; i++ {
		req := forwardSessionRequest(freeTCPPort(t))
		req.EstablishConduitRequest.InstanceId = "test-host"
		resp, err := d.EstablishSession(t.Context(), req)
		if err != nil {
			t.Fatalf("EstablishSession() got unexpected error: %v", err)
		}
		resps = append(resps, resp)
	}
	d.checkSessions(t, resps...)
	if err := d.CheckSessions(); err != nil {
		t.Errorf("CheckSessions() got unexpected error: %v", err)
	}
}

// TestEstablishSession_FailedReplacementLeavesNoSession covers a request
// with another value that replaces a session and then fails, here because
// the acceptor cannot be reached. The old session is closed before the new
// one is established, so the key is left without a session, and a forward
// port is closed. The next request finds the key free.
func TestEstablishSession_FailedReplacementLeavesNoSession(t *testing.T) {
	for _, tc := range []struct {
		name        string
		pushLocator bool
		request     func(t *testing.T) *dconpb.EstablishSessionRequest
		// forward is set for a forward session, whose entry port must be
		// free again.
		forward bool
	}{
		{
			name:        "reverse",
			pushLocator: true,
			request:     func(*testing.T) *dconpb.EstablishSessionRequest { return reverseSessionRequest(2) },
		},
		{
			name:    "forward",
			request: func(t *testing.T) *dconpb.EstablishSessionRequest { return forwardSessionRequest(freeTCPPort(t)) },
			forward: true,
		},
	} {
		t.Run(tc.name, func(t *testing.T) {
			d := newSessionTestDialer(t, tc.pushLocator)
			req := tc.request(t)
			if _, err := d.EstablishSession(t.Context(), req); err != nil {
				t.Fatalf("first EstablishSession() got unexpected error: %v", err)
			}

			other := proto.Clone(req).(*dconpb.EstablishSessionRequest)
			other.EstablishConduitRequest.DestinationEndpoint = "127.0.0.1:2"
			d.fail.Store(true)
			if _, err := d.EstablishSession(t.Context(), other); err == nil {
				t.Fatalf("second EstablishSession() succeeded although the acceptor cannot be reached")
			}

			d.checkSessions(t)
			if tc.forward {
				lis, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", req.EstablishConduitRequest.EntryPort))
				if err != nil {
					t.Errorf("the entry port is still held after both sessions are gone: %v", err)
				} else {
					lis.Close()
				}
			}

			d.fail.Store(false)
			third, err := d.EstablishSession(t.Context(), other)
			if err != nil {
				t.Fatalf("EstablishSession() for the key that was left free got unexpected error: %v", err)
			}
			d.checkSessions(t, third)
		})
	}
}

// TestEstablishSession_KeyBeingEstablishedRejectsOtherRequests covers two
// requests for one key that overlap: the first is still establishing its
// conduits when the second arrives. The first request owns the key. The
// second has lost the race and fails at once with ABORTED, whatever it asks
// for, and connects nothing.
func TestEstablishSession_KeyBeingEstablishedRejectsOtherRequests(t *testing.T) {
	d := newSessionTestDialer(t, true)
	// The first conduit to be handed over, that of the first request, waits
	// until the other requests are done.
	var handOvers atomic.Int32
	held, release := make(chan struct{}), make(chan struct{})
	var releaseOnce sync.Once
	releaseFirst := func() { releaseOnce.Do(func() { close(release) }) }
	t.Cleanup(releaseFirst)
	d.beforeHandOver = func(string) {
		if handOvers.Add(1) == 1 {
			close(held)
			<-release
		}
	}
	type result struct {
		resp *dconpb.EstablishSessionResponse
		err  error
	}
	first := make(chan result, 1)
	go func() {
		resp, err := d.EstablishSession(t.Context(), reverseSessionRequest(1))
		first <- result{resp, err}
	}()
	waitClosed(t, held, "the hand-over of the conduit of the first request")

	otherValue := reverseSessionRequest(1)
	otherValue.EstablishConduitRequest.DestinationEndpoint = "127.0.0.1:2"
	for _, tc := range []struct {
		name string
		req  *dconpb.EstablishSessionRequest
	}{
		{name: "the same value", req: reverseSessionRequest(1)},
		{name: "another value", req: otherValue},
	} {
		if _, err := d.EstablishSession(t.Context(), tc.req); status.Code(err) != codes.Aborted {
			t.Errorf("EstablishSession() with %s for a key that is being established = %v, want Aborted", tc.name, err)
		}
	}
	if got := d.dials.Load(); got != 1 {
		t.Errorf("the dialer made %d connection attempts, want 1: a rejected request connects nothing", got)
	}

	releaseFirst()
	select {
	case r := <-first:
		if r.err != nil {
			t.Fatalf("first EstablishSession() got unexpected error: %v", r.err)
		}
		d.checkSessions(t, r.resp)
	case <-time.After(5 * time.Second):
		t.Fatalf("first EstablishSession() did not return within 5s after its conduit was handed over")
	}
}

// TestEstablishSession_DeadSessionIsReplaced covers a session that has lost
// a conduit for good, here because it has no auto_reconnect and its
// connection was lost. A request with the same value must not get the dead
// session back: the key gets a new session, and the dead one is removed.
func TestEstablishSession_DeadSessionIsReplaced(t *testing.T) {
	d := newSessionTestDialer(t, true)
	req := reverseSessionRequest(1)
	req.AutoReconnect = false
	first, err := d.EstablishSession(t.Context(), req)
	if err != nil {
		t.Fatalf("first EstablishSession() got unexpected error: %v", err)
	}
	sess, err := d.Sessions.Session(first.SessionId)
	if err != nil {
		t.Fatalf("Sessions.Session() got unexpected error: %v", err)
	}
	if !sess.Alive() {
		t.Fatalf("the session is not alive right after it was established")
	}

	// The acceptor can only lose a connection that it has accepted.
	for deadline := time.Now().Add(5 * time.Second); d.acc.openConns() == 0 && time.Now().Before(deadline); time.Sleep(time.Millisecond) {
	}
	d.acc.loseAll()
	for deadline := time.Now().Add(5 * time.Second); sess.Alive() && time.Now().Before(deadline); time.Sleep(time.Millisecond) {
	}
	if sess.Alive() {
		t.Fatalf("the session is still alive 5s after it lost its only conduit without auto_reconnect")
	}

	second, err := d.EstablishSession(t.Context(), proto.Clone(req).(*dconpb.EstablishSessionRequest))
	if err != nil {
		t.Fatalf("second EstablishSession() got unexpected error: %v", err)
	}
	if second.SessionId == first.SessionId {
		t.Errorf("second EstablishSession() returned the dead session %s, want a new session", first.SessionId)
	}
	d.checkSessions(t, second)
	if _, err := d.TeardownSession(t.Context(), &dconpb.TeardownSessionRequest{SessionId: first.SessionId}); status.Code(err) != codes.NotFound {
		t.Errorf("TeardownSession() of the dead session that was replaced = %v, want NotFound", err)
	}
}

// TestEstablishSession_NoAutoReconnectSessionIsDeadWhenConduitBeginsToClose
// covers a session without auto_reconnect whose conduit has lost its
// connection and is still closing. Closing can take seconds, and nothing
// brings the conduit back, so the session must be dead from the moment the
// conduit begins to close: a request for the key in between must not get
// this session back.
func TestEstablishSession_NoAutoReconnectSessionIsDeadWhenConduitBeginsToClose(t *testing.T) {
	d := newSessionTestDialer(t, true)
	// The conduit of the first session is held in the middle of closing:
	// in the step that closes its entry point, right after its session was
	// told, and before it is removed.
	closing, release := make(chan struct{}), make(chan struct{})
	var releaseOnce, holdOnce sync.Once
	releaseConduit := func() { releaseOnce.Do(func() { close(release) }) }
	t.Cleanup(releaseConduit)
	d.beforeHandOver = func(id string) {
		holdOnce.Do(func() {
			c, err := d.Manager.Conduit(id)
			if err != nil {
				t.Errorf("Manager.Conduit(%s) got unexpected error: %v", id, err)
				return
			}
			c.AtEntryClose(func() {
				close(closing)
				<-release
			})
		})
	}
	req := reverseSessionRequest(1)
	req.AutoReconnect = false
	first, err := d.EstablishSession(t.Context(), req)
	if err != nil {
		t.Fatalf("first EstablishSession() got unexpected error: %v", err)
	}
	sess, err := d.Sessions.Session(first.SessionId)
	if err != nil {
		t.Fatalf("Sessions.Session() got unexpected error: %v", err)
	}
	con, err := d.Manager.Conduit(conduitIDs(first)[0])
	if err != nil {
		t.Fatalf("Manager.Conduit() got unexpected error: %v", err)
	}

	con.ConnectionLost(errors.New("connection lost in the test"))
	waitClosed(t, closing, "the conduit beginning to close")

	select {
	case <-con.Done():
		t.Fatalf("the conduit is CLOSED, want it held while it closes")
	default:
	}
	if sess.Alive() {
		t.Errorf("the session is alive while its only conduit is closing and it has no auto_reconnect, want it dead")
	}

	releaseConduit()
	second, err := d.EstablishSession(t.Context(), proto.Clone(req).(*dconpb.EstablishSessionRequest))
	if err != nil {
		t.Fatalf("second EstablishSession() got unexpected error: %v", err)
	}
	if second.SessionId == first.SessionId {
		t.Errorf("second EstablishSession() returned the dead session %s, want a new session", first.SessionId)
	}
	d.checkSessions(t, second)
}

// TestEstablishSession_ConduitLostForGoodWhileEstablishingFails covers a
// session of two conduits without auto_reconnect, whose first conduit is lost
// after the session took it and before the second one is up. No attempt to
// connect has failed, but the session lacks a conduit that nothing brings
// back. The request must fail and leave no session, as it does when an
// attempt fails.
//
// In version 0.3.0 the caller got the session, with the ID of the conduit
// that was gone.
func TestEstablishSession_ConduitLostForGoodWhileEstablishingFails(t *testing.T) {
	d := newSessionTestDialer(t, true)
	// The second conduit to be handed over waits until the session has the
	// first one, and that one is lost and closed.
	var handOvers atomic.Int32
	d.beforeHandOver = func(string) {
		if handOvers.Add(1) != 2 {
			return
		}
		var taken []string
		for deadline := time.Now().Add(5 * time.Second); time.Now().Before(deadline); time.Sleep(time.Millisecond) {
			if sessions := d.Sessions.Sessions(); len(sessions) == 1 {
				if taken = sessions[0].Conduits(); len(taken) == 1 {
					break
				}
			}
		}
		if len(taken) != 1 {
			t.Errorf("the session has the conduits %v 5s after the first hand-over, want one", taken)
			return
		}
		con, err := d.Manager.Conduit(taken[0])
		if err != nil {
			t.Errorf("Manager.Conduit(%s) got unexpected error: %v", taken[0], err)
			return
		}
		con.ConnectionLost(errors.New("connection lost in the test"))
		<-con.Done()
	}
	req := reverseSessionRequest(2)
	req.AutoReconnect = false

	if resp, err := d.EstablishSession(t.Context(), req); status.Code(err) != codes.Unavailable {
		t.Errorf("EstablishSession() that lost a conduit for good while it was being established = (%v, %v), want Unavailable", resp, err)
	}
	d.checkSessions(t)

	// The key is free.
	resp, err := d.EstablishSession(t.Context(), proto.Clone(req).(*dconpb.EstablishSessionRequest))
	if err != nil {
		t.Fatalf("EstablishSession() for the key that was left free got unexpected error: %v", err)
	}
	d.checkSessions(t, resp)
}

// TestEstablishSession_DialerShuttingDownGivesNoSession covers a request
// that arrives while the dialer shuts down: its context has ended, its
// conduits are being closed, and its gRPC server still takes requests. The
// session of the key is not marked lost, because a dialer that shuts down
// does not reconnect, but it is going away with the dialer. The caller must
// get an error, and not that session with OK: nothing would tell it later
// that the session is gone.
func TestEstablishSession_DialerShuttingDownGivesNoSession(t *testing.T) {
	d := newSessionTestDialer(t, true)
	req := reverseSessionRequest(2)
	if _, err := d.EstablishSession(t.Context(), req); err != nil {
		t.Fatalf("first EstablishSession() got unexpected error: %v", err)
	}

	d.stop()

	resp, err := d.EstablishSession(t.Context(), proto.Clone(req).(*dconpb.EstablishSessionRequest))
	if status.Code(err) != codes.Unavailable {
		t.Errorf("EstablishSession() with the same request on a dialer that shuts down = (%v, %v), want Unavailable", resp, err)
	}
	if got := d.dials.Load(); got != 2 {
		t.Errorf("the dialer made %d connection attempts, want 2: a dialer that shuts down connects nothing", got)
	}
}

// TestEstablishSession_RequestWithoutConduitTypeIsRejected covers a request
// whose conduit request has no type. The type decides the key of a session,
// so the request is refused before it gets a key, and connects nothing.
//
// Such a request could not get a session before either: the dialer treats it
// as reverse and the acceptor as forward.
func TestEstablishSession_RequestWithoutConduitTypeIsRejected(t *testing.T) {
	d := newSessionTestDialer(t, true)
	req := reverseSessionRequest(1)
	req.EstablishConduitRequest.Type = dconpb.EstablishConduitRequest_CONDUIT_TYPE_UNSPECIFIED

	if resp, err := d.EstablishSession(t.Context(), req); status.Code(err) != codes.InvalidArgument {
		t.Errorf("EstablishSession() without a conduit type = (%v, %v), want InvalidArgument", resp, err)
	}
	if got := d.dials.Load(); got != 0 {
		t.Errorf("the dialer made %d connection attempts, want 0", got)
	}
	d.checkSessions(t)
}

// TestSessionReconnect_ConnectionLostBeforeHandOver covers a new conduit of a
// session whose connection is lost after the conduit has been established and
// before it is handed to the session. The attempt must count as failed, and
// the session must try again and get a conduit that works.
//
// In version 0.2.0 and older the session recorded the ID of the conduit that
// was already gone. Nobody had been told of its end, so nothing replaced it,
// and the port stayed dead until the dialer was restarted.
func TestSessionReconnect_ConnectionLostBeforeHandOver(t *testing.T) {
	acc := startTestAcceptor(t)
	// loseNext makes the next conduit that is about to be handed over lose
	// its connection first.
	var loseNext atomic.Bool
	lost := make(chan error, 1)
	// dialed counts the connections that the dialer has opened.
	var dialed atomic.Int32
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		dial := rsocket.TCPClient().SetAddr(acc.addr).Build()
		return func(ctx context.Context) (*rsockettransport.Transport, error) {
			tp, err := dial(ctx)
			if err == nil {
				dialed.Add(1)
			}
			return tp, err
		}, nil
	}, RetryPolicy{Strategy: &ConstantBackoff{Interval: time.Millisecond}}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	s.beforeHandOver = func(id string) {
		if !loseNext.Swap(false) {
			return
		}
		con, err := s.Manager.Conduit(id)
		if err != nil {
			lost <- fmt.Errorf("the conduit to be handed over is not in the manager: %v", err)
			return
		}
		// The acceptor can only lose a connection that it has accepted, so
		// wait until it has accepted every connection that the dialer has
		// opened. This one need not be the second: an attempt before it
		// may have failed after it had connected.
		for deadline := time.Now().Add(5 * time.Second); acc.accepted.Load() < dialed.Load() && time.Now().Before(deadline); time.Sleep(time.Millisecond) {
		}
		acc.loseAll()
		select {
		case <-con.Done():
			lost <- nil
		case <-time.After(5 * time.Second):
			lost <- errors.New("the conduit is still open 5s after its connection was lost")
		}
	}
	entryPort := freeTCPPort(t)
	if _, err := s.EstablishSession(t.Context(), forwardSessionRequest(entryPort)); err != nil {
		t.Fatalf("EstablishSession() got unexpected error: %v", err)
	}

	// The connection is lost, and so is the first one that replaces it.
	for deadline := time.Now().Add(5 * time.Second); acc.openConns() == 0 && time.Now().Before(deadline); time.Sleep(time.Millisecond) {
	}
	loseNext.Store(true)
	acc.loseAll()
	select {
	case err := <-lost:
		if err != nil {
			t.Fatal(err)
		}
	case <-time.After(10 * time.Second):
		t.Fatalf("the session did not establish a new conduit within 10s after its connection was lost")
	}

	const limit = 10 * time.Second
	working := func() error {
		if err := s.CheckSessions(); err != nil {
			return err
		}
		conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", entryPort), time.Second)
		if err != nil {
			return fmt.Errorf("entry port: %v", err)
		}
		return conn.Close()
	}
	for deadline := time.Now().Add(limit); time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
		if working() == nil {
			return
		}
	}
	t.Errorf("%v after a new conduit lost its connection before it was handed to its session, the session has no working conduit: %v", limit, working())
}

// TestWatchHealth_ReportsForwardPortWithoutConduit checks that the periodic
// health check is the one that covers the forward ports.
func TestWatchHealth_ReportsForwardPortWithoutConduit(t *testing.T) {
	acc := startTestAcceptor(t)
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return rsocket.TCPClient().SetAddr(acc.addr).Build(), nil
	}, RetryPolicy{}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	ctx, cancel := context.WithCancel(t.Context())
	reports, returned := make(chan error, 256), make(chan struct{})
	go func() {
		defer close(returned)
		s.WatchHealth(ctx, 20*time.Millisecond, func(err error) {
			select {
			case reports <- err:
			default:
			}
		})
	}()
	// nextReport returns the first report for which want holds.
	nextReport := func(what string, want func(error) bool) {
		t.Helper()
		timeout := time.After(10 * time.Second)
		for {
			select {
			case err := <-reports:
				if want(err) {
					return
				}
			case <-timeout:
				t.Fatalf("WatchHealth() did not report %s within 10s", what)
			}
		}
	}
	nextReport("a dialer that serves", func(err error) bool { return err == nil })

	forward := forwardSessionRequest(8006)
	forward.AutoReconnect = false
	if got, _ := s.Sessions.Claim(session.New(t.Context(), "forward", forward, []string{"gone"})); got != session.Created {
		t.Fatalf("Sessions.Claim() = %v, want Created", got)
	}

	nextReport("the forward port 8006 without conduit", func(err error) bool {
		return err != nil && strings.Contains(err.Error(), "8006")
	})
	cancel()
	waitClosed(t, returned, "the return of WatchHealth() after its context ended")
}

// TestConduit_SilentConnectionClosedWhileClientDoesNotRead covers a
// connection that dies while a stream is downloading to a client that does not
// read: the writer goroutine is blocked in its write to the client and the
// inbox holds the unread bytes. The dialer must still close the conduit when
// its keep-alive lifetime has run out, so that its session can replace it.
func TestConduit_SilentConnectionClosedWhileClientDoesNotRead(t *testing.T) {
	const (
		lifetime = 1200 * time.Millisecond
		limit    = 30 * time.Second
	)
	logs := captureLogs(t)
	acc := startTestAcceptor(t)
	relay := nettest.StartRelay(t, acc.addr)
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return dcontransport.CreateClientTransport(dcontransport.ClientConfig{
			Target:        relay.Addr,
			TransportType: dcontransport.TCP,
		})
	}, RetryPolicy{}, lifetime/12)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	s.keepAliveLifetime = lifetime
	entryPort := freeTCPPort(t)
	resp, err := s.EstablishConduit(t.Context(), &dconpb.EstablishConduitRequest{
		Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
		EntryPort:           int32(entryPort),
		DestinationEndpoint: "127.0.0.1:1",
	})
	if err != nil {
		t.Fatalf("EstablishConduit() got unexpected error: %v", err)
	}
	// A client that sends a request and never reads the answer. The
	// acceptor answers every stream with more than the client's buffers take.
	client, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", entryPort), 5*time.Second)
	if err != nil {
		t.Fatalf("net.DialTimeout() to the entry port got unexpected error: %v", err)
	}
	defer client.Close()
	if _, err := client.Write([]byte("go")); err != nil {
		t.Fatalf("client.Write() got unexpected error: %v", err)
	}
	for deadline := time.Now().Add(20 * time.Second); acc.answered.Load() == 0 && time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
	}
	if acc.answered.Load() == 0 {
		t.Fatalf("the answer did not leave the acceptor within 20s")
	}
	// Let what is on its way arrive: the dialer's writer is then blocked in
	// its write to the client while the inbox holds the remaining data.
	time.Sleep(300 * time.Millisecond)
	open := func() bool {
		_, err := s.Manager.Conduit(resp.ConduitId)
		return err == nil
	}
	if !open() {
		t.Fatalf("dialer has no conduit %q during the download", resp.ConduitId)
	}

	relay.Silence()
	start := time.Now()
	for open() && time.Since(start) < limit {
		time.Sleep(10 * time.Millisecond)
	}
	if open() {
		t.Errorf("dialer still has the conduit %v after its connection went silent during a download to a client that does not read, want it closed after the lifetime of %v", limit, lifetime)
	} else {
		t.Logf("dialer closed the conduit %v after the last frame (lifetime %v)", time.Since(start).Round(10*time.Millisecond), lifetime)
	}
	// The conduit closed as one whose connection is lost (either watchedConn's
	// keep-alive lifetime or rsocket-go's deadline closed the silent socket).
	if got := logs.String(); !strings.Contains(got, "Conduit underlying socket closed") {
		t.Errorf("log does not say that the connection was lost (got logs:\n%s)", got)
	}
}

// preAddTimeoutConn is a transport.Conn whose SETUP write waits until
// watchedConn closes the connection on keep-alive timeout, so onDead fires
// before Manager.Add runs. Read stays open until releaseRead closes so
// rsocket-go's OnClose cannot win the first ConnectionLost call ahead of
// onDead.
type preAddTimeoutConn struct {
	closedOnce  sync.Once
	closed      chan struct{}
	releaseRead chan struct{}
	wrotePush   atomic.Bool
}

func (c *preAddTimeoutConn) Close() error {
	c.closedOnce.Do(func() { close(c.closed) })
	return nil
}
func (c *preAddTimeoutConn) SetDeadline(time.Time) error     { return nil }
func (c *preAddTimeoutConn) SetCounter(*core.TrafficCounter) {}
func (c *preAddTimeoutConn) Read() (core.BufferedFrame, error) {
	<-c.releaseRead
	return nil, io.EOF
}
func (c *preAddTimeoutConn) Write(f core.WriteableFrame) error {
	switch f.Header().Type() {
	case core.FrameTypeSetup:
		<-c.closed
	case core.FrameTypeMetadataPush:
		c.wrotePush.Store(true)
	}
	return nil
}
func (c *preAddTimeoutConn) Flush() error { return nil }

// TestEstablishConduit_LifetimeExpiresBeforeAdd covers the case where the
// keep-alive lifetime runs out before Manager.Add returns: onDead waits for
// the conduit and still closes it as one whose connection was lost, logging
// the lost connection and sending no CLOSE signal on a reverse conduit.
func TestEstablishConduit_LifetimeExpiresBeforeAdd(t *testing.T) {
	logs := captureLogs(t)
	conn := &preAddTimeoutConn{
		closed:      make(chan struct{}),
		releaseRead: make(chan struct{}),
	}
	var releaseOnce sync.Once
	releaseRead := func() { releaseOnce.Do(func() { close(conn.releaseRead) }) }
	defer releaseRead()

	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return func(context.Context) (*rsockettransport.Transport, error) {
			return rsockettransport.NewTransport(conn), nil
		}, nil
	}, RetryPolicy{}, 20*time.Millisecond)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	s.keepAliveLifetime = 60 * time.Millisecond

	// Unblock Read once onDead has reported the lost connection, so step 6's
	// wait for rsocket-go's OnClose finishes immediately.
	stopWatch := make(chan struct{})
	defer close(stopWatch)
	go func() {
		ticker := time.NewTicker(5 * time.Millisecond)
		defer ticker.Stop()
		for {
			select {
			case <-stopWatch:
				return
			case <-ticker.C:
				if strings.Contains(logs.String(), "Conduit underlying socket closed") {
					releaseRead()
					return
				}
			}
		}
	}()

	ctx, cancel := context.WithTimeout(t.Context(), 10*time.Second)
	defer cancel()
	_, err = s.EstablishConduit(ctx, &dconpb.EstablishConduitRequest{
		Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_REVERSE,
		DestinationEndpoint: "127.0.0.1:1",
		ServerName:          "srv",
		InstanceId:          "inst",
		Protocol:            dconpb.EstablishConduitRequest_PROTOCOL_TCP,
	})
	if err == nil {
		t.Fatalf("EstablishConduit() succeeded after lifetime expired before Add, want Unavailable error")
	}
	if got := status.Code(err); got != codes.Unavailable {
		t.Errorf("EstablishConduit() status code = %v, want %v (err: %v)", got, codes.Unavailable, err)
	}
	if !strings.Contains(err.Error(), errKeepAliveLifetime.Error()) {
		t.Errorf("EstablishConduit() error = %q, want it to contain %q", err.Error(), errKeepAliveLifetime.Error())
	}
	if got := logs.String(); !strings.Contains(got, "Conduit underlying socket closed") {
		t.Errorf("log does not say that the connection was lost (got logs:\n%s)", got)
	}
	if conn.wrotePush.Load() {
		t.Errorf("reverse conduit sent a CLOSE METADATA_PUSH on a connection whose lifetime had already run out")
	}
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

// captureLogs sends the log output of the test to the returned buffer. A test
// that uses it must not run in parallel with others.
func captureLogs(t *testing.T) *logBuffer {
	t.Helper()
	logs := &logBuffer{}
	previous := slog.Default()
	slog.SetDefault(slog.New(slog.NewTextHandler(logs, nil)))
	t.Cleanup(func() { slog.SetDefault(previous) })
	return logs
}

// TestEstablishConduit_CallerGoneBeforeHandOverLeavesNoConduit covers a
// caller that gives up, by cancelling or by its deadline, while its conduit
// is being established. It never learns the ID of the conduit, so it can
// never tear it down: the dialer must not keep the conduit.
//
// Before, the conduit of such a caller stayed, with its entry port, until
// the dialer was restarted.
func TestEstablishConduit_CallerGoneBeforeHandOverLeavesNoConduit(t *testing.T) {
	acc := startTestAcceptor(t)
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return rsocket.TCPClient().SetAddr(acc.addr).Build(), nil
	}, RetryPolicy{Strategy: &ConstantBackoff{Interval: time.Millisecond}}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	// The caller goes away when its conduit is established and about to be
	// handed over.
	established := make(chan string, 1)
	s.beforeHandOver = func(id string) {
		established <- id
		cancel()
	}
	entryPort := freeTCPPort(t)
	req := forwardSessionRequest(entryPort).GetEstablishConduitRequest()

	resp, err := s.EstablishConduit(ctx, req)
	if err == nil {
		t.Fatalf("EstablishConduit() of a caller that has gone = %v, want an error", resp)
	}
	if got := status.Code(err); got != codes.Canceled {
		t.Errorf("EstablishConduit() of a caller that has gone: error code %v, want %v; error: %v", got, codes.Canceled, err)
	}
	var id string
	select {
	case id = <-established:
	default:
		t.Fatalf("EstablishConduit() failed before its conduit was established: %v", err)
	}
	if _, err := s.Manager.Conduit(id); err == nil {
		t.Errorf("the dialer still has the conduit of a caller that has gone")
	}
	lis, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", entryPort))
	if err != nil {
		t.Errorf("entry port %d is still in use after its caller has gone: %v", entryPort, err)
	} else {
		lis.Close()
	}
	for deadline := time.Now().Add(5 * time.Second); acc.openConns() != 0 && time.Now().Before(deadline); time.Sleep(10 * time.Millisecond) {
	}
	if got := acc.openConns(); got != 0 {
		t.Errorf("the acceptor still has %d open connection(s) 5s after the caller has gone, want none", got)
	}
}

// TestForwardConduit_EntryPortIsFreeWhenCloseReturns covers a forward conduit
// that closes right after it was established, as when its connection is lost
// at once. When Close has returned, the entry port must be free: the session
// opens the same port again at once for the conduit that replaces it.
//
// Before, the listening loop registered the close of the entry port on its
// own goroutine. A conduit that closed before that goroutine had run
// returned from Close with the port still bound, and the next conduit on the
// port failed once with "address already in use".
func TestForwardConduit_EntryPortIsFreeWhenCloseReturns(t *testing.T) {
	acc := startTestAcceptor(t)
	s, err := New(t.Context(), "test-host", "127.0.0.1", func() (rsockettransport.ClientTransporter, error) {
		return rsocket.TCPClient().SetAddr(acc.addr).Build(), nil
	}, RetryPolicy{Strategy: &ConstantBackoff{Interval: time.Millisecond}}, 0)
	if err != nil {
		t.Fatalf("New() got unexpected error: %v", err)
	}
	defer s.Manager.Shutdown()
	req := forwardSessionRequest(freeTCPPort(t)).GetEstablishConduitRequest()

	// Each conduit is closed as soon as its entry port is open, and the next
	// one opens the same port at once. The window is a few microseconds
	// wide, so the test goes through it many times.
	const attempts = 1000
	for i := range attempts {
		ctx, cancel := context.WithCancel(t.Context())
		// The caller gives up when the conduit is established, which closes
		// the conduit before EstablishConduit returns.
		s.beforeHandOver = func(string) { cancel() }
		_, err := s.EstablishConduit(ctx, req)
		cancel()
		if got := status.Code(err); got != codes.Canceled {
			t.Fatalf("attempt %d of %d: EstablishConduit() on the entry port of a conduit that has just closed: error %v, want code %v: the port must be free", i+1, attempts, err, codes.Canceled)
		}
	}
}
