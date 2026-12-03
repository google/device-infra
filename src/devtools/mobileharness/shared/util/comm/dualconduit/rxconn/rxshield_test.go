package rxconn

import (
	"context"
	"fmt"
	"runtime"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/rsocket/rsocket-go/payload"
	"github.com/rsocket/rsocket-go/rx/flux"
	"github.com/rsocket/rsocket-go/rx"
)

// The tests in this file cover the sending end of the outgoing Flux
// (outPipe): the check that reactor-go has delivered a payload, with fakes,
// and what the check relies on in reactor-go, with a real Flux.

// fakeSink is a sink that delivers a payload at once, or leaves it behind,
// or panics as the sink of a Flux that is cancelled during a Next.
type fakeSink struct {
	pipe      *outPipe
	deliver   bool
	panics    bool
	nexts     int
	completes int
}

func (s *fakeSink) Next(payload.Payload) {
	s.nexts++
	if s.panics {
		panic("send on closed channel")
	}
	if s.deliver {
		s.pipe.delivered.Add(1)
	}
}
func (s *fakeSink) Complete()   { s.completes++ }
func (s *fakeSink) Error(error) {}

// fakeSubscription records the requests made on it. onRequest, if not nil,
// is called for each request with how many came before it.
type fakeSubscription struct {
	mu        sync.Mutex
	requests  []int
	onRequest func(before int)
}

func (s *fakeSubscription) Request(n int) {
	s.mu.Lock()
	before := len(s.requests)
	s.requests = append(s.requests, n)
	s.mu.Unlock()
	if s.onRequest != nil {
		s.onRequest(before)
	}
}

func (s *fakeSubscription) Cancel() {}

func (s *fakeSubscription) made() []int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return append([]int(nil), s.requests...)
}

// reports records what a pipe reports about payloads that were not delivered
// inside Next: false for each such payload, true for each one given up on.
type reports struct {
	mu  sync.Mutex
	got []bool
}

func (r *reports) add(givenUp bool) {
	r.mu.Lock()
	r.got = append(r.got, givenUp)
	r.mu.Unlock()
}

func (r *reports) String() string {
	r.mu.Lock()
	defer r.mu.Unlock()
	return fmt.Sprint(r.got)
}

func newFakePipe(deliver bool) (*outPipe, *fakeSink, *fakeSubscription) {
	pipe := &outPipe{}
	sink := &fakeSink{pipe: pipe, deliver: deliver}
	su := &fakeSubscription{}
	pipe.sink, pipe.su = sink, su
	return pipe, sink, su
}

// TestOutPipe_DeliveredPayloadNeedsNoSecondLook covers the usual case: the
// payload is delivered inside Next, and the pipe makes no request.
func TestOutPipe_DeliveredPayloadNeedsNoSecondLook(t *testing.T) {
	pipe, sink, su := newFakePipe(true)
	var rep reports
	pipe.onLeftBehind = rep.add
	for i := range 3 {
		if !pipe.Next(t.Context(), payload.New([]byte("x"), nil), nil) {
			t.Errorf("Next() #%d = false, want true: the payload was delivered", i)
		}
	}
	if sink.nexts != 3 {
		t.Errorf("payloads handed to the sink = %d, want 3", sink.nexts)
	}
	if got := su.made(); len(got) != 0 {
		t.Errorf("requests made = %v, want none", got)
	}
	if got := rep.String(); got != "[]" {
		t.Errorf("reported = %s, want nothing", got)
	}
}

// TestOutPipe_LooksAgainUntilDelivered covers a payload that reactor-go left
// behind: the pipe asks for zero payloads until the payload is delivered.
func TestOutPipe_LooksAgainUntilDelivered(t *testing.T) {
	pipe, _, su := newFakePipe(false)
	var rep reports
	pipe.onLeftBehind = rep.add
	// The third look delivers the payload.
	su.onRequest = func(before int) {
		if before == 2 {
			pipe.delivered.Add(1)
		}
	}
	start := time.Now()
	if !pipe.Next(t.Context(), payload.New([]byte("x"), nil), nil) {
		t.Errorf("Next() = false, want true: the payload was delivered at the third look")
	}
	if took := time.Since(start); took >= redeliverGiveUp {
		t.Errorf("Next() took %v, want less than the %v after which the pipe gives up", took, redeliverGiveUp)
	}
	got := su.made()
	if len(got) != 3 {
		t.Errorf("requests made = %v, want 3", got)
	}
	for i, n := range got {
		if n != 0 {
			t.Errorf("request #%d asked for %d payloads, want 0: the pipe must not change what is requested", i, n)
		}
	}
	if got := rep.String(); got != "[false]" {
		t.Errorf("reported = %s, want [false]: one payload left behind, none given up on", got)
	}
}

// TestOutPipe_StopEndsTheLooking covers a payload that is never delivered on
// a stream that ends: Next returns when stop is closed.
func TestOutPipe_StopEndsTheLooking(t *testing.T) {
	pipe, _, su := newFakePipe(false)
	stop := make(chan struct{})
	time.AfterFunc(20*time.Millisecond, func() { close(stop) })
	start := time.Now()
	if pipe.Next(t.Context(), payload.New([]byte("x"), nil), stop) {
		t.Errorf("Next() = true, want false: the payload was not delivered")
	}
	if took := time.Since(start); took >= redeliverGiveUp {
		t.Errorf("Next() took %v with stop closed after 20ms, want less than %v", took, redeliverGiveUp)
	}
	if len(su.made()) == 0 {
		t.Errorf("requests made = none, want at least one look before stop")
	}
}

// TestOutPipe_GivesUpOnOnePayload covers a payload that is not delivered
// within the time limit on a stream that goes on: a Flux with no request for
// it, or one whose queue another goroutine is delivering. The pipe gives up
// on that payload and says so. It checks the next payload again: that one is
// behind the first in the queue, so one more delivery shows that reactor-go
// is going through the queue.
func TestOutPipe_GivesUpOnOnePayload(t *testing.T) {
	t.Parallel()
	pipe, sink, su := newFakePipe(false)
	var rep reports
	pipe.onLeftBehind = rep.add
	start := time.Now()
	if pipe.Next(t.Context(), payload.New([]byte("x"), nil), nil) {
		t.Errorf("Next() of a payload that is never delivered = true, want false")
	}
	if took := time.Since(start); took < redeliverGiveUp || took > redeliverGiveUp+waitTime {
		t.Errorf("Next() took %v, want about %v", took, redeliverGiveUp)
	}
	if got := rep.String(); got != "[false true]" {
		t.Fatalf("reported = %s, want [false true]: one payload left behind, and given up on", got)
	}
	looks := len(su.made())

	// The second look at the next payload finds reactor-go at work: it
	// delivers the first payload.
	su.onRequest = func(before int) {
		if before == looks+1 {
			pipe.delivered.Add(1)
		}
	}
	start = time.Now()
	if !pipe.Next(t.Context(), payload.New([]byte("y"), nil), nil) {
		t.Errorf("Next() after a delivery = false, want true: reactor-go goes through the queue that the payload is in")
	}
	if took := time.Since(start); took >= redeliverGiveUp {
		t.Errorf("Next() after giving up on another payload took %v, want less than %v", took, redeliverGiveUp)
	}
	if sink.nexts != 2 {
		t.Errorf("payloads handed to the sink = %d, want 2", sink.nexts)
	}
	if got := len(su.made()) - looks; got != 2 {
		t.Errorf("looks at the second payload = %d, want 2: the pipe checks each payload", got)
	}
	if got := rep.String(); got != "[false true false]" {
		t.Errorf("reported = %s, want [false true false]: the second payload was left behind too, and not given up on", got)
	}
}

// TestOutPipe_DroppedPayloadIsNotCounted covers a Next that panics inside
// reactor-go, when the connection closes: the payload is dropped. The pipe
// reports that it was not passed on, does not wait for it, and does not count
// it, so the check of a later payload is not off by one.
func TestOutPipe_DroppedPayloadIsNotCounted(t *testing.T) {
	pipe, sink, su := newFakePipe(true)
	var rep reports
	pipe.onLeftBehind = rep.add
	sink.panics = true
	start := time.Now()
	if pipe.Next(t.Context(), payload.New([]byte("x"), nil), nil) {
		t.Errorf("Next() of a payload that was dropped = true, want false")
	}
	if took := time.Since(start); took >= redeliverGiveUp {
		t.Errorf("Next() of a payload that was dropped took %v, want it to return at once", took)
	}
	sink.panics = false
	if !pipe.Next(t.Context(), payload.New([]byte("y"), nil), nil) {
		t.Errorf("Next() of a payload that was delivered = false, want true")
	}
	if got := su.made(); len(got) != 0 {
		t.Errorf("requests made = %v, want none: nothing was left behind", got)
	}
	if got := rep.String(); got != "[]" {
		t.Errorf("reported = %s, want nothing", got)
	}
}

// TestOutPipe_NudgeThatPanicsClosesSink covers a nudge that panics inside
// reactor-go when the connection closes: waitDelivered returns false at once,
// sets sinkClosed, reports no give-up, and a later Complete does not call
// sink.Complete.
func TestOutPipe_NudgeThatPanicsClosesSink(t *testing.T) {
	pipe, sink, su := newFakePipe(false)
	var rep reports
	pipe.onLeftBehind = rep.add
	su.onRequest = func(int) {
		panic("send on closed channel")
	}
	start := time.Now()
	if pipe.Next(t.Context(), payload.New([]byte("x"), nil), nil) {
		t.Errorf("Next() = true, want false: the nudge panicked")
	}
	if took := time.Since(start); took >= redeliverGiveUp {
		t.Errorf("Next() took %v, want return at once (well under %v)", took, redeliverGiveUp)
	}
	if !pipe.sinkClosed {
		t.Errorf("sinkClosed = false after panicked nudge, want true")
	}
	if got := len(su.made()); got != 1 {
		t.Errorf("requests made = %d, want 1: wait must stop on first panicked nudge", got)
	}
	if got := rep.String(); got != "[false]" {
		t.Errorf("reported = %s, want [false]: Next reported left behind, no give-up", got)
	}
	pipe.Complete(t.Context(), nil)
	if sink.completes != 0 {
		t.Errorf("sink.Complete calls = %d after sinkClosed, want 0", sink.completes)
	}
}

// TestOutPipe_CompleteDoesNotRecountQueuedPayload covers a payload that is
// still queued when Complete runs: Next has already reported it as left
// behind, so Complete must not report it a second time.
func TestOutPipe_CompleteDoesNotRecountQueuedPayload(t *testing.T) {
	t.Run("drained_in_complete", func(t *testing.T) {
		pipe, sink, su := newFakePipe(false)
		var rep reports
		pipe.onLeftBehind = rep.add

		closedStop := make(chan struct{})
		close(closedStop)
		if pipe.Next(t.Context(), payload.New([]byte("x"), nil), closedStop) {
			t.Fatalf("Next() with closed stop = true, want false")
		}
		if got := rep.String(); got != "[false]" {
			t.Fatalf("reported after Next = %s, want [false]", got)
		}

		// Deliver the queued payload on the first nudge made by Complete.
		su.onRequest = func(int) { pipe.delivered.Add(1) }
		pipe.Complete(t.Context(), nil)
		if sink.completes != 1 {
			t.Errorf("sink.Complete calls = %d, want 1", sink.completes)
		}
		if got := rep.String(); got != "[false]" {
			t.Errorf("reported after Complete = %s, want [false]: Complete must not recount", got)
		}
	})

	t.Run("stopped_in_complete", func(t *testing.T) {
		pipe, sink, _ := newFakePipe(false)
		var rep reports
		pipe.onLeftBehind = rep.add

		closedStop := make(chan struct{})
		close(closedStop)
		if pipe.Next(t.Context(), payload.New([]byte("x"), nil), closedStop) {
			t.Fatalf("Next() with closed stop = true, want false")
		}
		pipe.Complete(t.Context(), closedStop)
		if sink.completes != 0 {
			t.Errorf("sink.Complete calls = %d, want 0", sink.completes)
		}
		if got := rep.String(); got != "[false]" {
			t.Errorf("reported after Complete = %s, want [false]: Complete must not recount", got)
		}
	})
}

// realPipe subscribes to a real outgoing Flux as rsocket-go does on a
// Requester: it requests one payload when it subscribes.
type realPipe struct {
	pipe *outPipe
	// su is the subscription that the subscriber holds, as rsocket-go does.
	su rx.Subscription
	// got gets a token for each payload that the subscriber receives.
	got chan struct{}
	// ready is closed when 2 payloads or more have been requested in all.
	ready chan struct{}
	// requests holds the counts that the hook for requests has seen.
	mu       sync.Mutex
	requests []int
}

func newRealPipe(t *testing.T) *realPipe {
	t.Helper()
	r := &realPipe{got: make(chan struct{}, 16), ready: make(chan struct{})}
	demand := 0
	out := safeOutFlux(func(pipe *outPipe) { r.pipe = pipe }, func(n int) {
		r.mu.Lock()
		r.requests = append(r.requests, n)
		demand += n
		if demand >= 2 && demand-n < 2 {
			close(r.ready)
		}
		r.mu.Unlock()
	})
	out.Subscribe(context.Background(),
		rx.OnSubscribe(func(_ context.Context, su rx.Subscription) {
			r.su = su
			su.Request(1)
		}),
		rx.OnNext(func(payload.Payload) error {
			r.got <- struct{}{}
			return nil
		}))
	if r.pipe == nil || r.pipe.su == nil {
		t.Fatalf("safeOutFlux() did not hand out a pipe with a sink and a subscription when the Flux was subscribed to")
	}
	return r
}

func (r *realPipe) received(d time.Duration) bool {
	select {
	case <-r.got:
		return true
	case <-time.After(d):
		return false
	}
}

// TestOutFlux_RequestForZeroChangesNoCount covers what the pipe relies on in
// reactor-go: a request for zero payloads asks for nothing, and it does not
// pass the hook for requests.
func TestOutFlux_RequestForZeroChangesNoCount(t *testing.T) {
	r := newRealPipe(t)
	p := payload.New([]byte("x"), nil)

	r.pipe.Next(t.Context(), p, nil)
	if !r.received(waitTime) {
		t.Fatalf("the payload that was requested did not arrive within %v", waitTime)
	}
	if got := r.pipe.delivered.Load(); got != 1 {
		t.Errorf("delivered count after one payload = %d, want 1", got)
	}

	// A second payload, with no request for it. It goes in without the
	// check, which would wait for it.
	r.pipe.call(t.Context(), "Next", func() { r.pipe.sink.Next(p) })
	r.pipe.su.Request(0)
	if r.received(quietTime) {
		t.Fatalf("a payload arrived after a request for zero payloads, want none: nothing was requested")
	}
	r.mu.Lock()
	requests := append([]int(nil), r.requests...)
	r.mu.Unlock()
	if len(requests) != 1 || requests[0] != 1 {
		t.Errorf("requests seen by the hook = %v, want [1]: a request for zero must not pass the hook", requests)
	}

	r.su.Request(1)
	if !r.received(waitTime) {
		t.Fatalf("the second payload did not arrive within %v of its request", waitTime)
	}
	if got := r.pipe.delivered.Load(); got != 2 {
		t.Errorf("delivered count after two payloads = %d, want 2", got)
	}
}

// TestOutFlux_PayloadHandedDuringARequestIsDelivered plays the two
// goroutines of a Requester on a real outgoing Flux, many times: rsocket-go
// requests more when the first REQUEST_N arrives, and the sender hands over
// its next payload as soon as the hook for requests has run. Without the
// check of the pipe reactor-go leaves that payload behind now and then:
// about once in 80,000 rounds, and about once in 600 with the race detector.
func TestOutFlux_PayloadHandedDuringARequestIsDelivered(t *testing.T) {
	t.Parallel()
	p := payload.New([]byte("x"), nil)
	rounds := 0
	for deadline := time.Now().Add(2 * time.Second); time.Now().Before(deadline); rounds++ {
		r := newRealPipe(t)
		r.pipe.Next(t.Context(), p, nil)
		if !r.received(waitTime) {
			t.Fatalf("round %d: the first payload did not arrive within %v", rounds, waitTime)
		}
		var sent atomic.Bool
		go func() {
			<-r.ready
			r.pipe.Next(context.Background(), p, nil)
			sent.Store(true)
		}()
		r.su.Request(rx.RequestMax)
		if !r.received(waitTime) {
			t.Fatalf("round %d: the payload handed over during the request did not arrive within %v (Next returned: %t)", rounds, waitTime, sent.Load())
		}
	}
	t.Logf("%d rounds", rounds)
}

// TestOutPipe_CompleteOnCancelledSinkWithQueuedPayloadDoesNotHang covers
// reactor-go's bufferedSink.Complete hanging forever when Cancel runs while
// items remain in its queue.
func TestOutPipe_CompleteOnCancelledSinkWithQueuedPayloadDoesNotHang(t *testing.T) {
	t.Parallel()
	var pipe *outPipe
	var su rx.Subscription
	out := safeOutFlux(func(p *outPipe) { pipe = p }, nil)
	out.Subscribe(context.Background(),
		rx.OnSubscribe(func(_ context.Context, s rx.Subscription) {
			su = s
			// Request nothing so the next payload stays queued in bufferedSink.
		}),
	)
	closedStop := make(chan struct{})
	close(closedStop)
	// Queue one payload with zero demand; closedStop makes redeliver return
	// immediately on this goroutine before su.Cancel runs (avoiding reactor-go's
	// internal queue.offer vs queue.Close race under gotsan).
	if pipe.Next(t.Context(), payload.New([]byte("queued"), nil), closedStop) {
		t.Fatalf("Next() with zero demand and closed stop = true, want false")
	}
	su.Cancel()

	done := make(chan struct{})
	go func() {
		// Pass an open stop channel so Complete must rely on its drain/give-up
		// check rather than an already-closed stop channel.
		pipe.Complete(t.Context(), make(chan struct{}))
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(waitTime):
		t.Fatalf("Complete() hung on a cancelled bufferedSink with a queued payload")
	}
}

// TestRefuse_CancelledOutgoingFluxDoesNotHang checks that Refuse does not call
// bufferedSink.Complete (which would hang forever) when its RST marker cannot
// be delivered before ctx is cancelled.
func TestRefuse_CancelledOutgoingFluxDoesNotHang(t *testing.T) {
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	incoming := flux.CreateProcessor()
	out := Refuse(ctx, incoming, nil)

	out.Subscribe(context.Background(),
		rx.OnSubscribe(func(_ context.Context, _ rx.Subscription) {
			// Request nothing so markerRST stays queued in bufferedSink.
		}),
	)
	time.Sleep(20 * time.Millisecond)
	cancel()

	allStacks := func() string {
		buf := make([]byte, 1<<20)
		return string(buf[:runtime.Stack(buf, true)])
	}
	eventually(t, "Refuse goroutine exits instead of hanging in bufferedSink.Complete", func() bool {
		return !strings.Contains(allStacks(), "rxconn.Refuse")
	})
}

var _ flux.Sink = (*fakeSink)(nil)
