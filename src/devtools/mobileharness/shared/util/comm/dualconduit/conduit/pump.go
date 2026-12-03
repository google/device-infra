package conduit

import (
	"context"
	"log/slog"
	"net"
	"time"

	"github.com/rsocket/rsocket-go/rx/flux"

	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/rxconn"
)

// StartListeningLoop manages the Requester role: accepts connections on the listener, and routes them to Responder.
func StartListeningLoop(c *Conduit, listen func() (net.Listener, error)) error {
	lis, err := listen()
	if err != nil {
		return err
	}

	defer lis.Close()
	// The listener closes in the step of closing that ends the context of
	// the conduit, not on a goroutine that runs some time later.
	c.AtEntryClose(func() { lis.Close() })

	for {
		conn, err := lis.Accept()
		if err != nil {
			// Stop loop if listening socket closed.
			select {
			case <-c.Context().Done():
				return nil
			default:
			}
			slog.ErrorContext(c.Context(), "StartListeningLoop Accept error", "error", err)
			continue
		}

		if !c.streamStarted() {
			resetConn(conn)
			return nil
		}
		go func() {
			defer c.streamFinished()
			handleIngressConnection(c, conn)
		}()
	}
}

func resetConn(conn net.Conn) {
	if lc, ok := conn.(interface{ SetLinger(sec int) error }); ok {
		_ = lc.SetLinger(0)
	}
	_ = conn.Close()
}

// streamOptions returns the options for the Conn of every stream of c.
func (c *Conduit) streamOptions() []rxconn.Option {
	opts := []rxconn.Option{
		rxconn.WithConduit(c.ID),
		rxconn.WithProtocol(c.protocol),
		rxconn.WithWindow(c.streamWindow),
		rxconn.WithGate(c.gate),
	}
	if c.streamMetrics != nil {
		opts = append(opts, rxconn.WithMetrics(c.streamMetrics))
	}
	return opts
}

func handleIngressConnection(c *Conduit, conn net.Conn) {
	streamCtx, cancel := context.WithCancel(c.Context())
	defer cancel()
	defer conn.Close()

	// The RSocket stream is created only when the client sends its first
	// bytes. When the conduit closes, its context ends the stream.
	rc := rxconn.Open(streamCtx, conn, c.rsocket.RequestChannel, c.streamOptions()...)
	rc.Wait()
}

// endedContext is a context that has ended.
var endedContext = func() context.Context {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	return ctx
}()

// destinationDialTimeout limits the dial of the destination of a stream.
//
// On a conduit of protocol 0 or 1 the dial runs on the goroutine on which
// rsocket-go hands the Responder the frames of all streams of the conduit, so
// that a stream sends only its first payload until its destination is
// connected. A dial that hangs holds up the other streams of the conduit for
// this long at most.
//
// On a conduit of protocol 2 the dial runs on a goroutine of its stream, and
// holds up only that stream.
const destinationDialTimeout = 10 * time.Second

// Protocol 0 and 1 support: dialDestination is used only by the synchronous
// dial path of AcceptStream. The dial ends when its time limit runs out or the
// conduit begins to close.
func (c *Conduit) dialDestination(address string) (net.Conn, error) {
	ctx, cancel := context.WithTimeout(c.Context(), c.dialTimeout)
	defer cancel()
	return c.dial(ctx, "tcp", address)
}

// AcceptStream handles an incoming RSocket channel, dials the target service, and bridges the streams.
// This implements the Responder Role.
func AcceptStream(c *Conduit, destEndpoint string, downstream flux.Flux) flux.Flux {
	if c.State() != StateActive {
		// A stream that arrives while its conduit is closing is not
		// answered and its destination is not dialled: the Requester ends
		// it when it closes its own side. Subscribing still requests, so a
		// REQUEST_N frame is sent.
		return rxconn.Refuse(endedContext, downstream, nil)
	}
	// Protocol 0 and 1 support: protocol 2 always uses acceptAndDial; everything
	// below this branch handles protocol 0 and 1 conduits by dialling on the
	// frame goroutine and calling rxconn.Accept.
	if c.protocol >= 2 {
		return acceptAndDial(c, destEndpoint, downstream)
	}
	// Protocol 0 and 1 support: the Requester takes the REQUEST_N of the
	// Responder as the sign that the destination is connected, so the Responder
	// subscribes, which requests, only when it is.
	conn, err := c.dialDestination(destEndpoint)
	if err != nil {
		slog.WarnContext(c.Context(), "Conduit AcceptStream: destination cannot be reached, refusing the stream", "id", c.ID, "backend", destEndpoint, "error", err)
		return refuseStream(c, downstream)
	}

	if !c.streamStarted() {
		// The conduit began to close during the dial. Its context may not
		// have ended yet, and the stream is not answered either way.
		resetConn(conn)
		return rxconn.Refuse(endedContext, downstream, nil)
	}
	streamCtx, cancel := context.WithCancel(c.Context())
	rc, upstream := rxconn.Accept(streamCtx, conn, downstream, c.streamOptions()...)
	go func() {
		defer c.streamFinished()
		rc.Wait()
		cancel()
		conn.Close()
	}()
	return upstream
}

// acceptAndDial handles an incoming RSocket channel on a conduit of protocol
// 2. The stream is counted and gets its Conn at once, and the Conn dials the
// destination on a goroutine of its own, so the dial holds up no other
// stream. The window of the stream, and not its REQUEST_N, holds the
// Requester back until the destination is connected: the Requester sends no
// data after its first payload until the Responder gives it a limit, which
// the Responder does when it has connected.
func acceptAndDial(c *Conduit, destEndpoint string, downstream flux.Flux) flux.Flux {
	if !c.streamStarted() {
		// The conduit began to close. The stream is not answered.
		return rxconn.Refuse(endedContext, downstream, nil)
	}
	streamCtx, cancel := context.WithCancel(c.Context())
	// ctx ends when the stream is closed, and so when the conduit closes.
	dial := func(ctx context.Context) (net.Conn, error) {
		dialCtx, cancel := context.WithTimeout(ctx, c.dialTimeout)
		defer cancel()
		conn, err := c.dial(dialCtx, "tcp", destEndpoint)
		// A dial that was given up because the stream closed says nothing
		// about the destination.
		if err != nil && ctx.Err() == nil {
			slog.WarnContext(c.Context(), "Conduit AcceptStream: destination cannot be reached, refusing the stream", "id", c.ID, "backend", destEndpoint, "error", err)
		}
		return conn, err
	}
	// The Conn owns the connection to the destination and closes it.
	rc, upstream := rxconn.AcceptDial(streamCtx, dial, downstream, c.streamOptions()...)
	go func() {
		defer c.streamFinished()
		rc.Wait()
		cancel()
	}()
	return upstream
}

// Protocol 0 and 1 support: refuseStream answers an incoming RSocket channel
// whose synchronous dial failed, with the RST marker. While the conduit is
// open, the stream is counted until the Requester has completed it. A stream
// whose conduit has begun to close is not answered.
func refuseStream(c *Conduit, downstream flux.Flux) flux.Flux {
	if !c.streamStarted() {
		return rxconn.Refuse(endedContext, downstream, nil)
	}
	return rxconn.Refuse(c.Context(), downstream, c.streamFinished)
}
