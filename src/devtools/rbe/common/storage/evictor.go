package storage

import (
	"context"
	"errors"
	"fmt"
	"math/big"
	"math/rand"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	log "github.com/golang/glog"
	"github.com/google/device-infra/src/devtools/rbe/common/monitoring"
)

// EvictorConfig holds configuration parameters for the storage evictor.
type EvictorConfig struct {
	// MinFreeSpace is the threshold below which eviction triggers (e.g. "15%" or "400gb").
	MinFreeSpace string
	// TargetFreeSpace is the threshold at which eviction concludes (e.g. "25%" or "800gb").
	TargetFreeSpace string
	// ReservedSpaceGB is a fixed storage buffer (in GB) excluded from cache space calculations.
	ReservedSpaceGB int64
	// CheckInterval is the polling interval for disk capacity checks.
	CheckInterval time.Duration
	// SampleBuckets is the number of random leaf directories sampled to estimate cutoff age.
	// For TrimWith it is the least number read before anything is evicted.
	SampleBuckets int
	// BatchSize is the number of unlinks per worker before pausing for
	// BatchDelay (cooperative I/O pacing), and the aggregate number of unlinks
	// across all workers between free-space (statfs) target checks.
	BatchSize int
	// BatchDelay is the per-worker cooperative pause duration after each
	// BatchSize unlinks.
	BatchDelay time.Duration
	// Workers is the number of concurrent workers scanning and unlinking leaf
	// buckets during an eviction pass (clamped to [1, 16]). Non-positive values
	// default to 1. Parallel workers improve sweep throughput on filesystems
	// with per-allocation-group locking such as XFS.
	Workers int
	// LazyTouchInterval is the minimum age before touch updates mtime on read hit.
	LazyTouchInterval time.Duration
	// MinBlobAge is the grace period protecting newly written/renamed blobs from eviction.
	MinBlobAge time.Duration
	// EmergencyLargeBlobFirst makes a flight that starts below 5% effective
	// free space unlink every eligible blob larger than 50 MB, regardless of
	// age, in addition to the blobs older than the sampled cutoff.
	//
	// That frees space fastest on a large dedicated cache such as casproxy's.
	// On a small cache it throws away the hottest large blobs, such as device
	// images, so it is opt-in: DefaultEvictorConfig enables it, and the zero
	// value leaves it off.
	EmergencyLargeBlobFirst bool
}

// DefaultEvictorConfig returns the default configuration for the storage evictor per the design doc.
func DefaultEvictorConfig() EvictorConfig {
	return EvictorConfig{
		MinFreeSpace:            "15%",
		TargetFreeSpace:         "25%",
		ReservedSpaceGB:         100,
		CheckInterval:           1 * time.Minute,
		SampleBuckets:           64,
		BatchSize:               500,
		BatchDelay:              1 * time.Millisecond,
		Workers:                 1,
		LazyTouchInterval:       4 * time.Hour,
		MinBlobAge:              10 * time.Minute,
		EmergencyLargeBlobFirst: true,
	}
}

// SpaceThreshold represents a parsed storage threshold (either percentage or fixed byte size).
type SpaceThreshold struct {
	IsPercent bool
	Percent   float64
	Bytes     int64
}

// spaceUnits maps each size unit ParseSpaceThreshold accepts, in lower case,
// to its size in bytes. Every unit is binary: "gb" means GiB, as it always
// has here.
var spaceUnits = map[string]int64{
	"b": 1,
	"k": 1 << 10, "kb": 1 << 10, "kib": 1 << 10,
	"m": 1 << 20, "mb": 1 << 20, "mib": 1 << 20,
	"g": 1 << 30, "gb": 1 << 30, "gib": 1 << 30,
	"t": 1 << 40, "tb": 1 << 40, "tib": 1 << 40,
}

// The three shapes of a space threshold. Only ASCII digits and letters
// match, so signs, exponents, hex, NaN and Inf are all rejected by shape
// before any number is converted.
var (
	bareBytesPattern = regexp.MustCompile(`^[0-9]+$`)
	percentPattern   = regexp.MustCompile(`^([0-9]+(?:\.[0-9]+)?)\s*%$`)
	sizePattern      = regexp.MustCompile(`^([0-9]+(?:\.[0-9]+)?)\s*([A-Za-z]+)$`)
)

// spaceThresholdFormat describes the accepted format in error messages.
const spaceThresholdFormat = `want a byte count such as "1073741824", a size such as "10gb" or "1.5tib", or a percentage such as "20%"`

// ParseSpaceThreshold parses a free-space threshold. It is the one format
// for the free-space watermarks of casproxy, casdownloader and Tradefed,
// whose SpaceThreshold mirrors it; the table in spacethreshold_test.go is
// shared with Tradefed's tests. Leading and trailing whitespace is ignored.
//
// A threshold is one of:
//   - A byte count: a non-negative integer, such as "1073741824".
//   - A size: a number and a unit, such as "400gb", "1.5 TiB" or "1048576b".
//     The units are b, k, kb, kib, m, mb, mib, g, gb, gib, t, tb and tib,
//     in any case, and all are binary: "1gb" is 1073741824 bytes. The
//     number may have a fractional part, except with b; the size is
//     truncated to whole bytes.
//   - A percentage of the volume from 0 to 100: a number and "%", such as
//     "20%", "12.5%" or "20 %".
//
// Anything else is rejected, including negative numbers, a leading "+", a
// number with a fractional part but no unit or the unit b (such as "1.5" or
// "1.5b"), exponents, NaN, Inf, hex, unknown units, and sizes too large for
// an int64.
//
// String formats a threshold back in canonical form.
func ParseSpaceThreshold(s string) (SpaceThreshold, error) {
	trimmed := strings.TrimSpace(s)
	if trimmed == "" {
		return SpaceThreshold{}, fmt.Errorf("empty space threshold: %s", spaceThresholdFormat)
	}

	if bareBytesPattern.MatchString(trimmed) {
		n, err := strconv.ParseInt(trimmed, 10, 64)
		if err != nil {
			return SpaceThreshold{}, fmt.Errorf("invalid space threshold %q: too many bytes", s)
		}
		return SpaceThreshold{Bytes: n}, nil
	}

	if m := percentPattern.FindStringSubmatch(trimmed); m != nil {
		p, err := strconv.ParseFloat(m[1], 64)
		if err != nil || p > 100 {
			return SpaceThreshold{}, fmt.Errorf("invalid space threshold %q: a percentage must be between 0%% and 100%%", s)
		}
		return SpaceThreshold{IsPercent: true, Percent: p}, nil
	}

	if m := sizePattern.FindStringSubmatch(trimmed); m != nil {
		unit, ok := spaceUnits[strings.ToLower(m[2])]
		if !ok {
			return SpaceThreshold{}, fmt.Errorf("invalid space threshold %q: unknown unit %q; want b, k, kb, kib, m, mb, mib, g, gb, gib, t, tb or tib", s, m[2])
		}
		if unit == 1 && strings.Contains(m[1], ".") {
			return SpaceThreshold{}, fmt.Errorf("invalid space threshold %q: a number of bytes must be whole", s)
		}
		n, ok := scaleToBytes(m[1], unit)
		if !ok {
			return SpaceThreshold{}, fmt.Errorf("invalid space threshold %q: too many bytes", s)
		}
		return SpaceThreshold{Bytes: n}, nil
	}

	return SpaceThreshold{}, fmt.Errorf("invalid space threshold %q: %s", s, spaceThresholdFormat)
}

// scaleToBytes returns the non-negative decimal number num times unit,
// truncated to an integer, and false if that does not fit in an int64. It
// computes exactly, so neither a long fraction nor a large size loses
// precision the way a float64 would.
func scaleToBytes(num string, unit int64) (int64, bool) {
	r, ok := new(big.Rat).SetString(num)
	if !ok {
		return 0, false
	}
	r.Mul(r, new(big.Rat).SetInt64(unit))
	n := new(big.Int).Quo(r.Num(), r.Denom())
	if !n.IsInt64() {
		return 0, false
	}
	return n.Int64(), true
}

// String returns t in canonical form: a bare byte count such as
// "10737418240", or a percentage such as "20%" or "12.5%". This is the form
// to pass from one component to another: ParseSpaceThreshold reads it back
// as t for any t it returned.
func (t SpaceThreshold) String() string {
	if t.IsPercent {
		return strconv.FormatFloat(t.Percent, 'f', -1, 64) + "%"
	}
	return strconv.FormatInt(t.Bytes, 10)
}

// StringWithUnit is like String, but gives a byte count the unit "b", such
// as "10737418240b". Releases before b/572891754 reject a bare byte count,
// so this is the form to save in a file that one of them may read.
func (t SpaceThreshold) StringWithUnit() string {
	if t.IsPercent {
		return t.String()
	}
	return t.String() + "b"
}

// Evaluate computes the concrete byte threshold given the effective total volume capacity.
func (t SpaceThreshold) Evaluate(effectiveTotalBytes int64) int64 {
	if t.IsPercent {
		return int64(float64(effectiveTotalBytes) * (t.Percent / 100.0))
	}
	return t.Bytes
}

// DiskStats represents total and available bytes on the storage filesystem.
type DiskStats struct {
	TotalBytes int64
	FreeBytes  int64
}

// StatfsFunc defines a function signature for querying filesystem capacity metrics.
type StatfsFunc func(path string) (DiskStats, error)

// RealStatfs queries live disk capacity using the POSIX statfs syscall.
func RealStatfs(path string) (DiskStats, error) {
	var stat syscall.Statfs_t
	if err := syscall.Statfs(path, &stat); err != nil {
		return DiskStats{}, err
	}
	total := int64(stat.Blocks) * int64(stat.Bsize)
	free := int64(stat.Bavail) * int64(stat.Bsize)
	return DiskStats{TotalBytes: total, FreeBytes: free}, nil
}

// ComputeEffectiveSpace calculates effective total and free space after deducting the reserved storage buffer.
func ComputeEffectiveSpace(stats DiskStats, reservedBytes int64) (effectiveTotal int64, effectiveFree int64, freePct float64) {
	effectiveTotal = stats.TotalBytes - reservedBytes
	if effectiveTotal < 1 {
		effectiveTotal = 1
	}
	effectiveFree = stats.FreeBytes - reservedBytes
	if effectiveFree < 0 {
		effectiveFree = 0
	}
	freePct = (float64(effectiveFree) / float64(effectiveTotal)) * 100.0
	return
}

// isCandidateBlob checks whether a directory entry represents a valid, non-temporary CAS blob.
// It filters out temporary files (starting with '.' or non-64 hex length) and subdirectories in O(1).
func isCandidateBlob(name string, isDir bool) bool {
	return !isDir && len(name) == 64 && name[0] != '.'
}

// isTempFile reports whether a leaf-bucket directory entry is a temporary
// staging file created by Storage (.tmp.<hash>.<epoch>.<seq>).
func isTempFile(name string, isDir bool) bool {
	return !isDir && strings.HasPrefix(name, ".tmp.")
}

// isStaleTemp reports whether a temporary staging file's modification time is
// old enough to treat it as abandoned by a crashed or killed process.
func isStaleTemp(modTime, now time.Time, staleAge time.Duration) bool {
	return now.Sub(modTime) >= staleAge
}

// isBlobEligible checks whether a candidate blob has exceeded the grace period without locking.
func isBlobEligible(modTime time.Time, now time.Time, minBlobAge time.Duration) bool {
	return now.Sub(modTime) >= minBlobAge
}

// isLinkedElsewhere reports whether a blob's inode has names outside the cache.
//
// Every name of an inode pins its bytes, so unlinking the cache's name for a
// blob that a workspace also links reclaims nothing: the space comes back only
// when the last name goes. Such names are routine, not exotic. casdownloader
// ingests a download by linking it into the cache and serves a hit by linking
// the blob out, so every blob of an artifact still in use has at least two.
//
// Evicting such a blob is pure loss. It frees no bytes, yet the next consumer
// misses and downloads it again, and under pressure the evictor would keep
// unlinking in-use blobs without ever reaching its target. The evictor
// therefore leaves these blobs alone until their other names are gone.
//
// A blob whose link count cannot be determined is treated as unshared, which
// is how the evictor behaved before it considered link counts.
func isLinkedElsewhere(info os.FileInfo) bool {
	st, ok := info.Sys().(*syscall.Stat_t)
	return ok && st.Nlink > 1
}

// EvictionStats holds runtime metrics and history of storage eviction passes.
type EvictionStats struct {
	IsEvicting          bool
	LastEvictionTime    time.Time
	LastDuration        time.Duration
	LastReclaimedBytes  int64
	LastEvictedFiles    int64
	TotalEvictionRuns   int64
	TotalReclaimedBytes int64
	TotalEvictedFiles   int64
	// LastSkippedLinkedFiles and LastSkippedLinkedBytes count blobs the last
	// flight would have evicted but left in place because other names still
	// pin their bytes (see isLinkedElsewhere). Bytes held this way cannot be
	// reclaimed by eviction at all, so a large value explains a flight that
	// fell short of its target.
	LastSkippedLinkedFiles int64
	LastSkippedLinkedBytes int64
}

// Evictor manages disk space monitoring and probabilistic LRU cache eviction.
type Evictor struct {
	rootDir         string
	config          EvictorConfig
	minThreshold    SpaceThreshold
	targetThreshold SpaceThreshold
	reservedBytes   int64
	statfs          StatfsFunc

	// layout lists the buckets the evictor samples and walks. It is nil
	// until a Storage adopts the evictor; see bucketLayout.
	layout Layout

	configMu sync.RWMutex

	isEvicting   atomic.Bool
	stopOnce     sync.Once
	stopChan     chan struct{}
	doneChan     chan struct{}
	maxAgeDays   int
	staleTempAge time.Duration

	statsMu             sync.RWMutex
	lastEvictionTime    time.Time
	lastDuration        time.Duration
	lastReclaimedBytes  int64
	lastEvictedFiles    int64
	totalEvictionRuns   int64
	totalReclaimedBytes int64
	totalEvictedFiles   int64

	lastSkippedLinkedFiles int64
	lastSkippedLinkedBytes int64

	randMu sync.Mutex
	rand   *rand.Rand
}

// NewEvictor creates and initializes a new Evictor.
func NewEvictor(rootDir string, cfg EvictorConfig, statfs StatfsFunc) (*Evictor, error) {
	minThresh, err := ParseSpaceThreshold(cfg.MinFreeSpace)
	if err != nil {
		return nil, fmt.Errorf("invalid min-free-space: %w", err)
	}

	targetThresh, err := ParseSpaceThreshold(cfg.TargetFreeSpace)
	if err != nil {
		return nil, fmt.Errorf("invalid target-free-space: %w", err)
	}

	if statfs == nil {
		statfs = RealStatfs
	}

	if cfg.CheckInterval <= 0 {
		cfg.CheckInterval = 1 * time.Minute
	}
	if cfg.SampleBuckets <= 0 {
		cfg.SampleBuckets = 64
	} else if cfg.SampleBuckets < minSampleBuckets {
		cfg.SampleBuckets = minSampleBuckets
	} else if cfg.SampleBuckets > maxSampleBuckets {
		cfg.SampleBuckets = maxSampleBuckets
	}
	if cfg.BatchSize <= 0 {
		cfg.BatchSize = 500
	} else if cfg.BatchSize < minBatchSize {
		cfg.BatchSize = minBatchSize
	} else if cfg.BatchSize > maxBatchSize {
		cfg.BatchSize = maxBatchSize
	}
	if cfg.BatchDelay <= 0 {
		cfg.BatchDelay = 1 * time.Millisecond
	} else if cfg.BatchDelay < minBatchDelay {
		cfg.BatchDelay = minBatchDelay
	} else if cfg.BatchDelay > maxBatchDelay {
		cfg.BatchDelay = maxBatchDelay
	}
	cfg.Workers = clampWorkers(cfg.Workers)
	if cfg.LazyTouchInterval <= 0 {
		cfg.LazyTouchInterval = 4 * time.Hour
	}
	if cfg.MinBlobAge <= 0 {
		cfg.MinBlobAge = 10 * time.Minute
	}

	return &Evictor{
		rootDir:         rootDir,
		config:          cfg,
		minThreshold:    minThresh,
		targetThreshold: targetThresh,
		reservedBytes:   cfg.ReservedSpaceGB * 1024 * 1024 * 1024,
		statfs:          statfs,
		maxAgeDays:      defaultMaxAgeDays,
		staleTempAge:    defaultStaleTempAge,
		stopChan:        make(chan struct{}),
		doneChan:        make(chan struct{}),
		rand:            rand.New(rand.NewSource(time.Now().UnixNano())),
	}, nil
}

// Start launches the background eviction ticker loop.
func (e *Evictor) Start(ctx context.Context) {
	go e.run(ctx)
}

// Stop stops the background eviction loop and waits for any in-flight iteration to complete.
// It is thread-safe and can be called reentrantly or concurrently by multiple goroutines.
func (e *Evictor) Stop() {
	e.stopOnce.Do(func() {
		close(e.stopChan)
	})
	<-e.doneChan
}

// run executes the periodic polling loop.
func (e *Evictor) run(ctx context.Context) {
	defer close(e.doneChan)
	e.configMu.RLock()
	interval := e.config.CheckInterval
	e.configMu.RUnlock()

	ticker := time.NewTicker(interval)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return
		case <-e.stopChan:
			return
		case <-ticker.C:
			e.checkAndEvict(ctx)

			// Check if CheckInterval was updated and reset ticker for subsequent cycles.
			e.configMu.RLock()
			desired := e.config.CheckInterval
			e.configMu.RUnlock()
			if desired <= 0 {
				desired = 1 * time.Minute
			}
			if desired != interval {
				ticker.Reset(desired)
				interval = desired
			}
		}
	}
}

// snapshotConfig captures an immutable point-in-time snapshot of the evictor's
// configuration for an eviction flight, with thresholds pre-calculated into concrete byte scalars.
type snapshotConfig struct {
	minFreeBytes            int64
	targetFreeBytes         int64
	minBlobAge              time.Duration
	sampleBuckets           int
	batchSize               int
	batchDelay              time.Duration
	workers                 int
	reservedBytes           int64
	emergencyLargeBlobFirst bool
}

func (e *Evictor) snapshot(stats ...DiskStats) snapshotConfig {
	var st DiskStats
	if len(stats) > 0 {
		st = stats[0]
	} else if e.statfs != nil {
		var err error
		st, err = e.statfs(e.rootDir)
		if err != nil {
			st = DiskStats{TotalBytes: 1000 * 1024 * 1024 * 1024, FreeBytes: 500 * 1024 * 1024 * 1024}
		}
	}

	e.configMu.RLock()
	defer e.configMu.RUnlock()

	effectiveTotal, _, _ := ComputeEffectiveSpace(st, e.reservedBytes)
	return snapshotConfig{
		minFreeBytes:            e.minThreshold.Evaluate(effectiveTotal),
		targetFreeBytes:         e.targetThreshold.Evaluate(effectiveTotal),
		minBlobAge:              e.config.MinBlobAge,
		sampleBuckets:           e.config.SampleBuckets,
		batchSize:               e.config.BatchSize,
		batchDelay:              e.config.BatchDelay,
		workers:                 e.config.Workers,
		reservedBytes:           e.reservedBytes,
		emergencyLargeBlobFirst: e.config.EmergencyLargeBlobFirst,
	}
}

// evictionFlight encapsulates the execution of a single eviction run.
// It is ephemeral and scoped to the goroutine performing the flight, guaranteeing that
// all phases operate consistently on the same immutable configuration snapshot.
type evictionFlight struct {
	e   *Evictor
	cfg snapshotConfig

	// exitIfUnreachable makes the flight stop after sampling, without
	// walking the buckets, when the sample shows that nothing can be
	// reclaimed. Only the one-shot path sets it, so casproxy's background
	// flights behave exactly as before.
	exitIfUnreachable bool

	// stopAtReclaimTarget makes the flight also stop once it has unlinked
	// the bytes it was short of TargetFreeSpace when it started, rather than
	// only when a periodic statfs shows the target reached. Only Trim sets
	// it, so casproxy's flights behave exactly as before.
	stopAtReclaimTarget bool
	// reclaimGoal is that shortfall, set by execute when stopAtReclaimTarget
	// is set. Zero means no byte goal.
	reclaimGoal int64

	// minReclaim raises the bytes the flight sets out to reclaim to at least
	// this much, even when free space is already at TargetFreeSpace: the
	// excess of the cache over its cap. The flight then also stops on free
	// space only once free space has grown by that much. Only TrimWith sets
	// it, so casproxy's flights behave exactly as before.
	minReclaim int64
	// progressive, if set, holds the buckets TrimWith's pass has already
	// read, and the flight takes its cutoff age from them instead of
	// sampling again. Only TrimWith sets it.
	progressive *progressiveSample

	// sample is the histogram the flight's cutoff age came from.
	sample sampleStats

	// skippedLinkedFiles and skippedLinkedBytes count the blobs evictStream
	// selected but left in place because isLinkedElsewhere reported them.
	skippedLinkedFiles int64
	skippedLinkedBytes int64

	// reapedTempFiles and reapedTempBytes count the stale .tmp.* files
	// evictStream unlinked during the pass.
	reapedTempFiles int64
	reapedTempBytes int64
}

func (e *Evictor) newFlight(cfg snapshotConfig) *evictionFlight {
	return &evictionFlight{e: e, cfg: cfg}
}

// isEligible checks whether a candidate blob has exceeded the grace period using the flight snapshot.
func (f *evictionFlight) isEligible(modTime, now time.Time) bool {
	return isBlobEligible(modTime, now, f.cfg.minBlobAge)
}

// checkAndEvict is the background loop's entry point. It delegates to
// EvictIfNeeded and discards the outcome, which the loop has no use for.
func (e *Evictor) checkAndEvict(ctx context.Context) {
	_, _, _ = e.EvictIfNeeded(ctx)
}

// EvictOnce executes a single eviction flight to restore free space above TargetFreeSpace.
// It is thread-safe and protected by an atomic single-flight gate.
func (e *Evictor) EvictOnce(ctx context.Context) (reclaimedBytes int64, filesDeleted int, err error) {
	stats, err := e.statfs(e.rootDir)
	if err != nil {
		return 0, 0, fmt.Errorf("statfs failed: %w", err)
	}
	flight := e.newFlight(e.snapshot(stats))
	return flight.run(ctx)
}

// flightResult is what one flight did. outcome is one of the TrimOutcome
// constants.
type flightResult struct {
	outcome            string
	reclaimed          int64
	deleted            int
	skippedLinkedBytes int64
	err                error
}

// run executes the flight and reports it as the tuple the background loop
// and EvictOnce have always returned.
func (f *evictionFlight) run(ctx context.Context) (reclaimedBytes int64, filesDeleted int, err error) {
	r := f.execute(ctx)
	return r.reclaimed, r.deleted, r.err
}

func (f *evictionFlight) execute(ctx context.Context) flightResult {
	e := f.e
	// Single-Flight Gate: ensure only one eviction flight runs at any given time.
	if !e.isEvicting.CompareAndSwap(false, true) {
		return flightResult{outcome: TrimOutcomeBusy} // Another eviction flight is already active
	}
	defer e.isEvicting.Store(false)

	startTime := time.Now()
	stats, err := e.statfs(e.rootDir)
	if err != nil {
		monitoring.RecordEvictionRun("error", 0, 0, time.Since(startTime))
		return flightResult{outcome: TrimOutcomeError, err: fmt.Errorf("statfs failed: %w", err)}
	}

	effectiveTotal, effectiveFree, freePct := ComputeEffectiveSpace(stats, f.cfg.reservedBytes)
	monitoring.RecordStorageUsage(effectiveTotal, effectiveFree)

	// With minReclaim zero, as on every path but TrimWith's, need is
	// TargetFreeSpace - free, and the flight is a noop exactly when free
	// space has reached the target.
	targetReclaimBytes := max(f.cfg.targetFreeBytes-effectiveFree, f.minReclaim)
	if targetReclaimBytes <= 0 {
		monitoring.RecordEvictionRun("noop", 0, 0, time.Since(startTime))
		return flightResult{outcome: TrimOutcomeNoop} // Already sufficient space
	}
	// The free space at which the flight stops: TargetFreeSpace, unless
	// minReclaim asks for more.
	stopFreeBytes := effectiveFree + targetReclaimBytes

	if f.stopAtReclaimTarget {
		f.reclaimGoal = targetReclaimBytes
	}
	emergencyMode := f.cfg.emergencyLargeBlobFirst && freePct < 5.0

	// 1. Estimate cutoff age from random bucket sampling
	var cutoff time.Time
	if f.progressive != nil {
		f.sample = f.progressive.stats
		cutoff = f.progressive.cutoff(ctx, targetReclaimBytes)
	} else {
		cutoff = f.estimateCutoffAge(ctx, effectiveTotal, effectiveFree, targetReclaimBytes)
	}

	if f.exitIfUnreachable && f.sample.unreachable() {
		log.InfoContextf(ctx, "Storage eviction flight exiting early: all %d candidate blobs in %d sampled buckets are pinned by other links (%d, %.2f GB) or within the %v grace period (%d), so eviction cannot reach the target.",
			f.sample.pinnedCount+f.sample.youngCount, f.sample.bucketCount, f.sample.pinnedCount, float64(f.sample.pinnedBytes)/gib, f.cfg.minBlobAge, f.sample.youngCount)
		monitoring.RecordEvictionRun("noop", 0, 0, time.Since(startTime))
		return flightResult{outcome: TrimOutcomeNoop, skippedLinkedBytes: f.sample.pinnedBytes}
	}

	// 2. Perform lock-free paced streaming unlinks across sharded leaf buckets
	reclaimedBytes, filesDeleted, err := f.evictStream(ctx, cutoff, stopFreeBytes, emergencyMode)
	duration := time.Since(startTime)

	evictionStatus := "evicted"
	if err != nil {
		evictionStatus = "error"
	}
	monitoring.RecordEvictionRun(evictionStatus, reclaimedBytes, int64(filesDeleted), duration)

	e.statsMu.Lock()
	e.lastEvictionTime = startTime
	e.lastDuration = duration
	e.lastReclaimedBytes = reclaimedBytes
	e.lastEvictedFiles = int64(filesDeleted)
	e.totalEvictionRuns++
	e.totalReclaimedBytes += reclaimedBytes
	e.totalEvictedFiles += int64(filesDeleted)
	e.lastSkippedLinkedFiles = f.skippedLinkedFiles
	e.lastSkippedLinkedBytes = f.skippedLinkedBytes
	e.statsMu.Unlock()

	outcome := TrimOutcomeEvicted
	switch {
	case errors.Is(err, context.DeadlineExceeded):
		outcome = TrimOutcomeTimedOut
	case err != nil:
		outcome = TrimOutcomeError
	}
	return flightResult{
		outcome:            outcome,
		reclaimed:          reclaimedBytes,
		deleted:            filesDeleted,
		skippedLinkedBytes: f.skippedLinkedBytes,
		err:                err,
	}
}

// Stats returns a copy of eviction runtime metrics.
func (e *Evictor) Stats() EvictionStats {
	e.statsMu.RLock()
	defer e.statsMu.RUnlock()
	return EvictionStats{
		IsEvicting:          e.isEvicting.Load(),
		LastEvictionTime:    e.lastEvictionTime,
		LastDuration:        e.lastDuration,
		LastReclaimedBytes:  e.lastReclaimedBytes,
		LastEvictedFiles:    e.lastEvictedFiles,
		TotalEvictionRuns:   e.totalEvictionRuns,
		TotalReclaimedBytes: e.totalReclaimedBytes,
		TotalEvictedFiles:   e.totalEvictedFiles,

		LastSkippedLinkedFiles: e.lastSkippedLinkedFiles,
		LastSkippedLinkedBytes: e.lastSkippedLinkedBytes,
	}
}

// Config returns the active evictor configuration.
func (e *Evictor) Config() EvictorConfig {
	e.configMu.RLock()
	defer e.configMu.RUnlock()
	return e.config
}

// UpdateConfig dynamically updates the evictor configuration at runtime.
//
// The watermarks must be within FlexibleWatermarkBounds, checked as
// CheckWatermarks does against this evictor's volume and the new
// ReservedSpaceGB, so a byte count and a percentage are compared too.
// Otherwise UpdateConfig returns an error and keeps the old configuration.
// Only casproxy updates a running evictor, from its admin endpoint, and these
// are its bounds.
func (e *Evictor) UpdateConfig(newCfg EvictorConfig) error {
	minThresh, err := ParseSpaceThreshold(newCfg.MinFreeSpace)
	if err != nil {
		return fmt.Errorf("invalid min-free-space: %w", err)
	}

	targetThresh, err := ParseSpaceThreshold(newCfg.TargetFreeSpace)
	if err != nil {
		return fmt.Errorf("invalid target-free-space: %w", err)
	}

	warnings, err := CheckWatermarks(newCfg, e.rootDir, e.statfs, FlexibleWatermarkBounds)
	for _, w := range warnings {
		log.Warningf("Evictor config update: %s", w)
	}
	if err != nil {
		return err
	}

	if newCfg.CheckInterval <= 0 {
		newCfg.CheckInterval = 1 * time.Minute
	}
	if newCfg.SampleBuckets <= 0 {
		newCfg.SampleBuckets = 64
	} else if newCfg.SampleBuckets < minSampleBuckets {
		newCfg.SampleBuckets = minSampleBuckets
	} else if newCfg.SampleBuckets > maxSampleBuckets {
		newCfg.SampleBuckets = maxSampleBuckets
	}
	if newCfg.BatchSize <= 0 {
		newCfg.BatchSize = 500
	} else if newCfg.BatchSize < minBatchSize {
		newCfg.BatchSize = minBatchSize
	} else if newCfg.BatchSize > maxBatchSize {
		newCfg.BatchSize = maxBatchSize
	}
	if newCfg.BatchDelay <= 0 {
		newCfg.BatchDelay = 1 * time.Millisecond
	} else if newCfg.BatchDelay < minBatchDelay {
		newCfg.BatchDelay = minBatchDelay
	} else if newCfg.BatchDelay > maxBatchDelay {
		newCfg.BatchDelay = maxBatchDelay
	}
	newCfg.Workers = clampWorkers(newCfg.Workers)
	if newCfg.LazyTouchInterval <= 0 {
		newCfg.LazyTouchInterval = 4 * time.Hour
	}
	if newCfg.MinBlobAge <= 0 {
		newCfg.MinBlobAge = 10 * time.Minute
	}

	reservedBytes := newCfg.ReservedSpaceGB * 1024 * 1024 * 1024

	e.configMu.Lock()
	e.config = newCfg
	e.minThreshold = minThresh
	e.targetThreshold = targetThresh
	e.reservedBytes = reservedBytes
	e.configMu.Unlock()

	return nil
}

const (
	// defaultMaxAgeDays defines the initial tracking horizon for the age histogram (60 days).
	defaultMaxAgeDays = 60
	// maxAllowedAgeDays defines the upper ceiling for automatic horizon adjustments (365 days).
	maxAllowedAgeDays = 365
	// emergencyBlobSizeThreshold defines the minimum size (50MB) for blobs prioritized during emergency eviction.
	emergencyBlobSizeThreshold = 50 * 1024 * 1024

	// minSampleBuckets and maxSampleBuckets define the safe operational range for histogram sampling.
	minSampleBuckets = 16
	maxSampleBuckets = 64

	// minBatchSize and maxBatchSize define the safe range of unlinks per
	// worker batch (and aggregate unlinks between statfs target checks).
	minBatchSize = 200
	maxBatchSize = 2000

	// minBatchDelay and maxBatchDelay define the safe range of per-worker
	// cooperative sleep pauses.
	minBatchDelay = 500 * time.Microsecond
	maxBatchDelay = 2 * time.Millisecond

	// DefaultXFSEvictionWorkers is the default eviction worker concurrency for
	// dedicated caches backed by XFS, where allocation groups allow concurrent
	// leaf-bucket scans and unlinks without global inode/journal lock contention.
	DefaultXFSEvictionWorkers = 4

	// minWorkers and maxWorkers define the safe range for parallel eviction workers.
	minWorkers = 1
	maxWorkers = 16

	// defaultStaleTempAge is the minimum age a .tmp.* file in a leaf bucket must
	// reach before the evictor treats it as abandoned by a crashed or killed
	// process and unlinks it. One hour sits well above casproxy's 5-minute
	// upstream fetch timeout and any local copy while still reclaiming orphaned
	// partials promptly.
	defaultStaleTempAge = 1 * time.Hour

	// gib is bytes in a GiB, used for log formatting.
	gib = 1024.0 * 1024.0 * 1024.0
)

func (e *Evictor) effectiveStaleTempAge() time.Duration {
	if e.staleTempAge > 0 {
		return e.staleTempAge
	}
	return defaultStaleTempAge
}

// clampWorkers constrains worker concurrency to [minWorkers, maxWorkers],
// defaulting non-positive values to minWorkers.
func clampWorkers(n int) int {
	if n <= minWorkers {
		return minWorkers
	}
	if n > maxWorkers {
		return maxWorkers
	}
	return n
}

// readBucketEntries reads all directory entries from a leaf bucket without
// sorting them. Unlike os.ReadDir, skipping the sort avoids O(n log n) string
// comparisons across millions of 64-char hex filenames while preserving d_type
// metadata from getdents64.
func readBucketEntries(path string) ([]os.DirEntry, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	return f.ReadDir(-1)
}

// sampleStats holds aggregated metrics from histogram sampling.
type sampleStats struct {
	histogram   []int64
	totalBytes  int64
	totalCount  int
	maxDays     int
	bucketCount int
	duration    time.Duration

	// youngCount counts the candidate blobs left out of the histogram
	// because they are still inside the MinBlobAge grace period, and
	// pinnedCount and pinnedBytes those left out because other names pin
	// them (see isLinkedElsewhere).
	youngCount  int
	pinnedCount int
	pinnedBytes int64

	// staleTempCount counts abandoned .tmp.* files old enough to be reaped
	// during eviction. Kept separate from totalCount/totalBytes/blobBytes so
	// cache size and age-histogram estimates stay strictly blob-based while
	// unreachable() knows eviction can still reclaim space.
	staleTempCount int

	// blobBytes is the size of every candidate blob read, including the
	// young and pinned ones: what the sampled buckets hold of the cache.
	blobBytes int64
}

// newSampleStats returns an empty sample whose histogram spans maxDays, or
// defaultMaxAgeDays if maxDays is not positive.
func newSampleStats(maxDays int) sampleStats {
	if maxDays <= 0 {
		maxDays = defaultMaxAgeDays
	}
	return sampleStats{histogram: make([]int64, maxDays*24+1), maxDays: maxDays}
}

// unreachable reports whether the sample shows that eviction cannot make
// progress: the sampled buckets held candidate blobs, but every one of them
// was pinned or still in its grace period, and no stale temp files were found.
// An empty sample proves nothing, so it is not unreachable.
func (s sampleStats) unreachable() bool {
	return s.totalCount == 0 && s.staleTempCount == 0 && s.youngCount+s.pinnedCount > 0
}

// estimateCutoffAge samples K random leaf buckets to construct an age histogram and derive T_cutoff.
func (f *evictionFlight) estimateCutoffAge(ctx context.Context, effectiveTotal, effectiveFree, targetReclaimBytes int64) time.Time {
	now := time.Now()
	minBlobAge := f.cfg.minBlobAge

	stats := f.buildAgeHistogram(now)
	f.sample = stats

	// Fallback to MinBlobAge grace period if no candidate samples were found in sampled buckets.
	if stats.totalBytes == 0 || stats.totalCount == 0 {
		log.InfoContextf(ctx, "Storage eviction histogram sampling: 0 candidate samples found across %d buckets (scan took %v). Falling back to MinBlobAge cutoff (%v)",
			stats.bucketCount, stats.duration, now.Add(-minBlobAge))
		return now.Add(-minBlobAge)
	}

	cutoff, cutoffHours := f.deriveCutoffAge(stats, effectiveTotal, effectiveFree, targetReclaimBytes, now)
	f.e.logAndAdjustHorizon(ctx, stats, cutoff, cutoffHours)
	return cutoff
}

// buildAgeHistogram walks sampled leaf buckets and bins candidate blob sizes by age.
func (f *evictionFlight) buildAgeHistogram(now time.Time) sampleStats {
	start := time.Now()
	stats := newSampleStats(f.e.maxAgeDays)
	staleTempAge := f.e.effectiveStaleTempAge()
	for _, bPath := range f.e.pickRandomBuckets(f.cfg.sampleBuckets) {
		stats.addBucket(bPath, now, f.cfg.minBlobAge, staleTempAge)
	}
	stats.duration = time.Since(start)
	return stats
}

// addBucket reads the leaf bucket at path into the sample, binning the size
// of each candidate blob by its age at now and counting stale .tmp.* files
// older than staleTempAge. A bucket that cannot be read still counts as
// sampled, and adds nothing.
func (s *sampleStats) addBucket(path string, now time.Time, minBlobAge, staleTempAge time.Duration) {
	s.bucketCount++
	if staleTempAge <= 0 {
		staleTempAge = defaultStaleTempAge
	}
	entries, err := readBucketEntries(path)
	if err != nil {
		return
	}

	maxHours := s.maxDays * 24
	for _, entry := range entries {
		if isTempFile(entry.Name(), entry.IsDir()) {
			info, err := entry.Info()
			if err == nil && isStaleTemp(info.ModTime(), now, staleTempAge) {
				s.staleTempCount++
			}
			continue
		}
		if !isCandidateBlob(entry.Name(), entry.IsDir()) {
			continue
		}

		info, err := entry.Info()
		if err != nil {
			continue
		}
		s.blobBytes += info.Size()

		// Exclude blobs currently in their grace period from the histogram
		if !isBlobEligible(info.ModTime(), now, minBlobAge) {
			s.youngCount++
			continue
		}
		// Exclude blobs that eviction cannot reclaim. Counting them would
		// size the cutoff against bytes that unlinking does not free, and
		// so pick a cutoff too recent to reach the target.
		if isLinkedElsewhere(info) {
			s.pinnedCount++
			s.pinnedBytes += info.Size()
			continue
		}

		age := now.Sub(info.ModTime())
		hour := int(age.Hours())
		if hour < 0 {
			hour = 0
		} else if hour > maxHours {
			hour = maxHours
		}

		s.histogram[hour] += info.Size()
		s.totalBytes += info.Size()
		s.totalCount++
	}
}

// deriveCutoffAge calculates the age threshold needed to reclaim targetReclaimBytes from histogram.
func (f *evictionFlight) deriveCutoffAge(stats sampleStats, effectiveTotal, effectiveFree, reclaimTarget int64, now time.Time) (time.Time, int) {
	totalOccupancy := effectiveTotal - effectiveFree
	if totalOccupancy < 1 {
		totalOccupancy = 1
	}
	targetFraction := float64(reclaimTarget) / float64(totalOccupancy)
	if targetFraction > 1.0 {
		targetFraction = 1.0
	}
	if targetFraction < 0.05 {
		targetFraction = 0.05
	}

	reclaimTargetVal := int64(float64(stats.totalBytes) * targetFraction)
	var accumulated int64
	cutoffHours := -1

	// Accumulate from oldest bin (index maxHours = >= maxDays) down to newest bin (index 0)
	for h := len(stats.histogram) - 1; h >= 0; h-- {
		accumulated += stats.histogram[h]
		if accumulated >= reclaimTargetVal {
			cutoffHours = h
			break
		}
	}

	minBlobAge := f.cfg.minBlobAge

	maxHours := stats.maxDays * 24
	var cutoff time.Time
	if cutoffHours == -1 {
		cutoff = now.Add(-minBlobAge)
	} else if cutoffHours >= maxHours {
		cutoff = now.Add(-time.Duration(maxHours) * time.Hour)
	} else {
		cutoff = now.Add(-time.Duration(cutoffHours) * time.Hour)
	}

	return cutoff, cutoffHours
}

// logAndAdjustHorizon logs tail age distributions and auto-adjusts maxAgeDays on overflow.
func (e *Evictor) logAndAdjustHorizon(ctx context.Context, stats sampleStats, cutoff time.Time, cutoffHours int) {
	maxDays := stats.maxDays
	maxHours := maxDays * 24

	dayMinus2Bytes := sumHistogramRange(stats.histogram, (maxDays-2)*24, (maxDays-1)*24)
	dayMinus1Bytes := sumHistogramRange(stats.histogram, (maxDays-1)*24, maxDays*24)
	overflowBytes := stats.histogram[maxHours]

	log.InfoContextf(ctx, "Storage eviction histogram sampling complete: %d candidate blobs (%.2f GB across %d buckets, %d-day histogram). Sampling scan took %v. Tail days [%dd: %.2f GB, %dd: %.2f GB, >%dd: %.2f GB]. Derived T_cutoff = %v (%d hours ago)",
		stats.totalCount, float64(stats.totalBytes)/gib, stats.bucketCount, maxDays, stats.duration,
		maxDays-1, float64(dayMinus2Bytes)/gib,
		maxDays, float64(dayMinus1Bytes)/gib,
		maxDays, float64(overflowBytes)/gib, cutoff, cutoffHours)

	if stats.totalBytes > 0 && float64(overflowBytes)/float64(stats.totalBytes) > 0.5 {
		if e.maxAgeDays < maxAllowedAgeDays {
			newMaxDays := e.maxAgeDays * 2
			if newMaxDays > maxAllowedAgeDays {
				newMaxDays = maxAllowedAgeDays
			}
			log.InfoContextf(ctx, "Storage eviction tail overflow: oldest bin (>%d days) holds %.1f%% of sampled data (%.2f / %.2f GB). Auto-adjusting maxAgeDays from %d to %d days for subsequent cycles.",
				maxDays, (float64(overflowBytes)/float64(stats.totalBytes))*100.0, float64(overflowBytes)/gib, float64(stats.totalBytes)/gib, e.maxAgeDays, newMaxDays)
			e.maxAgeDays = newMaxDays
		} else {
			log.WarningContextf(ctx, "Storage eviction tail overflow: oldest bin (>%d days) holds %.1f%% of sampled data (%.2f / %.2f GB) and maxAgeDays is at ceiling (%d days).",
				maxDays, (float64(overflowBytes)/float64(stats.totalBytes))*100.0, float64(overflowBytes)/gib, float64(stats.totalBytes)/gib, maxAllowedAgeDays)
		}
	}
}

// sumHistogramRange computes the total byte size across a half-open range of hourly histogram bins [startHour, endHour).
func sumHistogramRange(hist []int64, startHour, endHour int) int64 {
	if startHour < 0 {
		startHour = 0
	}
	maxHours := len(hist) - 1
	if endHour > maxHours {
		endHour = maxHours
	}
	var total int64
	for h := startHour; h < endHour; h++ {
		total += hist[h]
	}
	return total
}

// MaxAgeDays returns the current histogram age tracking horizon in days.
func (e *Evictor) MaxAgeDays() int {
	return e.maxAgeDays
}

// SetMaxAgeDays sets the histogram age tracking horizon in days.
func (e *Evictor) SetMaxAgeDays(days int) {
	e.maxAgeDays = days
}

const (
	evictStopNone int32 = iota
	evictStopReclaimGoal
	evictStopTargetFree
	evictStopStopped
	evictStopCanceled
)

// evictStream streams through leaf buckets, unlinking files matching eviction criteria.
//
// When f.cfg.workers > 1, a bounded pool of workers pulls leaf bucket indices
// lock-free from bucketPerm via an atomic cursor and shares early-stop state
// and byte/file counters.
//
// emergencyMode additionally unlinks every eligible blob larger than
// emergencyBlobSizeThreshold, whatever its age. The flight passes it only when
// EmergencyLargeBlobFirst is set and free space is critically low.
func (f *evictionFlight) evictStream(ctx context.Context, cutoff time.Time, targetFreeBytes int64, emergencyMode bool) (int64, int, error) {
	now := time.Now()
	batchSize := f.cfg.batchSize
	batchDelay := f.cfg.batchDelay
	reservedBytes := f.cfg.reservedBytes
	staleTempAge := f.e.effectiveStaleTempAge()

	select {
	case <-ctx.Done():
		return 0, 0, ctx.Err()
	case <-f.e.stopChan:
		return 0, 0, nil
	default:
	}

	// Random permutation of every leaf bucket in the layout
	layout := f.e.bucketLayout()
	bucketPerm := f.e.bucketPermutation(layout.NumBuckets())
	workers := clampWorkers(f.cfg.workers)
	if len(bucketPerm) > 0 && workers > len(bucketPerm) {
		workers = len(bucketPerm)
	}

	var (
		nextBucket         atomic.Uint32
		stopReason         atomic.Int32
		totalReclaimed     atomic.Int64
		totalDeleted       atomic.Int64
		reapedTempFiles    atomic.Int64
		reapedTempBytes    atomic.Int64
		skippedLinkedFiles atomic.Int64
		skippedLinkedBytes atomic.Int64
	)

	runWorker := func() {
		var unlinksInBatch int
		for {
			if stopReason.Load() != evictStopNone {
				return
			}
			select {
			case <-ctx.Done():
				stopReason.CompareAndSwap(evictStopNone, evictStopCanceled)
				return
			case <-f.e.stopChan:
				stopReason.CompareAndSwap(evictStopNone, evictStopStopped)
				return
			default:
			}

			idx := int(nextBucket.Add(1) - 1)
			if idx >= len(bucketPerm) {
				return
			}

			bucketPath := filepath.Join(f.e.rootDir, layout.Bucket(int(bucketPerm[idx])))
			entries, err := readBucketEntries(bucketPath)
			if err != nil {
				continue
			}

			for _, entry := range entries {
				if stopReason.Load() != evictStopNone {
					return
				}

				isTemp := isTempFile(entry.Name(), entry.IsDir())
				if !isTemp && !isCandidateBlob(entry.Name(), entry.IsDir()) {
					continue
				}

				info, err := entry.Info()
				if err != nil {
					continue
				}

				var shouldEvict bool
				if isTemp {
					shouldEvict = isStaleTemp(info.ModTime(), now, staleTempAge)
				} else {
					// Enforce grace period using flight snapshot's MinBlobAge
					if !f.isEligible(info.ModTime(), now) {
						continue
					}

					if emergencyMode && info.Size() > emergencyBlobSizeThreshold {
						// Emergency large-blob priority mode
						shouldEvict = true
					} else if info.ModTime().Before(cutoff) {
						// Standard sampled cutoff eviction
						shouldEvict = true
					}

					if shouldEvict && isLinkedElsewhere(info) {
						// This applies in emergency mode too: the large blobs that
						// mode targets first are exactly the images an active job
						// has linked, and unlinking them frees nothing.
						skippedLinkedFiles.Add(1)
						skippedLinkedBytes.Add(info.Size())
						shouldEvict = false
					}
				}

				if !shouldEvict {
					continue
				}

				filePath := filepath.Join(bucketPath, entry.Name())
				if err := os.Remove(filePath); err != nil {
					continue
				}

				reclaimed := totalReclaimed.Add(info.Size())
				deleted := totalDeleted.Add(1)
				if isTemp {
					reapedTempFiles.Add(1)
					reapedTempBytes.Add(info.Size())
				}
				unlinksInBatch++

				if f.reclaimGoal > 0 && reclaimed >= f.reclaimGoal {
					stopReason.CompareAndSwap(evictStopNone, evictStopReclaimGoal)
					return
				}

				// Cooperative Pacing: each worker yields for BatchDelay every
				// BatchSize unlinks without cross-worker lock contention.
				if unlinksInBatch >= batchSize {
					unlinksInBatch = 0
					if stopReason.Load() != evictStopNone {
						return
					}
					select {
					case <-ctx.Done():
						stopReason.CompareAndSwap(evictStopNone, evictStopCanceled)
						return
					case <-f.e.stopChan:
						stopReason.CompareAndSwap(evictStopNone, evictStopStopped)
						return
					default:
					}
					if batchDelay > 0 {
						time.Sleep(batchDelay)
					}
				}

				// Check if we reached the target free space every BatchSize
				// aggregate unlinks across all workers so overshoot stays
				// bounded independently of worker count.
				if batchSize <= 0 || deleted%int64(batchSize) == 0 {
					if stopReason.Load() != evictStopNone {
						return
					}
					stats, err := f.e.statfs(f.e.rootDir)
					if err == nil {
						_, effectiveFree, _ := ComputeEffectiveSpace(stats, reservedBytes)
						if effectiveFree >= targetFreeBytes {
							stopReason.CompareAndSwap(evictStopNone, evictStopTargetFree)
							return
						}
					}
				}
			}
		}
	}

	if workers == 1 {
		runWorker()
	} else {
		var wg sync.WaitGroup
		wg.Add(workers)
		for range workers {
			go func() {
				defer wg.Done()
				runWorker()
			}()
		}
		wg.Wait()
	}

	reclaimed := totalReclaimed.Load()
	deleted := int(totalDeleted.Load())
	f.reapedTempFiles += reapedTempFiles.Load()
	f.reapedTempBytes += reapedTempBytes.Load()
	f.skippedLinkedFiles += skippedLinkedFiles.Load()
	f.skippedLinkedBytes += skippedLinkedBytes.Load()

	switch stopReason.Load() {
	case evictStopCanceled:
		return reclaimed, deleted, ctx.Err()
	case evictStopStopped:
		return reclaimed, deleted, nil
	case evictStopReclaimGoal:
		log.InfoContextf(ctx, "Storage eviction flight complete (%d workers): reclaimed %.2f GB across %d files (%d stale temp files, %.2f GB), the %.2f GB it set out to reclaim. Skipped %d linked files (%.2f GB).",
			workers, float64(reclaimed)/gib, deleted, f.reapedTempFiles, float64(f.reapedTempBytes)/gib, float64(f.reclaimGoal)/gib, f.skippedLinkedFiles, float64(f.skippedLinkedBytes)/gib)
		return reclaimed, deleted, nil
	case evictStopTargetFree:
		log.InfoContextf(ctx, "Storage eviction flight complete (%d workers): reclaimed %.2f GB across %d files (%d stale temp files, %.2f GB). Target free space achieved. Skipped %d linked files (%.2f GB).",
			workers, float64(reclaimed)/gib, deleted, f.reapedTempFiles, float64(f.reapedTempBytes)/gib, f.skippedLinkedFiles, float64(f.skippedLinkedBytes)/gib)
		return reclaimed, deleted, nil
	default:
		log.InfoContextf(ctx, "Storage eviction flight finished pass (%d workers): reclaimed %.2f GB across %d files (%d stale temp files, %.2f GB). Skipped %d linked files (%.2f GB) whose space other names still hold.",
			workers, float64(reclaimed)/gib, deleted, f.reapedTempFiles, float64(f.reapedTempBytes)/gib, f.skippedLinkedFiles, float64(f.skippedLinkedBytes)/gib)
		return reclaimed, deleted, nil
	}
}

// bucketLayout returns the layout whose buckets the evictor samples and walks.
// An evictor no Storage has adopted, such as one built directly in a test,
// walks the default layout.
func (e *Evictor) bucketLayout() Layout {
	if e.layout == nil {
		return ShardedLayout65536
	}
	return e.layout
}

// pickRandomBuckets returns k distinct leaf bucket directories, as absolute
// paths, chosen uniformly at random from the layout's buckets. It returns
// every bucket if the layout has no more than k.
func (e *Evictor) pickRandomBuckets(k int) []string {
	layout := e.bucketLayout()
	n := layout.NumBuckets()
	k = max(0, min(k, n))

	// A partial Fisher-Yates shuffle of the indices 0..n-1: the first k
	// positions end up a uniform random sample without replacement. Only the
	// positions a swap has changed are stored, in moved, so that the shuffle
	// costs O(k) rather than O(n).
	moved := make(map[int]int, k)
	at := func(pos int) int {
		if i, ok := moved[pos]; ok {
			return i
		}
		return pos
	}
	picked := make([]int, k)
	e.randMu.Lock()
	for i := range picked {
		j := i + e.rand.Intn(n-i)
		picked[i] = at(j)
		moved[j] = at(i)
	}
	e.randMu.Unlock()

	paths := make([]string, k)
	for i, b := range picked {
		paths[i] = filepath.Join(e.rootDir, layout.Bucket(b))
	}
	return paths
}

// bucketPermutation returns the bucket indices 0..n-1 in pseudo-random order.
// Callers name each bucket with Layout.Bucket as they visit it, so that a walk
// holds 4 bytes per bucket rather than every bucket's name.
func (e *Evictor) bucketPermutation(n int) []uint32 {
	perm := make([]uint32, n)
	for i := range perm {
		perm[i] = uint32(i)
	}

	e.randMu.Lock()
	defer e.randMu.Unlock()
	e.rand.Shuffle(len(perm), func(i, j int) {
		perm[i], perm[j] = perm[j], perm[i]
	})
	return perm
}
