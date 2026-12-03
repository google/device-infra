package rxconn

import (
	"math"
	"testing"
)

// The tests in this file check the two windows alone: no Conn, no socket, no
// goroutine.

const testWindow = 32 << 20

// TestSendWindow_Credit follows the credit of a sender through the life of a
// stream.
func TestSendWindow_Credit(t *testing.T) {
	w := newSendWindow()
	if got := w.Credit(); got != 0 {
		t.Errorf("Credit() of a new window = %d, want 0", got)
	}
	if w.Told() {
		t.Errorf("Told() of a new window = true, want false")
	}

	// A Requester sends the payload that opens the stream with no limit.
	w.Open(1000)
	if got := w.Credit(); got != 0 {
		t.Errorf("Credit() after Open(1000) = %d, want 0", got)
	}
	if w.Told() {
		t.Errorf("Told() after Open() = true, want false")
	}

	if !w.Raise(1000 + testWindow) {
		t.Errorf("Raise() of the first limit = false, want true")
	}
	if !w.Told() {
		t.Errorf("Told() after Raise() = false, want true")
	}
	if got := w.Credit(); got != testWindow {
		t.Errorf("Credit() after the first limit = %d, want %d", got, testWindow)
	}

	// Many small reads cost exactly what they read.
	for range 1000 {
		w.Sent(100)
	}
	if got, want := w.Credit(), testWindow-100000; got != want {
		t.Errorf("Credit() after 1000 reads of 100 bytes = %d, want %d", got, want)
	}
	w.Sent(testWindow - 100000)
	if got := w.Credit(); got != 0 {
		t.Errorf("Credit() with the window used up = %d, want 0", got)
	}
}

// TestSendWindow_Raise checks that a limit is a total: one that is not higher
// than the highest so far changes nothing.
func TestSendWindow_Raise(t *testing.T) {
	tests := []struct {
		name       string
		limits     []uint64
		wantRaised []bool
		wantCredit int
	}{
		{name: "rising", limits: []uint64{100, 200}, wantRaised: []bool{true, true}, wantCredit: 200},
		{name: "repeated", limits: []uint64{100, 100}, wantRaised: []bool{true, false}, wantCredit: 100},
		{name: "late_lower_limit", limits: []uint64{200, 100}, wantRaised: []bool{true, false}, wantCredit: 200},
		{name: "zero", limits: []uint64{0}, wantRaised: []bool{false}, wantCredit: 0},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			w := newSendWindow()
			for i, limit := range tc.limits {
				if got := w.Raise(limit); got != tc.wantRaised[i] {
					t.Errorf("Raise(%d) #%d = %t, want %t", limit, i, got, tc.wantRaised[i])
				}
			}
			if got := w.Credit(); got != tc.wantCredit {
				t.Errorf("Credit() = %d, want %d", got, tc.wantCredit)
			}
		})
	}
}

// TestSendWindow_RaiseWakes checks that a limit that goes up leaves a token
// for the reader, and one that does not leaves none.
func TestSendWindow_RaiseWakes(t *testing.T) {
	w := newSendWindow()
	w.Raise(100)
	w.Raise(200)
	select {
	case <-w.Raised():
	default:
		t.Fatalf("Raised() has no token after the limit went up")
	}
	w.Raise(200)
	select {
	case <-w.Raised():
		t.Errorf("Raised() has a token after a limit that is not higher")
	default:
	}
}

// TestSendWindow_Unlimited covers a nil sendWindow (protocol 0 or 1).
func TestSendWindow_Unlimited(t *testing.T) {
	var w *sendWindow
	w.Open(1000)
	w.Sent(1 << 30)
	if got := w.Credit(); got != math.MaxInt {
		t.Errorf("Credit() of a nil window = %d, want %d", got, math.MaxInt)
	}
	if w.Raise(1 << 20) {
		t.Errorf("Raise() of a nil window = true, want false")
	}
	if w.Told() {
		t.Errorf("Told() of a nil window = true, want false")
	}
	if got := w.Raised(); got != nil {
		t.Errorf("Raised() of a nil window = %v, want nil", got)
	}
}

// TestWindowPolicy covers the policy alone: the first limit, when a new limit
// is due, and how much the writer takes for one write.
func TestWindowPolicy(t *testing.T) {
	const step = testWindow / wndSteps
	p := newWindowPolicy(testWindow)
	if got := p.Initial(); got != testWindow {
		t.Errorf("Initial() = %d, want the window %d", got, testWindow)
	}
	if got := p.MaxWrite(); got != step {
		t.Errorf("MaxWrite() = %d, want one step %d", got, step)
	}
	tests := []struct {
		name           string
		written, noted uint64
		wantLimit      uint64
		wantDue        bool
	}{
		{name: "nothing_written", written: 0, noted: testWindow, wantLimit: testWindow},
		{name: "less_than_a_step", written: step - 1, noted: testWindow, wantLimit: step - 1 + testWindow},
		{name: "one_step", written: step, noted: testWindow, wantLimit: step + testWindow, wantDue: true},
		{name: "more_than_a_step", written: 3 * step, noted: testWindow, wantLimit: 3*step + testWindow, wantDue: true},
		{name: "a_step_after_a_later_limit", written: 5 * step, noted: 4*step + testWindow, wantLimit: 5*step + testWindow, wantDue: true},
		{name: "no_limit_given_yet", written: 1000, noted: 1000, wantLimit: 1000 + testWindow, wantDue: true},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			limit, due := p.Next(tc.written, tc.noted)
			if limit != tc.wantLimit || due != tc.wantDue {
				t.Errorf("Next(%d, %d) = (%d, %t), want (%d, %t)", tc.written, tc.noted, limit, due, tc.wantLimit, tc.wantDue)
			}
		})
	}

	// The smallest window: one step is one payload of the largest size.
	if got := newWindowPolicy(MinWindow).MaxWrite(); got != readBufferSize {
		t.Errorf("MaxWrite() of the smallest window = %d, want %d", got, readBufferSize)
	}
	// A step is never zero, whatever the window.
	if _, due := newWindowPolicy(1).Next(1, 1); !due {
		t.Errorf("Next() of a window of 1 byte after 1 byte: due = false, want true")
	}
}

// TestRecvWindow_WhenWNDIsDue checks that the receive window follows its
// policy: next = written + window, due when next - noted is at least a step.
func TestRecvWindow_WhenWNDIsDue(t *testing.T) {
	const step = testWindow / wndSteps
	type write struct {
		n         int
		wantLimit uint64
		wantDue   bool
	}
	tests := []struct {
		name      string
		requester bool
		opening   int
		writes    []write
	}{
		{
			// A Requester gave its window on the payload that opened the
			// stream.
			name:      "requester_after_a_step",
			requester: true,
			writes: []write{
				{n: step - 1},
				{n: 1, wantLimit: step + testWindow, wantDue: true},
				{n: step - 1},
				{n: 1, wantLimit: 2*step + testWindow, wantDue: true},
			},
		},
		{
			name:      "requester_one_write_of_more_than_a_step",
			requester: true,
			writes: []write{
				{n: step + 5, wantLimit: step + 5 + testWindow, wantDue: true},
				{n: step - 1},
			},
		},
		{
			// A Responder has given no limit yet. Its first WND is due when
			// the payload that opened the stream is written.
			name:    "responder_first_wnd_after_opening_payload",
			opening: 1000,
			writes: []write{
				{n: 1000, wantLimit: 1000 + testWindow, wantDue: true},
				{n: step - 1},
				{n: 1, wantLimit: 1000 + step + testWindow, wantDue: true},
			},
		},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			w := newRecvWindow(newWindowPolicy(testWindow), tc.requester)
			if tc.opening > 0 {
				w.Opening(tc.opening)
			}
			for i, wr := range tc.writes {
				due := w.Written(wr.n)
				if due != wr.wantDue {
					t.Errorf("Written(%d) #%d = %t, want %t", wr.n, i, due, wr.wantDue)
				}
				if wr.wantDue {
					if got := w.Noted(); got != wr.wantLimit {
						t.Errorf("Noted() after Written(%d) #%d = %d, want %d", wr.n, i, got, wr.wantLimit)
					}
				}
			}
		})
	}
}

// TestRecvWindow_Check covers the check of what arrives against the limit
// that the remote side was given.
func TestRecvWindow_Check(t *testing.T) {
	t.Run("requester_within_and_beyond_its_window", func(t *testing.T) {
		w := newRecvWindow(newWindowPolicy(testWindow), true)
		if !w.Received(testWindow) {
			t.Errorf("Received(window) = false, want true")
		}
		if w.Received(1) {
			t.Errorf("Received(1) beyond the window = true, want false")
		}
	})
	t.Run("requester_after_a_new_limit", func(t *testing.T) {
		w := newRecvWindow(newWindowPolicy(testWindow), true)
		w.Received(testWindow)
		if !w.Written(testWindow / wndSteps) {
			t.Fatalf("Written(one step) = false, want true")
		}
		limit := w.Noted()
		if !w.Received(testWindow / wndSteps) {
			t.Errorf("Received() up to the new limit %d = false, want true", limit)
		}
		if w.Received(1) {
			t.Errorf("Received(1) beyond the new limit %d = true, want false", limit)
		}
	})
	t.Run("responder_before_its_first_wnd", func(t *testing.T) {
		w := newRecvWindow(newWindowPolicy(testWindow), false)
		w.Opening(1000)
		if w.Received(1) {
			t.Errorf("Received(1) before the first WND = true, want false")
		}
	})
	t.Run("responder_after_its_first_wnd", func(t *testing.T) {
		w := newRecvWindow(newWindowPolicy(testWindow), false)
		w.Opening(1000)
		if !w.Written(1000) {
			t.Fatalf("Written(opening payload) = false, want true")
		}
		if !w.Received(testWindow) {
			t.Errorf("Received(window) after the first WND = false, want true")
		}
		if w.Received(1) {
			t.Errorf("Received(1) beyond the first WND = true, want false")
		}
	})
	t.Run("unlimited", func(t *testing.T) {
		var w *recvWindow
		w.Opening(1000)
		if got, want := w.MaxWrite(), DefaultWindow/wndSteps; got != want {
			t.Errorf("MaxWrite() on a nil window = %d, want %d", got, want)
		}
		if !w.Received(10 * testWindow) {
			t.Errorf("Received() on a nil window = false, want true")
		}
		if w.Written(10 * testWindow) {
			t.Errorf("Written() on a nil window = true, want false")
		}
	})
}

// TestWindows_SenderNeverFailsTheCheck plays a sender and a receiver that
// follow the rules against each other: the sender uses only limits that it
// has received, so the receiver's check never fails, and the inbox never
// holds more than the window.
func TestWindows_SenderNeverFailsTheCheck(t *testing.T) {
	const window = 1 << 20
	snd := newSendWindow()
	rcv := newRecvWindow(newWindowPolicy(window), true)
	snd.Raise(window)

	inbox := 0
	// The receiver writes in small pieces, so that WNDs come at many
	// different fill levels.
	for step := 0; step < 10000; step++ {
		if credit := snd.Credit(); credit > 0 {
			n := min(credit, 32*1024)
			snd.Sent(n)
			if !rcv.Received(n) {
				t.Fatalf("step %d: Received(%d) = false, want true: the sender had credit", step, n)
			}
			inbox += n
		}
		if inbox > window {
			t.Fatalf("step %d: inbox holds %d bytes, want at most the window %d", step, inbox, window)
		}
		if step%3 == 0 && inbox > 0 {
			n := min(inbox, 20000)
			inbox -= n
			if rcv.Written(n) {
				snd.Raise(rcv.Noted())
			}
		}
	}
}

// TestWindows_NoStallForAnyWindowSize covers windows that the number of
// steps does not divide, and windows smaller than the smallest that a Conn
// uses. A sender that sends all it may, and a receiver that writes one step
// at a time and tells each limit that is due, must move all the data: at no
// moment has the sender no credit while the receiver has nothing left to
// write.
func TestWindows_NoStallForAnyWindowSize(t *testing.T) {
	for _, window := range []int{1, 5, 7, MinWindow - 1, MinWindow, MinWindow + 1, MinWindow + 5, 1<<20 + 3, testWindow + 1} {
		snd := newSendWindow()
		rcv := newRecvWindow(newWindowPolicy(window), true)
		snd.Raise(rcv.Noted())

		total := 4*window + 7
		left, inbox, written := total, 0, 0
		for written < total {
			moved := false
			if n := min(snd.Credit(), 32*1024, left); n > 0 {
				snd.Sent(n)
				if !rcv.Received(n) {
					t.Fatalf("window %d: Received(%d) = false, want true: the sender had credit", window, n)
				}
				left -= n
				inbox += n
				moved = true
			}
			if inbox > window {
				t.Fatalf("window %d: the inbox holds %d bytes, want at most the window", window, inbox)
			}
			if n := min(inbox, rcv.MaxWrite()); n > 0 {
				inbox -= n
				written += n
				if rcv.Written(n) {
					snd.Raise(rcv.Noted())
				}
				moved = true
			}
			if !moved {
				t.Fatalf("window %d (step %d): stall after %d of %d bytes: the sender has no credit and the inbox is empty", window, rcv.MaxWrite(), written, total)
			}
		}
	}
}

// TestWithWindow_BelowTheMinimumIsRaised covers the smallest window of a
// Conn. With less than MinWindow a WND would be due before the whole payload
// that opens a stream is written.
func TestWithWindow_BelowTheMinimumIsRaised(t *testing.T) {
	if wndSteps != 8 {
		t.Errorf("wndSteps = %d, want 8", wndSteps)
	}
	if got, want := MinWindow, wndSteps*readBufferSize; got != want {
		t.Errorf("MinWindow = %d, want %d: one step of the window policy for one payload of the largest size", got, want)
	}
	tests := []struct{ bytes, want int }{
		{bytes: -1, want: MinWindow},
		{bytes: 1, want: MinWindow},
		{bytes: MinWindow - 1, want: MinWindow},
		{bytes: MinWindow, want: MinWindow},
		{bytes: MinWindow + 1, want: MinWindow + 1},
		{bytes: DefaultWindow, want: DefaultWindow},
	}
	for _, tc := range tests {
		var cfg connConfig
		WithWindow(tc.bytes)(&cfg)
		if cfg.window != tc.want {
			t.Errorf("WithWindow(%d) set a window of %d, want %d", tc.bytes, cfg.window, tc.want)
		}
	}
}

func TestSendWindow_FirstZeroLimitStillWakesReader(t *testing.T) {
	w := newSendWindow()
	w.Open(10)
	if up := w.Raise(10); up {
		t.Fatalf("Raise(10) after Open(10) = true, want false")
	}
	if !w.Told() {
		t.Errorf("Told() after Raise(10) = false, want true")
	}
	select {
	case <-w.Raised():
	default:
		t.Errorf("Raised() has no token after first Raise flipped Told() to true")
	}
}
