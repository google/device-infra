package conduit

import (
	"context"
	"errors"
	"maps"
	"strings"
	"sync"
	"testing"
	"time"

	dconpb "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dconpb"
	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/rxconn"
	"go.opentelemetry.io/otel/metric"
	sdkmetric "go.opentelemetry.io/otel/sdk/metric"
	"go.opentelemetry.io/otel/sdk/metric/metricdata"
	"go.opentelemetry.io/otel/trace"
	"go.opentelemetry.io/otel/attribute"
)

// streamStats is what the streams of a conduit report to.
var _ streamReporter = (*streamStats)(nil)

func TestStreamLabelsOf_NilAndEmptyMatch(t *testing.T) {
	gotNil := streamLabelsOf(nil)
	gotEmpty := streamLabelsOf(&dconpb.EstablishConduitRequest{})
	want := streamLabels{conduitType: "CONDUIT_TYPE_UNSPECIFIED"}
	if gotNil != want {
		t.Errorf("streamLabelsOf(nil) = %+v, want %+v", gotNil, want)
	}
	if gotEmpty != want {
		t.Errorf("streamLabelsOf(&EstablishConduitRequest{}) = %+v, want %+v", gotEmpty, want)
	}
}

// fakeClock is a clock that a test moves.
type fakeClock struct {
	mu sync.Mutex
	t  time.Time
}

func newFakeClock() *fakeClock { return &fakeClock{t: time.Unix(1000, 0)} }

func (c *fakeClock) now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.t
}

func (c *fakeClock) advance(d time.Duration) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.t = c.t.Add(d)
}

// TestWaitClock checks how the time of waits is added up: each wait counts
// for itself, and a wait that still goes on is counted up to now.
func TestWaitClock(t *testing.T) {
	clock := newFakeClock()
	w := &waitClock{now: clock.now}
	if got := w.seconds(); got != 0 {
		t.Errorf("seconds() of a new clock = %v, want 0", got)
	}

	// Nobody waits: time passes and nothing is counted.
	clock.advance(10 * time.Second)
	if got := w.seconds(); got != 0 {
		t.Errorf("seconds() with no wait = %v, want 0", got)
	}

	// One wait of 3 s. It is counted while it goes on.
	w.change(1)
	clock.advance(2 * time.Second)
	if got := w.seconds(); got != 2 {
		t.Errorf("seconds() 2 s into a wait = %v, want 2", got)
	}
	clock.advance(time.Second)
	w.change(-1)
	if got := w.seconds(); got != 3 {
		t.Errorf("seconds() after a wait of 3 s = %v, want 3", got)
	}

	// Two waits at the same time count twice: 2 s each, and one of them
	// goes on for 5 s more.
	w.change(1)
	w.change(1)
	clock.advance(2 * time.Second)
	w.change(-1)
	clock.advance(5 * time.Second)
	if got := w.seconds(); got != 3+4+5 {
		t.Errorf("seconds() = %v, want %v", got, 3+4+5)
	}
	w.change(-1)
	clock.advance(time.Minute)
	if got := w.seconds(); got != 12 {
		t.Errorf("seconds() after all waits ended = %v, want 12", got)
	}
}

// collectByDialer reads the metrics of reader and returns the data points of the
// metric with the given name, keyed by the dialer of their conduit.
func collectByDialer[N int64 | float64](t *testing.T, reader *sdkmetric.ManualReader, name string) map[string]N {
	t.Helper()
	var rm metricdata.ResourceMetrics
	if err := reader.Collect(context.Background(), &rm); err != nil {
		t.Fatalf("Collect() unexpected error: %v", err)
	}
	got := make(map[string]N)
	found := false
	for _, sm := range rm.ScopeMetrics {
		for _, m := range sm.Metrics {
			if m.Name != name {
				continue
			}
			found = true
			var points []metricdata.DataPoint[N]
			switch data := m.Data.(type) {
			case metricdata.Sum[N]:
				points = data.DataPoints
			case metricdata.Gauge[N]:
				points = data.DataPoints
			default:
				t.Fatalf("%s has data of type %T", name, m.Data)
			}
			for _, p := range points {
				dialer, _ := p.Attributes.Value(attribute.Key("conduit.dialer_id"))
				got[dialer.AsString()] = p.Value
			}
		}
	}
	if !found {
		t.Fatalf("metric %s was not reported", name)
	}
	return got
}

// TestManager_StreamMetrics checks the seven metrics of the streams: what the
// streams of a conduit report shows under the labels of the conduit, and the
// totals go on when a conduit is replaced by one with the same labels.
func TestManager_StreamMetrics(t *testing.T) {
	reader := sdkmetric.NewManualReader()
	provider := sdkmetric.NewMeterProvider(sdkmetric.WithReader(reader))
	defer provider.Shutdown(t.Context())
	m := newManager(provider.Meter("test"))
	meta := func(dialer string) *dconpb.EstablishConduitRequest {
		return &dconpb.EstablishConduitRequest{
			Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
			InstanceId:          dialer,
			DestinationEndpoint: "localhost:8006",
			EntryPort:           8006,
		}
	}
	add := func(id, dialer string) *Conduit {
		t.Helper()
		c, err := m.Add(t.Context(), id, meta(dialer), nil, nil, trace.SpanContext{})
		if err != nil {
			t.Fatalf("Add(%q) unexpected error: %v", id, err)
		}
		return c
	}
	a1, b := add("a1", "dialer-a"), add("b", "dialer-b")
	clock := newFakeClock()
	for _, c := range []*Conduit{a1, b} {
		stats := c.streamMetrics.(*streamStats)
		stats.creditWait.now, stats.inboxFull.now, stats.gateWait.now = clock.now, clock.now, clock.now
	}

	// Two streams of a1 wait for credit, one for 3 s and one that goes on.
	a1.streamMetrics.CreditWait(true)
	a1.streamMetrics.CreditWait(true)
	a1.streamMetrics.InboxFull(true)
	a1.streamMetrics.InboxBytes(1000)
	a1.streamMetrics.ProtocolError()
	b.streamMetrics.InboxBytes(7)
	// A sender of a1 waits for a slot of the gate, for 5 s so far. The
	// gate of the conduit reports it. Two payloads of a1 were left behind,
	// and one of them was given up on.
	a1.gate.onWait(true)
	a1.streamMetrics.LeftBehind(false)
	a1.streamMetrics.LeftBehind(false)
	a1.streamMetrics.LeftBehind(true)
	clock.advance(3 * time.Second)
	a1.streamMetrics.CreditWait(false)
	clock.advance(2 * time.Second)

	if got := collectByDialer[float64](t, reader, "conduit.stream.credit_wait"); got["dialer-a"] != 8 || got["dialer-b"] != 0 {
		t.Errorf("conduit.stream.credit_wait = %v, want 8 for dialer-a and 0 for dialer-b", got)
	}
	if got := collectByDialer[float64](t, reader, "conduit.stream.inbox_full"); got["dialer-a"] != 5 || got["dialer-b"] != 0 {
		t.Errorf("conduit.stream.inbox_full = %v, want 5 for dialer-a and 0 for dialer-b", got)
	}
	if got := collectByDialer[int64](t, reader, "conduit.stream.inbox_bytes"); got["dialer-a"] != 1000 || got["dialer-b"] != 7 {
		t.Errorf("conduit.stream.inbox_bytes = %v, want 1000 for dialer-a and 7 for dialer-b", got)
	}
	if got := collectByDialer[int64](t, reader, "conduit.stream.protocol_errors"); got["dialer-a"] != 1 || got["dialer-b"] != 0 {
		t.Errorf("conduit.stream.protocol_errors = %v, want 1 for dialer-a and 0 for dialer-b", got)
	}
	if got := collectByDialer[float64](t, reader, "conduit.stream.gate_wait"); got["dialer-a"] != 5 || got["dialer-b"] != 0 {
		t.Errorf("conduit.stream.gate_wait = %v, want 5 for dialer-a and 0 for dialer-b", got)
	}
	if got := collectByDialer[int64](t, reader, "conduit.stream.left_behind"); got["dialer-a"] != 2 || got["dialer-b"] != 0 {
		t.Errorf("conduit.stream.left_behind = %v, want 2 for dialer-a and 0 for dialer-b", got)
	}
	if got := collectByDialer[int64](t, reader, "conduit.stream.left_behind_given_up"); got["dialer-a"] != 1 || got["dialer-b"] != 0 {
		t.Errorf("conduit.stream.left_behind_given_up = %v, want 1 for dialer-a and 0 for dialer-b", got)
	}

	// The conduit of dialer-a closes, and its session replaces it. The
	// streams of the new conduit add to the same totals.
	a1.streamMetrics.CreditWait(false)
	a1.streamMetrics.InboxFull(false)
	a1.streamMetrics.InboxBytes(-1000)
	a1.gate.onWait(false)
	a1.Close()
	a2 := add("a2", "dialer-a")
	if a2.streamMetrics != a1.streamMetrics {
		t.Errorf("a conduit with the same labels reports to another place, want the same")
	}
	a2.streamMetrics.ProtocolError()

	if got := collectByDialer[float64](t, reader, "conduit.stream.credit_wait"); got["dialer-a"] != 8 {
		t.Errorf("conduit.stream.credit_wait after the conduit was replaced = %v, want 8 for dialer-a", got)
	}
	if got := collectByDialer[int64](t, reader, "conduit.stream.inbox_bytes"); got["dialer-a"] != 0 {
		t.Errorf("conduit.stream.inbox_bytes after the streams ended = %v, want 0 for dialer-a", got)
	}
	if got := collectByDialer[int64](t, reader, "conduit.stream.protocol_errors"); got["dialer-a"] != 2 {
		t.Errorf("conduit.stream.protocol_errors after the conduit was replaced = %v, want 2 for dialer-a", got)
	}
}

// failingGaugeMeter returns an error when creating the named int64 gauge.
type failingGaugeMeter struct {
	metric.Meter
	failName string
}

func (m failingGaugeMeter) Int64ObservableGauge(name string, opts ...metric.Int64ObservableGaugeOption) (metric.Int64ObservableGauge, error) {
	if name == m.failName {
		return nil, errors.New("boom")
	}
	return m.Meter.Int64ObservableGauge(name, opts...)
}

func collectStreamMetricNames(t *testing.T, reader *sdkmetric.ManualReader) map[string]bool {
	t.Helper()
	var rm metricdata.ResourceMetrics
	if err := reader.Collect(t.Context(), &rm); err != nil {
		t.Fatalf("Collect() unexpected error: %v", err)
	}
	got := make(map[string]bool)
	for _, sm := range rm.ScopeMetrics {
		for _, m := range sm.Metrics {
			if strings.HasPrefix(m.Name, "conduit.stream.") {
				got[m.Name] = true
			}
		}
	}
	return got
}

// TestManager_RegistersAllStreamMetrics checks that all seven stream metrics
// are registered, and that a creation error on one leaves the others active.
func TestManager_RegistersAllStreamMetrics(t *testing.T) {
	want := map[string]bool{
		"conduit.stream.credit_wait":          true,
		"conduit.stream.inbox_full":           true,
		"conduit.stream.inbox_bytes":          true,
		"conduit.stream.protocol_errors":      true,
		"conduit.stream.gate_wait":            true,
		"conduit.stream.left_behind":          true,
		"conduit.stream.left_behind_given_up": true,
	}

	t.Run("all_seven", func(t *testing.T) {
		reader := sdkmetric.NewManualReader()
		provider := sdkmetric.NewMeterProvider(sdkmetric.WithReader(reader))
		defer provider.Shutdown(t.Context())
		m := newManager(provider.Meter("test"))
		if _, err := m.Add(t.Context(), "c1", nil, nil, nil, trace.SpanContext{}); err != nil {
			t.Fatalf("Add() unexpected error: %v", err)
		}
		if got := collectStreamMetricNames(t, reader); !maps.Equal(got, want) {
			t.Errorf("registered stream metrics = %v, want %v", got, want)
		}
	})

	t.Run("one_creation_error_keeps_rest", func(t *testing.T) {
		reader := sdkmetric.NewManualReader()
		provider := sdkmetric.NewMeterProvider(sdkmetric.WithReader(reader))
		defer provider.Shutdown(t.Context())
		m := newManager(failingGaugeMeter{Meter: provider.Meter("test"), failName: "conduit.stream.inbox_bytes"})
		if _, err := m.Add(t.Context(), "c1", nil, nil, nil, trace.SpanContext{}); err != nil {
			t.Fatalf("Add() unexpected error: %v", err)
		}
		wantRest := maps.Clone(want)
		delete(wantRest, "conduit.stream.inbox_bytes")
		if got := collectStreamMetricNames(t, reader); !maps.Equal(got, wantRest) {
			t.Errorf("registered stream metrics = %v, want %v", got, wantRest)
		}
	})
}

// TestManager_SetStreamWindow checks that the window setting of the process
// reaches the conduits that are added after it is set.
func TestManager_SetStreamWindow(t *testing.T) {
	m := NewManager()
	before, err := m.Add(t.Context(), "before", nil, nil, nil, trace.SpanContext{})
	if err != nil {
		t.Fatalf("Add() unexpected error: %v", err)
	}
	if got := before.streamWindow; got != rxconn.DefaultWindow {
		t.Errorf("stream window of a conduit with no setting = %d, want the default %d", got, rxconn.DefaultWindow)
	}

	m.SetStreamWindow(4 << 20)
	after, err := m.Add(t.Context(), "after", nil, nil, nil, trace.SpanContext{})
	if err != nil {
		t.Fatalf("Add() unexpected error: %v", err)
	}
	if got := after.streamWindow; got != 4<<20 {
		t.Errorf("stream window after SetStreamWindow(4 MiB) = %d, want %d", got, 4<<20)
	}
}
