package rxconn

// This file holds every call into rsocket-go and reactor-go that needs a
// workaround, so that the rest of the package can use them as if they were
// safe.

import (
	"context"
	"fmt"
	"log/slog"
	"sync/atomic"
	"time"

	"github.com/rsocket/rsocket-go/payload"
	"github.com/rsocket/rsocket-go/rx/flux"
	"github.com/rsocket/rsocket-go/rx"
)

// inboundHandler receives the events of an inbound Flux.
type inboundHandler struct {
	// onRequested is called when the request for inbound payloads has been
	// written to the connection. It may be nil.
	onRequested func()
	onNext      func(payload.Payload)
	onComplete  func()
	onError     func(error)
}

// safeSubscribe subscribes h to incoming and requests all its payloads.
//
// The subscription does not get the context of the stream: if that context
// has ended when reactor-go starts the subscription, reactor-go cancels it,
// rsocket-go sends a CANCEL frame, and the rsocket-go of a Requester panics
// on that frame.
//
// It requests once, with the unlimited count: reactor-go adds every request
// to a 32-bit counter, and a second one overflows it.
//
// rsocket-go panics in Subscribe when its connection has closed. That is
// reported to h.onError like any other failure of the Flux.
func safeSubscribe(ctx context.Context, incoming flux.Flux, h inboundHandler) {
	defer func() {
		if r := recover(); r != nil {
			slog.WarnContext(ctx, "rxconn: subscribing to the inbound Flux panicked", "panic", r)
			h.onError(fmt.Errorf("subscribe panic: %v", r))
		}
	}()
	incoming.Subscribe(context.Background(),
		rx.OnSubscribe(func(_ context.Context, su rx.Subscription) {
			// Request returns when rsocket-go has written the REQUEST_N frame.
			su.Request(rx.RequestMax)
			if h.onRequested != nil {
				h.onRequested()
			}
		}),
		rx.OnNext(func(p payload.Payload) error {
			h.onNext(p)
			// An error returned here would be passed to OnError, where it
			// would look like a failure of the remote side.
			return nil
		}),
		rx.OnComplete(h.onComplete),
		rx.OnError(h.onError),
	)
}

const (
	// redeliverFirstWait and redeliverMaxWait are the first and the longest
	// pause between two looks at a payload that reactor-go has not
	// delivered. The pause doubles each time.
	redeliverFirstWait = 20 * time.Microsecond
	redeliverMaxWait   = 50 * time.Millisecond
	// redeliverGiveUp is how long an outPipe looks at one such payload. A
	// payload that reactor-go only left behind is delivered at the first
	// look. One that is still there after this time waits for something
	// that a look cannot give it:
	//
	//   - another goroutine is delivering, and is held up inside rsocket-go,
	//     whose send queue is full;
	//   - the Flux has no request for the payload;
	//   - rsocket-go has cancelled the Flux, which then drops what it is
	//     given, and the stream has not been told yet.
	//
	// The sender cannot tell these apart, so it goes on, and checks the
	// next payload again.
	redeliverGiveUp = time.Second
)

// outPipe is the sending end of the outgoing Flux of a stream. One goroutine
// sends on it.
//
// It exists because reactor-go can leave a payload behind in the queue of
// its sink. Next and Request both end with the same step: if nobody is
// delivering, deliver what is queued. When a Next and a Request overlap,
// each can leave the delivering to the other. The payload then stays in the
// queue, with a request that covers it, until the next Next or Request. If
// none follows, the stream stalls, and a Complete would wait for good.
// rsocket-go calls Request on its own goroutine when a REQUEST_N frame
// arrives. On a Requester that is the moment at which the sender starts to
// send more than its first payload.
//
// So the pipe counts what reactor-go delivers, and Next checks the count. A
// payload that was not delivered gets another look: a request for zero
// payloads changes no count and makes reactor-go go through its queue again.
type outPipe struct {
	sink flux.Sink
	// su is the subscription of the Flux, used only for the request for
	// zero payloads. It is set before the pipe is handed out.
	su rx.Subscription
	// delivered counts the payloads that reactor-go has begun to pass on to
	// rsocket-go. The count goes up before rsocket-go has taken the
	// payload, and the payloads keep their order.
	delivered atomic.Int64
	// handed counts the payloads that the sink has taken from Next. Only
	// the goroutine that sends uses it.
	handed int64
	// sinkClosed is set when any call through call panics because the sink
	// was closed by cancellation. Only the goroutine that sends uses it.
	sinkClosed bool
	// onLeftBehind, if not nil, is called with false once for each payload
	// that was not delivered when its Next handed it over, and with true
	// each time the pipe gives up waiting. It is set before the pipe is used.
	onLeftBehind func(givenUp bool)
}

// call runs fn, a call into the sink or the subscription of the Flux. When
// the connection closes, rsocket-go cancels the Flux and reactor-go closes
// the channel that the call sends on, so the call panics. The stream is
// over then: the panic is contained and the sink counts as closed.
func (o *outPipe) call(ctx context.Context, what string, fn func()) (ok bool) {
	defer func() {
		if r := recover(); r != nil {
			o.sinkClosed = true
			slog.WarnContext(ctx, "rxconn: "+what+" panicked, the stream was cancelled while sending", "panic", r)
		}
	}()
	fn()
	return true
}

// Next hands p to rsocket-go, and sees to it that reactor-go does not leave
// it behind. It reports whether reactor-go has passed p on, or is at work on
// the queue that p is in. It reports false when stop is closed first, when
// the pipe gives up on p, or when the sink is closed.
//
// A Flux that was cancelled before the Next drops the payload with no panic,
// and the pipe cannot see that.
func (o *outPipe) Next(ctx context.Context, p payload.Payload, stop <-chan struct{}) bool {
	if !o.call(ctx, "Next", func() { o.sink.Next(p) }) {
		return false
	}
	o.handed++
	// The queue of the Flux keeps the order. So p is delivered when all
	// that was handed is delivered. If an earlier payload is still in the
	// queue, p is behind it: then one more delivery shows that reactor-go
	// is going through the queue again, and it goes on until the queue is
	// empty or nothing more is requested.
	seen := o.delivered.Load()
	if seen >= o.handed {
		return true
	}
	if o.onLeftBehind != nil {
		o.onLeftBehind(false)
	}
	return o.waitDelivered(ctx, stop, seen)
}

// Complete completes the Flux, unless the sink is already closed or an
// earlier payload cannot be drained before stop or redeliverGiveUp.
// reactor-go's bufferedSink.Complete blocks forever if Cancel ran while items
// remain in its queue, so Complete waits for earlier payloads to leave the
// queue first and skips sink.Complete if they do not.
func (o *outPipe) Complete(ctx context.Context, stop <-chan struct{}) {
	if o.sinkClosed {
		return
	}
	for seen := o.delivered.Load(); seen < o.handed; seen = o.delivered.Load() {
		if !o.waitDelivered(ctx, stop, seen) {
			return
		}
	}
	select {
	case <-stop:
		return
	default:
	}
	o.call(ctx, "Complete", o.sink.Complete)
}

// waitDelivered waits until reactor-go has delivered more than seen
// payloads, nudging it along the way with a request for zero payloads so it
// goes through its queue again. It reports whether delivery advanced.
func (o *outPipe) waitDelivered(ctx context.Context, stop <-chan struct{}, seen int64) bool {
	start := time.Now()
	for wait := redeliverFirstWait; ; wait = min(2*wait, redeliverMaxWait) {
		if !o.call(ctx, "Request(0)", func() { o.su.Request(0) }) {
			return false
		}
		if o.delivered.Load() > seen {
			return true
		}
		if time.Since(start) >= redeliverGiveUp {
			if o.onLeftBehind != nil {
				o.onLeftBehind(true)
			}
			slog.DebugContext(ctx, "rxconn: a payload was not passed on to rsocket-go within the time limit, the stream goes on", "handed", o.handed, "delivered", o.delivered.Load())
			return false
		}
		select {
		case <-stop:
			return false
		case <-time.After(wait):
		}
	}
}

// safeOutFlux returns the outgoing Flux of a stream. It is the only place in
// the package that creates a Flux for rsocket-go to send from. onPipe is
// called with the sending end of the Flux when the Flux gets a subscriber.
// The Flux must have one subscriber. onRequest, if not nil, is called with
// the count of each request for payloads.
//
// The Flux has three hooks: for its subscription and for each payload that
// is delivered, which the outPipe needs, and for requests. Callers must not
// add one. In particular the Flux must not get a DoFinally.
//
// rsocket-go keeps the subscription of an outgoing
// Flux for as long as the stream is registered, and cancels it when the
// connection closes. With DoFinally that subscription is an object that
// reactor-go puts back into a pool, shared by all connections, as soon as the
// Flux has completed. If the stream is still receiving when its connection
// closes, the cancel then hits whatever stream has taken the object from the
// pool since. That stream is cancelled: its sink can then block in Complete
// for good, and if it is the inbound side of a Responder, rsocket-go sends a
// CANCEL frame that panics the Requester. The three hooks used here are not
// implemented with a pooled object.
func safeOutFlux(onPipe func(*outPipe), onRequest func(n int)) flux.Flux {
	pipe := &outPipe{}
	out := flux.Create(func(_ context.Context, sink flux.Sink) {
		pipe.sink = sink
		onPipe(pipe)
	}).DoOnSubscribe(func(_ context.Context, su rx.Subscription) {
		// reactor-go calls this hook first and the function above next, on
		// one goroutine. The hook is the innermost one, so a request made
		// on su goes to the sink and passes no other hook.
		pipe.su = su
	}).DoOnNext(func(payload.Payload) error {
		pipe.delivered.Add(1)
		return nil
	})
	if onRequest != nil {
		out = out.DoOnRequest(onRequest)
	}
	return out
}
