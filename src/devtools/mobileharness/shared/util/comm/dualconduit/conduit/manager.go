package conduit

import (
	"context"
	"errors"
	"log/slog"
	"sync"
	"time"

	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/rxconn"
	"github.com/rsocket/rsocket-go"

	dconpb "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dconpb"
	"go.opentelemetry.io/otel/metric"
	"go.opentelemetry.io/otel/trace"
	"go.opentelemetry.io/otel/attribute"
	"go.opentelemetry.io/otel"
)

var (
	// ErrNotFound is returned when a requested conduit ID is not present in the manager.
	ErrNotFound = errors.New("conduit not found")

	// ErrAlreadyExists is returned when trying to Add a conduit with an ID that already exists.
	ErrAlreadyExists = errors.New("conduit already exists")
)

// RemoveHandler is a function that is called when a conduit is removed from the manager.
// We use this to subscribe to the removal events.
type RemoveHandler func(id string, meta *dconpb.EstablishConduitRequest)

// Manager is responsible for storing active conduits and handling their lifecycle across the system.
type Manager struct {
	mu                sync.RWMutex
	conduits          map[string]*Conduit
	removeHandlers    []RemoveHandler // List of removal subscribers.
	durationHistogram metric.Float64Histogram
	brokenCounter     metric.Int64Counter
	// streamWindow is the window of the streams of the conduits that are
	// added from now on.
	streamWindow int
	// streamStats holds what the streams report, added up for each set of
	// labels.
	streamStats map[streamLabels]*streamStats
}

// NewManager creates an empty manager for Conduits.
func NewManager() *Manager {
	return newManager(otel.Meter("dualconduit/conduit"))
}

// newManager creates an empty manager that reports its metrics to meter.
func newManager(meter metric.Meter) *Manager {
	m := &Manager{
		conduits:     make(map[string]*Conduit),
		streamWindow: rxconn.DefaultWindow,
		streamStats:  make(map[streamLabels]*streamStats),
	}
	m.registerMetrics(meter)
	m.registerStreamMetrics(meter)
	return m
}

// SetStreamWindow sets the window of the streams of the conduits that are
// added from now on: how many bytes this process is ready to hold for one
// direction of one stream. Each stream applies its own minimum.
func (m *Manager) SetStreamWindow(bytes int) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.streamWindow = bytes
}

// statsLocked returns the place where the streams of a conduit with the
// metadata meta report. m.mu is held.
func (m *Manager) statsLocked(meta *dconpb.EstablishConduitRequest) *streamStats {
	labels := streamLabelsOf(meta)
	stats, ok := m.streamStats[labels]
	if !ok {
		stats = &streamStats{}
		m.streamStats[labels] = stats
	}
	return stats
}

type streamMetricKind int

const (
	streamMetricFloatCounter streamMetricKind = iota
	streamMetricIntCounter
	streamMetricIntGauge
)

type streamMetricSpec struct {
	name        string
	description string
	unit        string
	kind        streamMetricKind
	floatValue  func(*streamStats) float64
	intValue    func(*streamStats) int64
}

// streamMetrics lists the seven metrics of the streams. The first four show in
// production whether flow control behaves as designed:
//
//   - conduit.stream.credit_wait, on the side that sends: the time that
//     streams waited for the other side to give them room.
//   - conduit.stream.inbox_full, on the side that receives: the time that
//     the inbox of a stream was nearly full, which it is only when its local
//     peer reads slowly.
//
// For a download the acceptor reports the first and the dialer the second.
// When both go up together, a local peer is slow and flow control does its
// job. When only the first goes up, senders wait although the receiving
// peers keep up: flow control costs speed.
//
//   - conduit.stream.inbox_bytes: what the inboxes hold now.
//   - conduit.stream.protocol_errors: streams that were reset because the
//     other side broke the protocol. It should stay at zero.
//
// Three more are about the hand-over to rsocket-go:
//
//   - conduit.stream.gate_wait: the time that senders waited for a slot of
//     the gate. It is how long the connection held the streams back, as
//     conduit.stream.credit_wait is how long the other side did.
//   - conduit.stream.left_behind: payloads that reactor-go had not passed on
//     to rsocket-go when their hand-over returned. The sender then makes
//     reactor-go deliver them.
//   - conduit.stream.left_behind_given_up: the times a sender gave up on
//     such a payload. It should stay at zero.
var streamMetrics = []streamMetricSpec{
	{
		name:        "conduit.stream.credit_wait",
		description: "Time that streams waited for flow-control credit from the other side, added up over the streams. The first wait of a stream is not counted",
		unit:        "s",
		kind:        streamMetricFloatCounter,
		floatValue:  func(s *streamStats) float64 { return s.creditWait.seconds() },
	},
	{
		name:        "conduit.stream.inbox_full",
		description: "Time that the inbox of a stream held three quarters of its window or more, added up over the streams",
		unit:        "s",
		kind:        streamMetricFloatCounter,
		floatValue:  func(s *streamStats) float64 { return s.inboxFull.seconds() },
	},
	{
		name:        "conduit.stream.inbox_bytes",
		description: "Bytes that have arrived for streams and are not yet written to their local connections",
		unit:        "By",
		kind:        streamMetricIntGauge,
		intValue:    func(s *streamStats) int64 { return s.inboxBytes.Load() },
	},
	{
		name:        "conduit.stream.protocol_errors",
		description: "Number of streams that were reset because the other side broke the flow-control protocol",
		unit:        "1",
		kind:        streamMetricIntCounter,
		intValue:    func(s *streamStats) int64 { return s.protocolErrors.Load() },
	},
	{
		name:        "conduit.stream.gate_wait",
		description: "Time that streams waited for a slot of the gate of their conduit before they handed data to rsocket-go, added up over the streams",
		unit:        "s",
		kind:        streamMetricFloatCounter,
		floatValue:  func(s *streamStats) float64 { return s.gateWait.seconds() },
	},
	{
		name:        "conduit.stream.left_behind",
		description: "Number of payloads that reactor-go had not passed on to rsocket-go when their hand-over returned",
		unit:        "1",
		kind:        streamMetricIntCounter,
		intValue:    func(s *streamStats) int64 { return s.leftBehind.Load() },
	},
	{
		name:        "conduit.stream.left_behind_given_up",
		description: "Number of times a stream gave up on a payload that reactor-go did not pass on to rsocket-go",
		unit:        "1",
		kind:        streamMetricIntCounter,
		intValue:    func(s *streamStats) int64 { return s.leftBehindGivenUp.Load() },
	},
}

func (m *Manager) registerStreamMetrics(meter metric.Meter) {
	var (
		instruments []metric.Observable
		observers   []func(metric.Observer, *streamStats, metric.MeasurementOption)
	)
	for _, spec := range streamMetrics {
		desc := metric.WithDescription(spec.description)
		unit := metric.WithUnit(spec.unit)
		var (
			inst    metric.Observable
			observe func(metric.Observer, *streamStats, metric.MeasurementOption)
			err     error
		)
		switch spec.kind {
		case streamMetricFloatCounter:
			var c metric.Float64ObservableCounter
			c, err = meter.Float64ObservableCounter(spec.name, desc, unit)
			inst = c
			read := spec.floatValue
			observe = func(obs metric.Observer, stats *streamStats, attrs metric.MeasurementOption) {
				obs.ObserveFloat64(c, read(stats), attrs)
			}
		case streamMetricIntCounter, streamMetricIntGauge:
			var i metric.Int64Observable
			if spec.kind == streamMetricIntGauge {
				i, err = meter.Int64ObservableGauge(spec.name, desc, unit)
			} else {
				i, err = meter.Int64ObservableCounter(spec.name, desc, unit)
			}
			inst = i
			read := spec.intValue
			observe = func(obs metric.Observer, stats *streamStats, attrs metric.MeasurementOption) {
				obs.ObserveInt64(i, read(stats), attrs)
			}
		}
		if err != nil {
			slog.ErrorContext(context.Background(), "Failed to create stream metric", "name", spec.name, "error", err)
			continue
		}
		instruments = append(instruments, inst)
		observers = append(observers, observe)
	}
	if len(instruments) == 0 {
		return
	}
	_, err := meter.RegisterCallback(func(ctx context.Context, obs metric.Observer) error {
		m.mu.RLock()
		all := make(map[streamLabels]*streamStats, len(m.streamStats))
		for labels, stats := range m.streamStats {
			all[labels] = stats
		}
		m.mu.RUnlock()
		for labels, stats := range all {
			attrs := metric.WithAttributes(labels.attributes()...)
			for _, observe := range observers {
				observe(obs, stats, attrs)
			}
		}
		return nil
	}, instruments...)
	if err != nil {
		slog.ErrorContext(context.Background(), "Failed to register the callback of the stream metrics", "error", err)
	}
}

func (m *Manager) registerMetrics(meter metric.Meter) {

	boundaries := []float64{1, 10, 60, 600, 3600, 86400, 604800}
	durationHistogram, err := meter.Float64Histogram(
		"conduit.duration",
		metric.WithDescription("Duration of the conduit connection"),
		metric.WithUnit("s"),
		metric.WithExplicitBucketBoundaries(boundaries...),
	)
	if err != nil {
		slog.ErrorContext(context.Background(), "Failed to create conduit.duration histogram", "error", err)
	} else {
		m.durationHistogram = durationHistogram
	}

	brokenCounter, err := meter.Int64Counter(
		"conduit.broken_count",
		metric.WithDescription("Number of broken conduits"),
		metric.WithUnit("1"),
	)
	if err != nil {
		slog.ErrorContext(context.Background(), "Failed to create conduit.broken_count counter", "error", err)
	} else {
		m.brokenCounter = brokenCounter
	}

	ageGauge, err := meter.Float64ObservableGauge(
		"conduit.age",
		metric.WithDescription("Current age of active conduits"),
		metric.WithUnit("s"),
	)
	if err != nil {
		slog.ErrorContext(context.Background(), "Failed to create conduit.age gauge", "error", err)
	}

	activeCounter, err := meter.Int64ObservableUpDownCounter(
		"conduit.active_count",
		metric.WithDescription("Number of active conduits, by dialer and by the DualConduit protocol version of the conduit"),
		metric.WithUnit("1"),
	)
	if err != nil {
		slog.ErrorContext(context.Background(), "Failed to create conduit.active_count counter", "error", err)
	}

	if ageGauge == nil || activeCounter == nil {
		return
	}

	_, err = meter.RegisterCallback(func(ctx context.Context, obs metric.Observer) error {
		type conduitInfo struct {
			id       string
			dialerID string
			age      float64
		}
		// activeGroup is the attribute set of one series of
		// conduit.active_count.
		type activeGroup struct {
			dialerID string
			protocol int32
		}
		var active []conduitInfo
		counts := make(map[activeGroup]int64)

		m.mu.RLock()
		for _, c := range m.conduits {
			// A conduit stays in the manager while it closes.
			if c.State() != StateActive {
				continue
			}
			var dialerID string
			if c.metadata != nil {
				dialerID = c.metadata.GetInstanceId()
			}
			counts[activeGroup{dialerID: dialerID, protocol: c.protocol}]++
			active = append(active, conduitInfo{
				id:       c.ID,
				dialerID: dialerID,
				age:      time.Since(c.startTime).Seconds(),
			})
		}
		m.mu.RUnlock()

		for group, count := range counts {
			obs.ObserveInt64(activeCounter, count, metric.WithAttributes(
				attribute.String("conduit.dialer_id", group.dialerID),
				// Keeps "conduit.peer_protocol" as a contract with dashboards and alerts.
				attribute.Int("conduit.peer_protocol", int(group.protocol)),
			))
		}

		for _, info := range active {
			obs.ObserveFloat64(ageGauge, info.age, metric.WithAttributes(attribute.String("conduit.dialer_id", info.dialerID)))
		}
		return nil
	}, ageGauge, activeCounter)
	if err != nil {
		slog.ErrorContext(context.Background(), "Failed to register metric callback", "error", err)
	}
}

// Add creates a new Conduit with the provided RSocket session and tracks it.
// The ctx acts as the parent context for the conduit. If this context is canceled,
// the conduit will automatically shut down and remove itself from the manager.
//
// Returns ErrAlreadyExists if a Conduit with the same ID already exists.
func (m *Manager) Add(ctx context.Context, id string, meta *dconpb.EstablishConduitRequest, rs rsocket.CloseableRSocket, beforeClose func(), openSpanContext trace.SpanContext, opts ...Option) (*Conduit, error) {
	m.mu.Lock()
	defer m.mu.Unlock()

	if _, ok := m.conduits[id]; ok {
		return nil, ErrAlreadyExists
	}

	// onRemove only untracks the conduit from the map. It is the last step
	// of closing the conduit, so it must not call Close().
	onRemove := func() {
		m.mu.Lock()
		delete(m.conduits, id)
		subs := make([]RemoveHandler, len(m.removeHandlers))
		copy(subs, m.removeHandlers)
		m.mu.Unlock()
		for _, sub := range subs {
			sub(id, meta)
		}
	}

	allOpts := make([]Option, 0, 2+len(opts))
	allOpts = append(allOpts, WithStreamWindow(m.streamWindow), withStreamMetrics(m.statsLocked(meta)))
	allOpts = append(allOpts, opts...)
	c := New(ctx, id, meta, rs, onRemove, beforeClose, openSpanContext, m.durationHistogram, m.brokenCounter, allOpts...)
	m.conduits[id] = c
	return c, nil
}

// Conduit retrieves a conduit by its unique ID. The conduit is ACTIVE or
// CLOSING, or CLOSED for the moment in which it leaves the manager.
func (m *Manager) Conduit(id string) (*Conduit, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()

	c, ok := m.conduits[id]
	if !ok {
		return nil, ErrNotFound
	}
	return c, nil
}

// Remove closes the conduit and returns when it is CLOSED. The conduit stays
// in the manager while it closes and leaves it as the last step of closing.
func (m *Manager) Remove(id string) {
	m.mu.RLock()
	c, ok := m.conduits[id]
	m.mu.RUnlock()

	if ok {
		c.Close()
	}
}

// SubscribeToRemove registers a handler that is called whenever a conduit is removed from the manager.
func (m *Manager) SubscribeToRemove(handler RemoveHandler) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.removeHandlers = append(m.removeHandlers, handler)
}

// Shutdown gracefully terminates all tracked conduits.
// c.Close() returns when the conduit is CLOSED and out of the map, so when
// Shutdown returns, none of the conduits that it found is left in the manager.
func (m *Manager) Shutdown() {
	m.mu.Lock()
	// Create a copy to prevent deadlock while iterating and closing.
	toClose := make([]*Conduit, 0, len(m.conduits))
	for _, c := range m.conduits {
		toClose = append(toClose, c)
	}
	m.mu.Unlock()

	for _, c := range toClose {
		c.Close()
	}
}
