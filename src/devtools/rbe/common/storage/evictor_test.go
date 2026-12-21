package storage

import (
	"context"
	"fmt"
	"math/rand"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/google/device-infra/src/devtools/rbe/common/monitoring"
)

func TestSpaceThreshold_Evaluate(t *testing.T) {
	effectiveTotal := int64(1000 * 1024 * 1024 * 1024) // 1000 GB

	pctThresh, _ := ParseSpaceThreshold("15%")
	if got := pctThresh.Evaluate(effectiveTotal); got != 150*1024*1024*1024 {
		t.Errorf("pctThresh.Evaluate() = %d, want %d", got, 150*1024*1024*1024)
	}

	byteThresh, _ := ParseSpaceThreshold("200gb")
	if got := byteThresh.Evaluate(effectiveTotal); got != 200*1024*1024*1024 {
		t.Errorf("byteThresh.Evaluate() = %d, want %d", got, 200*1024*1024*1024)
	}
}

func TestComputeEffectiveSpace(t *testing.T) {
	reserved := int64(500 * 1024 * 1024 * 1024) // 500 GB

	// Normal case: Total 10TB, Free 2TB
	stats := DiskStats{
		TotalBytes: 10 * 1024 * 1024 * 1024 * 1024,
		FreeBytes:  2 * 1024 * 1024 * 1024 * 1024,
	}
	effTotal, effFree, freePct := ComputeEffectiveSpace(stats, reserved)
	wantTotal := stats.TotalBytes - reserved
	wantFree := stats.FreeBytes - reserved
	if effTotal != wantTotal || effFree != wantFree {
		t.Errorf("ComputeEffectiveSpace got (%d, %d), want (%d, %d)", effTotal, effFree, wantTotal, wantFree)
	}
	wantPct := (float64(wantFree) / float64(wantTotal)) * 100.0
	if freePct != wantPct {
		t.Errorf("ComputeEffectiveSpace freePct = %f, want %f", freePct, wantPct)
	}

	// Edge case: Free space less than reserved
	lowStats := DiskStats{
		TotalBytes: 10 * 1024 * 1024 * 1024 * 1024,
		FreeBytes:  300 * 1024 * 1024 * 1024, // 300GB < 500GB reserved
	}
	_, lowFree, lowPct := ComputeEffectiveSpace(lowStats, reserved)
	if lowFree != 0 || lowPct != 0 {
		t.Errorf("ComputeEffectiveSpace with low free got free=%d, pct=%f; want 0, 0", lowFree, lowPct)
	}

	// Edge case: Total space less than reserved (clamp effectiveTotal to 1)
	tinyStats := DiskStats{
		TotalBytes: 400 * 1024 * 1024 * 1024, // 400GB < 500GB reserved
		FreeBytes:  100 * 1024 * 1024 * 1024,
	}
	tinyTotal, tinyFree, tinyPct := ComputeEffectiveSpace(tinyStats, reserved)
	if tinyTotal != 1 || tinyFree != 0 || tinyPct != 0 {
		t.Errorf("ComputeEffectiveSpace with tiny total got (%d, %d, %f), want (1, 0, 0)", tinyTotal, tinyFree, tinyPct)
	}
}

func TestCheckAndEvict(t *testing.T) {
	tempDir := t.TempDir()
	cfg := DefaultEvictorConfig()

	// 1. Statfs error branch
	var statfsCalled atomic.Int32
	evErr, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		statfsCalled.Add(1)
		return DiskStats{}, fmt.Errorf("statfs error")
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}
	evErr.checkAndEvict(context.Background())
	if statfsCalled.Load() != 1 {
		t.Errorf("statfsCalled = %d, want 1", statfsCalled.Load())
	}

	// 2. Free space above threshold -> should not trigger EvictOnce
	var aboveCalls atomic.Int32
	evAbove, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		aboveCalls.Add(1)
		return DiskStats{TotalBytes: 1000 * 1024 * 1024 * 1024, FreeBytes: 900 * 1024 * 1024 * 1024}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}
	evAbove.checkAndEvict(context.Background())
	if aboveCalls.Load() != 1 {
		t.Errorf("aboveCalls = %d, want 1 (statfs queried only once, EvictOnce not called)", aboveCalls.Load())
	}

	// 3. Free space below threshold -> triggers EvictOnce, which invokes statfs again
	var belowCalls atomic.Int32
	evBelow, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		belowCalls.Add(1)
		return DiskStats{TotalBytes: 1000 * 1024 * 1024 * 1024, FreeBytes: 120 * 1024 * 1024 * 1024}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}
	evBelow.checkAndEvict(context.Background())
	if belowCalls.Load() != 2 {
		t.Errorf("belowCalls = %d, want 2 (1 for checkAndEvict + 1 for EvictOnce)", belowCalls.Load())
	}
}

func TestRealStatfs(t *testing.T) {
	tempDir := t.TempDir()
	stats, err := RealStatfs(tempDir)
	if err != nil {
		t.Fatalf("RealStatfs failed: %v", err)
	}
	if stats.TotalBytes <= 0 || stats.FreeBytes <= 0 {
		t.Errorf("RealStatfs returned non-positive stats: %+v", stats)
	}

	// Invalid path returns error
	if _, err := RealStatfs("/invalid/path/that/does/not/exist"); err == nil {
		t.Errorf("RealStatfs on nonexistent path should return error")
	}
}

func TestEvictor_CutoffEstimation(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "storage_evictor_cutoff_test")
	if err != nil {
		t.Fatalf("failed to create temp dir: %v", err)
	}
	defer os.RemoveAll(tempDir)

	now := time.Now()

	cfg := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "25%",
		ReservedSpaceGB: 0,
		CheckInterval:   10 * time.Second,
		SampleBuckets:   16,
		BatchSize:       100,
		MinBlobAge:      10 * time.Minute,
	}

	mockStatfs := func(path string) (DiskStats, error) {
		return DiskStats{
			TotalBytes: 100 * 1024 * 1024,
			FreeBytes:  10 * 1024 * 1024, // 10% free
		}, nil
	}

	ev, err := NewEvictor(tempDir, cfg, mockStatfs)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ev.rand = rand.New(rand.NewSource(42))
	sampledPaths := ev.pickRandomBuckets(ev.config.SampleBuckets)

	for bIdx, dir := range sampledPaths {
		if err := os.MkdirAll(dir, 0755); err != nil {
			t.Fatalf("MkdirAll failed: %v", err)
		}
		// Create 10 files in each bucket with staggered ages (from 2h to 20h ago)
		for i := 1; i <= 10; i++ {
			hash := fmt.Sprintf("%02x00%060x", bIdx, i)
			p := filepath.Join(dir, hash)
			data := make([]byte, 1024) // 1KB each
			if err := os.WriteFile(p, data, 0644); err != nil {
				t.Fatalf("WriteFile failed: %v", err)
			}
			modTime := now.Add(-time.Duration(i*2) * time.Hour)
			_ = os.Chtimes(p, modTime, modTime)
		}
	}

	// Reset RNG so estimateCutoffAge samples the exact same buckets
	ev.rand = rand.New(rand.NewSource(42))
	flight := ev.newFlight(ev.snapshot())
	cutoff := flight.estimateCutoffAge(context.Background(), 100*1024*1024, 10*1024*1024, 15*1024*1024)
	cutoffAgeHours := int(time.Since(cutoff).Round(time.Hour).Hours())
	if cutoffAgeHours != 18 {
		t.Errorf("estimated cutoff age = %d hours, want 18h (%v)", cutoffAgeHours, cutoff)
	}
}

func TestEvictor_EvictOnce_ReclaimsSpace(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "storage_evictor_test")
	if err != nil {
		t.Fatalf("failed to create temp dir: %v", err)
	}
	defer os.RemoveAll(tempDir)

	store, err := New(tempDir)
	if err != nil {
		t.Fatalf("New storage failed: %v", err)
	}

	now := time.Now()

	// 1. Create 20 "old" blobs (older than 2 hours)
	for i := 0; i < 20; i++ {
		hash := fmt.Sprintf("11%02x%060x", i, i)
		data := []byte(fmt.Sprintf("old-content-%d", i))
		if err := store.Write(hash, data); err != nil {
			t.Fatalf("store.Write failed: %v", err)
		}
		p := store.blobPath(hash)
		modTime := now.Add(-5 * time.Hour)
		_ = os.Chtimes(p, modTime, modTime)
	}

	// 2. Create 5 "recent" blobs (created 2 minutes ago, within 10m MinBlobAge)
	var recentHashes []string
	for i := 0; i < 5; i++ {
		hash := fmt.Sprintf("22%02x%060x", i, i)
		data := []byte(fmt.Sprintf("recent-content-%d", i))
		if err := store.Write(hash, data); err != nil {
			t.Fatalf("store.Write failed: %v", err)
		}
		p := store.blobPath(hash)
		modTime := now.Add(-2 * time.Minute)
		_ = os.Chtimes(p, modTime, modTime)
		recentHashes = append(recentHashes, hash)
	}

	// 3. Create 2 temporary in-flight files (.tmp.xxx)
	tmpDir := filepath.Join(tempDir, "11", "00")
	tmpFile := filepath.Join(tmpDir, ".tmp.11000000.12345.1")
	if err := os.WriteFile(tmpFile, []byte("in-flight-tmp-data"), 0644); err != nil {
		t.Fatalf("WriteFile tmp failed: %v", err)
	}

	// Mock dynamic statfs: free space starts at 100MB, increases as unlinks occur
	var simulatedFree atomic.Int64
	simulatedFree.Store(100 * 1024 * 1024) // 100MB free initially (triggers eviction)

	mockStatfs := func(path string) (DiskStats, error) {
		// Simulate space being reclaimed
		free := simulatedFree.Add(50 * 1024 * 1024)
		return DiskStats{
			TotalBytes: 1000 * 1024 * 1024, // 1000MB
			FreeBytes:  free,
		}, nil
	}

	cfg := EvictorConfig{
		MinFreeSpace:    "15%", // 150MB trigger
		TargetFreeSpace: "25%", // 250MB target
		ReservedSpaceGB: 0,
		CheckInterval:   10 * time.Second,
		SampleBuckets:   16,
		BatchSize:       2, // Batch size 2 to trigger frequent statfs checks
		MinBlobAge:      10 * time.Minute,
	}

	ev, err := NewEvictor(tempDir, cfg, mockStatfs)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	// Run EvictOnce
	reclaimed, deleted, err := ev.EvictOnce(context.Background())
	if err != nil {
		t.Fatalf("EvictOnce failed: %v", err)
	}

	if deleted == 0 || reclaimed == 0 {
		t.Errorf("EvictOnce expected non-zero deletions, got deleted=%d, reclaimed=%d", deleted, reclaimed)
	}

	// Verify all recent blobs are still present
	for _, h := range recentHashes {
		if !store.Has(h) {
			t.Errorf("recent blob %s was unexpectedly evicted", h)
		}
	}

	// Verify temporary in-flight file was not deleted
	if _, err := os.Stat(tmpFile); os.IsNotExist(err) {
		t.Errorf("temporary in-flight file %s was unexpectedly deleted", tmpFile)
	}
}

func TestEvictor_SingleFlight(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "storage_singleflight_test")
	if err != nil {
		t.Fatalf("failed to create temp dir: %v", err)
	}
	defer os.RemoveAll(tempDir)

	cfg := DefaultEvictorConfig()
	ev, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1000, FreeBytes: 100}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	// Simulate an active eviction flight
	ev.isEvicting.Store(true)

	// Second invocation should immediately return 0 without doing work
	reclaimed, deleted, err := ev.EvictOnce(context.Background())
	if err != nil {
		t.Errorf("EvictOnce returned error: %v", err)
	}
	if reclaimed != 0 || deleted != 0 {
		t.Errorf("EvictOnce during active flight returned (%d, %d), want (0, 0)", reclaimed, deleted)
	}
}

func TestEvictor_EmergencyMode(t *testing.T) {
	tempDir, err := os.MkdirTemp("", "storage_emergency_test")
	if err != nil {
		t.Fatalf("failed to create temp dir: %v", err)
	}
	defer os.RemoveAll(tempDir)

	store, err := New(tempDir)
	if err != nil {
		t.Fatalf("New storage failed: %v", err)
	}

	// Create a large blob (60MB via truncated file size) with modTime 15m ago
	// (older than 10m grace period, but newer than the 50-hour cutoff).
	largeHash := "3300000000000000000000000000000000000000000000000000000000000000"
	p := store.blobPath(largeHash)
	if err := os.MkdirAll(filepath.Dir(p), 0755); err != nil {
		t.Fatalf("MkdirAll failed: %v", err)
	}
	f, err := os.Create(p)
	if err != nil {
		t.Fatalf("Create failed: %v", err)
	}
	// Truncate to 60MB (sparse file)
	if err := f.Truncate(60 * 1024 * 1024); err != nil {
		f.Close()
		t.Fatalf("Truncate failed: %v", err)
	}
	f.Close()
	// Set modTime to 15m ago (newer than cutoff, so it only evicts via emergency large-blob mode)
	modTime := time.Now().Add(-15 * time.Minute)
	_ = os.Chtimes(p, modTime, modTime)

	cfg := EvictorConfig{
		MinFreeSpace:            "15%",
		TargetFreeSpace:         "25%",
		ReservedSpaceGB:         0,
		CheckInterval:           10 * time.Second,
		SampleBuckets:           16,
		BatchSize:               200,
		MinBlobAge:              10 * time.Minute,
		EmergencyLargeBlobFirst: true,
	}

	// 1. Critical free space (2% free < 5% emergency threshold) -> triggers emergency large-blob eviction
	mockStatfsEmergency := func(path string) (DiskStats, error) {
		return DiskStats{
			TotalBytes: 1000 * 1024 * 1024,
			FreeBytes:  20 * 1024 * 1024, // 2% free
		}, nil
	}

	ev, err := NewEvictor(tempDir, cfg, mockStatfsEmergency)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	reclaimed, deleted, err := ev.EvictOnce(context.Background())
	if err != nil {
		t.Fatalf("EvictOnce failed: %v", err)
	}

	if deleted != 1 || reclaimed != 60*1024*1024 {
		t.Errorf("EvictOnce emergency mode got deleted=%d, reclaimed=%d; want (1, %d)", deleted, reclaimed, 60*1024*1024)
	}
}

// TestEvictor_EmergencyLargeBlobFirst runs the same critically full cache with
// emergency mode on and off. Every bucket holds an 8 MiB two-day-old blob,
// enough to outweigh the large blob below in any sample, so the sampled cutoff
// lands two days back; a 60 MiB blob written 15 minutes ago is newer than
// that, and only emergency mode evicts it.
func TestEvictor_EmergencyLargeBlobFirst(t *testing.T) {
	sparseBlob := func(t *testing.T, path string, size int64, mtime time.Time) {
		t.Helper()
		if err := os.MkdirAll(filepath.Dir(path), 0755); err != nil {
			t.Fatalf("MkdirAll failed: %v", err)
		}
		f, err := os.Create(path)
		if err != nil {
			t.Fatalf("Create failed: %v", err)
		}
		if err := f.Truncate(size); err != nil {
			f.Close()
			t.Fatalf("Truncate failed: %v", err)
		}
		f.Close()
		if err := os.Chtimes(path, mtime, mtime); err != nil {
			t.Fatalf("Chtimes failed: %v", err)
		}
	}

	for _, tc := range []struct {
		name      string
		enabled   bool
		wantLarge bool
	}{
		{name: "on", enabled: true, wantLarge: false},
		{name: "off", enabled: false, wantLarge: true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			store, err := New(t.TempDir(), WithLayout(Layout256))
			if err != nil {
				t.Fatalf("New storage failed: %v", err)
			}

			old := time.Now().Add(-48 * time.Hour)
			for i := 0; i < 256; i++ {
				sparseBlob(t, store.blobPath(fmt.Sprintf("%02x%062x", i, 1)), 8*1024*1024, old)
			}
			largeHash := "33" + strings.Repeat("0", 62)
			sparseBlob(t, store.blobPath(largeHash), 60*1024*1024, time.Now().Add(-15*time.Minute))

			cfg := EvictorConfig{
				MinFreeSpace:            "15%",
				TargetFreeSpace:         "25%",
				SampleBuckets:           16,
				BatchSize:               200,
				MinBlobAge:              10 * time.Minute,
				EmergencyLargeBlobFirst: tc.enabled,
			}
			ev, err := NewEvictor(store.RootDir(), cfg, func(path string) (DiskStats, error) {
				return DiskStats{TotalBytes: 1000 * 1024 * 1024, FreeBytes: 20 * 1024 * 1024}, nil // 2% free
			})
			if err != nil {
				t.Fatalf("NewEvictor failed: %v", err)
			}
			store.SetEvictor(ev)

			if _, _, err := ev.EvictOnce(context.Background()); err != nil {
				t.Fatalf("EvictOnce failed: %v", err)
			}
			if got := store.Has(largeHash); got != tc.wantLarge {
				t.Errorf("Large recent blob present = %v, want %v", got, tc.wantLarge)
			}
		})
	}
}

func TestDefaultEvictorConfig_EnablesEmergencyLargeBlobFirst(t *testing.T) {
	if !DefaultEvictorConfig().EmergencyLargeBlobFirst {
		t.Error("DefaultEvictorConfig().EmergencyLargeBlobFirst = false, want true: casproxy relies on the default")
	}
}

func TestDeriveCutoffAge(t *testing.T) {
	now := time.Now()
	ev := &Evictor{
		config: EvictorConfig{
			MinBlobAge: 10 * time.Minute,
		},
	}

	hist := make([]int64, 1441)
	// Put 100MB in 5-hour bin, 100MB in 10-hour bin, 100MB in 20-hour bin
	hist[5] = 100 * 1024 * 1024
	hist[10] = 100 * 1024 * 1024
	hist[20] = 100 * 1024 * 1024

	stats := sampleStats{
		histogram:  hist,
		totalBytes: 300 * 1024 * 1024,
		maxDays:    60,
	}

	flight := ev.newFlight(ev.snapshot())

	// 1. Reclaim 100MB out of 300MB total occupancy (targetFraction = 33.3%) -> reclaimTarget = 100MB
	// Oldest populated bin is 20h (has 100MB) -> cutoff should be 20 hours ago
	cutoff, cutoffHours := flight.deriveCutoffAge(stats, 1000*1024*1024, 700*1024*1024, 100*1024*1024, now)
	if cutoffHours != 20 {
		t.Errorf("cutoffHours = %d, want 20", cutoffHours)
	}
	expectedCutoff := now.Add(-20 * time.Hour)
	if !cutoff.Equal(expectedCutoff) {
		t.Errorf("cutoff = %v, want %v", cutoff, expectedCutoff)
	}

	// 2. Reclaim 200MB out of 300MB total occupancy (targetFraction = 66.6%) -> reclaimTarget = 200MB
	// Bins: 20h (100MB) + 10h (100MB) = 200MB -> cutoff should be 10 hours ago
	cutoff2, cutoffHours2 := flight.deriveCutoffAge(stats, 1000*1024*1024, 700*1024*1024, 200*1024*1024, now)
	if cutoffHours2 != 10 {
		t.Errorf("cutoffHours2 = %d, want 10", cutoffHours2)
	}
	expectedCutoff2 := now.Add(-10 * time.Hour)
	if !cutoff2.Equal(expectedCutoff2) {
		t.Errorf("cutoff2 = %v, want %v", cutoff2, expectedCutoff2)
	}

	// 3. Overflow bin: 100MB in bin 1440 (>=60 days)
	hist[1440] = 100 * 1024 * 1024
	stats.totalBytes += 100 * 1024 * 1024
	cutoff3, cutoffHours3 := flight.deriveCutoffAge(stats, 1000*1024*1024, 700*1024*1024, 50*1024*1024, now)
	if cutoffHours3 != 1440 {
		t.Errorf("cutoffHours3 = %d, want 1440", cutoffHours3)
	}
	expectedCutoff3 := now.Add(-1440 * time.Hour)
	if !cutoff3.Equal(expectedCutoff3) {
		t.Errorf("cutoff3 = %v, want %v", cutoff3, expectedCutoff3)
	}

	// 4. Exact boundary test: totalOccupancy=1000, targetReclaimBytes=500
	// hist[2]=500, hist[1]=500, stats.totalBytes=1000
	// targetFraction = 500/1000 = 0.5 -> reclaimTarget = 500 -> cutoff is bin 2
	// If targetReclaimBytes was mutated to 501 -> reclaimTarget = 501 > 500 -> cutoff becomes bin 1
	histBoundary := make([]int64, 1441)
	histBoundary[2] = 500
	histBoundary[1] = 500
	statsBoundary := sampleStats{
		histogram:  histBoundary,
		totalBytes: 1000,
		maxDays:    60,
	}
	_, cutoffHoursBoundary := flight.deriveCutoffAge(statsBoundary, 1000, 0, 500, now)
	if cutoffHoursBoundary != 2 {
		t.Errorf("cutoffHoursBoundary = %d, want 2", cutoffHoursBoundary)
	}

	// 5. Zero occupancy test (effectiveTotal == effectiveFree): clamps totalOccupancy to 1 without div-by-zero
	// targetFraction becomes 1.0 (reclaim 100% of data) -> cutoff reaches newest bin (5 hours)
	cutoffZero, cutoffHoursZero := flight.deriveCutoffAge(stats, 1000, 1000, 100, now)
	if cutoffHoursZero != 5 {
		t.Errorf("cutoffHoursZero = %d, want 5 (full reclaim)", cutoffHoursZero)
	}
	expectedCutoffZero := now.Add(-5 * time.Hour)
	if !cutoffZero.Equal(expectedCutoffZero) {
		t.Errorf("cutoffZero = %v, want %v", cutoffZero, expectedCutoffZero)
	}

	// 6. Insufficient samples fallback: histogram has fewer bytes than reclaim target
	insufficientHist := make([]int64, 1441)
	insufficientHist[10] = 50
	insufficientStats := sampleStats{
		histogram:  insufficientHist,
		totalBytes: 1000,
		maxDays:    60,
	}
	cutoffFallback, cutoffHoursFallback := flight.deriveCutoffAge(insufficientStats, 1000, 0, 800, now)
	if cutoffHoursFallback != -1 {
		t.Errorf("cutoffHoursFallback = %d, want -1", cutoffHoursFallback)
	}
	expectedFallback := now.Add(-10 * time.Minute)
	if !cutoffFallback.Equal(expectedFallback) {
		t.Errorf("cutoffFallback = %v, want %v", cutoffFallback, expectedFallback)
	}
}

func TestBuildAgeHistogram_IgnoresNonCandidates(t *testing.T) {
	tempDir := t.TempDir()
	now := time.Now()

	cfg := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "25%",
		SampleBuckets:   1,
		MinBlobAge:      10 * time.Minute,
	}

	ev, err := NewEvictor(tempDir, cfg, nil)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ev.rand = rand.New(rand.NewSource(42))
	sampledPaths := ev.pickRandomBuckets(1)
	bucketDir := sampledPaths[0]
	if err := os.MkdirAll(bucketDir, 0755); err != nil {
		t.Fatalf("MkdirAll failed: %v", err)
	}

	// 1. Valid blob: 1KB, 2 hours old
	validHash := "0000000000000000000000000000000000000000000000000000000000000001"
	validFile := filepath.Join(bucketDir, validHash)
	if err := os.WriteFile(validFile, make([]byte, 1024), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	mTime := now.Add(-2 * time.Hour)
	_ = os.Chtimes(validFile, mTime, mTime)

	// 2. In-flight temp file (should be ignored by buildAgeHistogram)
	tmpFile := filepath.Join(bucketDir, ".tmp.12345")
	if err := os.WriteFile(tmpFile, make([]byte, 10*1024*1024), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	_ = os.Chtimes(tmpFile, mTime, mTime)

	// 3. Subdirectory (should be ignored by buildAgeHistogram)
	subDir := filepath.Join(bucketDir, "nested_dir")
	if err := os.MkdirAll(subDir, 0755); err != nil {
		t.Fatalf("MkdirAll failed: %v", err)
	}

	// 4. Invalid name file (should be ignored by buildAgeHistogram)
	invalidFile := filepath.Join(bucketDir, "not_a_valid_hash")
	if err := os.WriteFile(invalidFile, make([]byte, 10*1024*1024), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	_ = os.Chtimes(invalidFile, mTime, mTime)

	// Reset RNG so buildAgeHistogram samples the exact same bucketDir
	ev.rand = rand.New(rand.NewSource(42))
	flight := ev.newFlight(ev.snapshot())
	stats := flight.buildAgeHistogram(now)

	if stats.totalCount != 1 {
		t.Errorf("stats.totalCount = %d, want 1 (should ignore temp files, directories, and non-blob names)", stats.totalCount)
	}
	if stats.totalBytes != 1024 {
		t.Errorf("stats.totalBytes = %d, want 1024", stats.totalBytes)
	}
}

func TestBuildAgeHistogram_OverflowAndGracePeriod(t *testing.T) {
	tempDir := t.TempDir()
	now := time.Now()

	cfg := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "25%",
		SampleBuckets:   1,
		MinBlobAge:      10 * time.Minute,
	}

	ev, err := NewEvictor(tempDir, cfg, nil)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ev.rand = rand.New(rand.NewSource(42))
	sampledPaths := ev.pickRandomBuckets(1)
	bucketDir := sampledPaths[0]
	if err := os.MkdirAll(bucketDir, 0755); err != nil {
		t.Fatalf("MkdirAll failed: %v", err)
	}

	// 1. Blob older than maxAgeDays (60 days) -> should land in overflow bin
	overflowHash := "1111111111111111111111111111111111111111111111111111111111111111"
	overflowFile := filepath.Join(bucketDir, overflowHash)
	if err := os.WriteFile(overflowFile, make([]byte, 2048), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	oldTime := now.Add(-70 * 24 * time.Hour)
	_ = os.Chtimes(overflowFile, oldTime, oldTime)

	// 2. Blob in grace period (5 minutes old) -> should be excluded by isEligible
	graceHash := "2222222222222222222222222222222222222222222222222222222222222222"
	graceFile := filepath.Join(bucketDir, graceHash)
	if err := os.WriteFile(graceFile, make([]byte, 4096), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	graceTime := now.Add(-5 * time.Minute)
	_ = os.Chtimes(graceFile, graceTime, graceTime)

	ev.rand = rand.New(rand.NewSource(42))
	flight := ev.newFlight(ev.snapshot())
	stats := flight.buildAgeHistogram(now)

	if stats.totalCount != 1 {
		t.Errorf("stats.totalCount = %d, want 1 (grace period blob excluded)", stats.totalCount)
	}
	if stats.totalBytes != 2048 {
		t.Errorf("stats.totalBytes = %d, want 2048", stats.totalBytes)
	}
	maxHours := 60 * 24
	if stats.histogram[maxHours] != 2048 {
		t.Errorf("overflow bin histogram[%d] = %d, want 2048", maxHours, stats.histogram[maxHours])
	}
}

func TestIsCandidateBlob(t *testing.T) {
	validHash := "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
	if !isCandidateBlob(validHash, false) {
		t.Errorf("isCandidateBlob(%q, false) = false, want true", validHash)
	}

	// Directory -> false
	if isCandidateBlob(validHash, true) {
		t.Errorf("isCandidateBlob on dir = true, want false")
	}

	// Leading dot temp file -> false
	if isCandidateBlob(".tmp."+validHash, false) {
		t.Errorf("isCandidateBlob on leading dot temp file = true, want false")
	}

	// Short name -> false
	if isCandidateBlob("short", false) {
		t.Errorf("isCandidateBlob on short name = true, want false")
	}
}

func TestIsEligibleForEviction(t *testing.T) {
	cfg := DefaultEvictorConfig()
	cfg.MinBlobAge = 10 * time.Minute
	ev := &Evictor{config: cfg}
	flight := ev.newFlight(ev.snapshot())

	now := time.Now()

	// 20 minutes old -> eligible (true)
	if !flight.isEligible(now.Add(-20*time.Minute), now) {
		t.Errorf("flight.isEligible on 20m old blob = false, want true")
	}

	// 5 minutes old -> not eligible (false)
	if flight.isEligible(now.Add(-5*time.Minute), now) {
		t.Errorf("flight.isEligible on 5m old blob = true, want false")
	}

	// Direct isBlobEligible helper
	if !isBlobEligible(now.Add(-20*time.Minute), now, 10*time.Minute) {
		t.Errorf("isBlobEligible on 20m old blob = false, want true")
	}
	if isBlobEligible(now.Add(-5*time.Minute), now, 10*time.Minute) {
		t.Errorf("isBlobEligible on 5m old blob = true, want false")
	}
}

func TestSumHistogramRange(t *testing.T) {
	hist := make([]int64, 1441)
	for i := 0; i < 10; i++ {
		hist[i] = 100 // 100 bytes per bin for bins [0..9]
	}

	// Normal slice [0..5) -> 5 * 100 = 500
	if got := sumHistogramRange(hist, 0, 5); got != 500 {
		t.Errorf("sumHistogramRange(0, 5) = %d, want 500", got)
	}

	// Range beyond populated bins [5..15) -> 5 * 100 = 500
	if got := sumHistogramRange(hist, 5, 15); got != 500 {
		t.Errorf("sumHistogramRange(5, 15) = %d, want 500", got)
	}

	// Negative start hour clamping
	if got := sumHistogramRange(hist, -10, 5); got != 500 {
		t.Errorf("sumHistogramRange(-10, 5) = %d, want 500", got)
	}

	// End hour beyond maxHours clamping
	if got := sumHistogramRange(hist, 0, 5000); got != 1000 {
		t.Errorf("sumHistogramRange(0, 5000) = %d, want 1000", got)
	}
}

func TestEvictor_AutoAdjustMaxAgeDays(t *testing.T) {
	tempDir := t.TempDir()
	now := time.Now()

	cfg := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "25%",
		ReservedSpaceGB: 0,
		CheckInterval:   10 * time.Second,
		SampleBuckets:   1,
		BatchSize:       100,
		MinBlobAge:      10 * time.Minute,
	}

	ev, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		return DiskStats{TotalBytes: 100 * 1024 * 1024, FreeBytes: 10 * 1024 * 1024}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	// Deterministically seed RNG and get the sampled bucket path
	ev.rand = rand.New(rand.NewSource(42))
	sampledPaths := ev.pickRandomBuckets(1)
	bucketDir := sampledPaths[0]
	if err := os.MkdirAll(bucketDir, 0755); err != nil {
		t.Fatalf("MkdirAll failed: %v", err)
	}

	for i := 1; i <= 10; i++ {
		hash := fmt.Sprintf("0000%060x", i)
		p := filepath.Join(bucketDir, hash)
		data := make([]byte, 1024)
		if err := os.WriteFile(p, data, 0644); err != nil {
			t.Fatalf("WriteFile failed: %v", err)
		}
		modTime := now.Add(-70 * 24 * time.Hour)
		_ = os.Chtimes(p, modTime, modTime)
	}

	// Reset RNG so estimateCutoffAge samples the exact same bucketDir
	ev.rand = rand.New(rand.NewSource(42))

	if ev.MaxAgeDays() != 60 {
		t.Errorf("Initial MaxAgeDays() = %d, want 60", ev.MaxAgeDays())
	}

	// First estimateCutoffAge pass -> 100% of samples in overflow bin (>60d), should auto-adjust 60 -> 120
	flight := ev.newFlight(ev.snapshot())
	_ = flight.estimateCutoffAge(context.Background(), 100*1024*1024, 10*1024*1024, 15*1024*1024)
	if ev.MaxAgeDays() != 120 {
		t.Errorf("MaxAgeDays() after first overflow = %d, want 120", ev.MaxAgeDays())
	}
}

func TestNewEvictor_Sanitization(t *testing.T) {
	tempDir := t.TempDir()

	// 1. Test upper-bound clamping
	cfgHigh := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "25%",
		ReservedSpaceGB: 200,
		SampleBuckets:   100,              // exceeds max 64
		BatchSize:       5000,             // exceeds max 2000
		BatchDelay:      10 * time.Second, // exceeds max 2ms
	}

	evHigh, err := NewEvictor(tempDir, cfgHigh, nil)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	// Verify reservedBytes calculation (cfg.ReservedSpaceGB * 1GB)
	if evHigh.reservedBytes != 200*1024*1024*1024 {
		t.Errorf("reservedBytes = %d, want 200GB (%d)", evHigh.reservedBytes, 200*1024*1024*1024)
	}

	// Verify nil statfs defaults to RealStatfs
	if evHigh.statfs == nil {
		t.Errorf("evHigh.statfs is nil, want RealStatfs")
	} else {
		stats, err := evHigh.statfs(tempDir)
		if err != nil || stats.TotalBytes <= 0 {
			t.Errorf("evHigh.statfs(tempDir) failed: err=%v, stats=%+v", err, stats)
		}
	}

	if evHigh.config.SampleBuckets != 64 {
		t.Errorf("SampleBuckets = %d, want clamped 64", evHigh.config.SampleBuckets)
	}
	if evHigh.config.BatchSize != 2000 {
		t.Errorf("BatchSize = %d, want clamped 2000", evHigh.config.BatchSize)
	}
	if evHigh.config.BatchDelay != 2*time.Millisecond {
		t.Errorf("BatchDelay = %v, want clamped 2ms", evHigh.config.BatchDelay)
	}

	// 2. Test lower-bound clamping for small positive values
	cfgLow := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "25%",
		SampleBuckets:   2,                      // below min 16
		BatchSize:       50,                     // below min 200
		BatchDelay:      100 * time.Microsecond, // below min 500us
	}

	evLow, err := NewEvictor(tempDir, cfgLow, nil)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	if evLow.config.SampleBuckets != 16 {
		t.Errorf("SampleBuckets = %d, want clamped 16", evLow.config.SampleBuckets)
	}
	if evLow.config.BatchSize != 200 {
		t.Errorf("BatchSize = %d, want clamped 200", evLow.config.BatchSize)
	}
	if evLow.config.BatchDelay != 500*time.Microsecond {
		t.Errorf("BatchDelay = %v, want clamped 500us", evLow.config.BatchDelay)
	}

	// 3. Test zero / negative fallback to standard defaults (64 buckets, 500 size, 1ms delay)
	cfgZero := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "25%",
		SampleBuckets:   0,
		BatchSize:       0,
		BatchDelay:      -5 * time.Millisecond,
	}
	evZero, err := NewEvictor(tempDir, cfgZero, nil)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}
	if evZero.config.SampleBuckets != 64 {
		t.Errorf("SampleBuckets = %d, want default 64", evZero.config.SampleBuckets)
	}
	if evZero.config.BatchSize != 500 {
		t.Errorf("BatchSize = %d, want default 500", evZero.config.BatchSize)
	}
	if evZero.config.BatchDelay != 1*time.Millisecond {
		t.Errorf("BatchDelay = %v, want default 1ms", evZero.config.BatchDelay)
	}
	if evZero.config.CheckInterval != 1*time.Minute {
		t.Errorf("CheckInterval = %v, want default 1m", evZero.config.CheckInterval)
	}
}

func TestEvictor_StopConcurrent(t *testing.T) {
	tempDir := t.TempDir()
	cfg := DefaultEvictorConfig()
	cfg.CheckInterval = 50 * time.Millisecond

	ev, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1000, FreeBytes: 500}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	ev.Start(ctx)

	// Call Stop() concurrently from 10 goroutines to verify sync.Once safety without panic
	var wg sync.WaitGroup
	for i := 0; i < 10; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			ev.Stop()
		}()
	}
	wg.Wait()
}

func TestEvictor_StopWaitsForDone(t *testing.T) {
	tempDir := t.TempDir()
	cfg := DefaultEvictorConfig()
	cfg.CheckInterval = 20 * time.Millisecond

	ev, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		time.Sleep(10 * time.Millisecond)
		return DiskStats{TotalBytes: 1000, FreeBytes: 500}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	ev.Start(ctx)
	time.Sleep(30 * time.Millisecond)

	ev.Stop()

	// Assert that doneChan is closed synchronously upon return of Stop()
	select {
	case <-ev.doneChan:
		// Success: run() finished and closed doneChan before Stop() unblocked
	default:
		t.Errorf("Stop() returned while doneChan was still open")
	}
}

func TestEvictor_WithMonitoring(t *testing.T) {
	monitoring.Init("casproxy")
	defer monitoring.Shutdown()

	tempDir := t.TempDir()
	cfg := DefaultEvictorConfig()
	cfg.ReservedSpaceGB = 0
	cfg.MinFreeSpace = "50%"
	cfg.TargetFreeSpace = "80%"
	cfg.MinBlobAge = 1 * time.Nanosecond

	var currentFree int64 = 100 * 1024 * 1024
	ev, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1000 * 1024 * 1024, FreeBytes: currentFree}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	// 1. Trigger checkAndEvict when free space is above minFreeSpace (noop)
	currentFree = 600 * 1024 * 1024
	ev.checkAndEvict(context.Background())

	// 2. Trigger checkAndEvict when free space is below minFreeSpace (causes eviction)
	currentFree = 200 * 1024 * 1024
	ev.checkAndEvict(context.Background())

	// 3. Test EvictOnce error branch
	errEv, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		return DiskStats{}, fmt.Errorf("simulated statfs error")
	})
	if err != nil {
		t.Fatalf("NewEvictor error test failed: %v", err)
	}
	if _, _, err := errEv.EvictOnce(context.Background()); err == nil {
		t.Errorf("Expected error from EvictOnce, got nil")
	}
}

func TestEvictor_UpdateConfig(t *testing.T) {
	tempDir := t.TempDir()
	cfg := DefaultEvictorConfig()
	cfg.MinFreeSpace = "15%"
	cfg.TargetFreeSpace = "25%"
	cfg.ReservedSpaceGB = 100

	ev, err := NewEvictor(tempDir, cfg, nil)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	// 1. Successful update
	newCfg := cfg
	newCfg.MinFreeSpace = "20%"
	newCfg.TargetFreeSpace = "30%"
	newCfg.ReservedSpaceGB = 150
	newCfg.BatchSize = 1000
	newCfg.BatchDelay = 2 * time.Millisecond
	newCfg.CheckInterval = 30 * time.Second

	if err := ev.UpdateConfig(newCfg); err != nil {
		t.Fatalf("UpdateConfig failed: %v", err)
	}

	confirmed := ev.Config()
	if confirmed.MinFreeSpace != "20%" {
		t.Errorf("MinFreeSpace = %s, want 20%%", confirmed.MinFreeSpace)
	}
	if confirmed.TargetFreeSpace != "30%" {
		t.Errorf("TargetFreeSpace = %s, want 30%%", confirmed.TargetFreeSpace)
	}
	if confirmed.ReservedSpaceGB != 150 {
		t.Errorf("ReservedSpaceGB = %d, want 150", confirmed.ReservedSpaceGB)
	}
	if confirmed.BatchSize != 1000 {
		t.Errorf("BatchSize = %d, want 1000", confirmed.BatchSize)
	}
	if confirmed.BatchDelay != 2*time.Millisecond {
		t.Errorf("BatchDelay = %v, want 2ms", confirmed.BatchDelay)
	}
	if confirmed.CheckInterval != 30*time.Second {
		t.Errorf("CheckInterval = %v, want 30s", confirmed.CheckInterval)
	}

	// 2. Reject invalid min-free-space
	badCfg := newCfg
	badCfg.MinFreeSpace = "not-a-number"
	if err := ev.UpdateConfig(badCfg); err == nil {
		t.Errorf("UpdateConfig with invalid MinFreeSpace succeeded, want error")
	}

	// 3. Reject invalid target-free-space
	badCfg = newCfg
	badCfg.TargetFreeSpace = "invalid-target"
	if err := ev.UpdateConfig(badCfg); err == nil {
		t.Errorf("UpdateConfig with invalid TargetFreeSpace succeeded, want error")
	}

	// 4. Reject min >= target (percentages)
	badCfg = newCfg
	badCfg.MinFreeSpace = "35%"
	badCfg.TargetFreeSpace = "25%"
	if err := ev.UpdateConfig(badCfg); err == nil {
		t.Errorf("UpdateConfig with min >= target succeeded, want error")
	}

	// 5. Reject min >= target (fixed bytes)
	badCfg = newCfg
	badCfg.MinFreeSpace = "500gb"
	badCfg.TargetFreeSpace = "400gb"
	if err := ev.UpdateConfig(badCfg); err == nil {
		t.Errorf("UpdateConfig with fixed min >= target succeeded, want error")
	}

	// Verify original values remained intact after failed updates
	intact := ev.Config()
	if intact.MinFreeSpace != "20%" || intact.TargetFreeSpace != "30%" {
		t.Errorf("Config corrupted after failed updates: %+v", intact)
	}

	// 6. Test clamping of bounds
	clampCfg := newCfg
	clampCfg.SampleBuckets = 999
	clampCfg.BatchSize = 99999
	clampCfg.BatchDelay = 100 * time.Millisecond
	if err := ev.UpdateConfig(clampCfg); err != nil {
		t.Fatalf("UpdateConfig with extreme bounds failed: %v", err)
	}
	clamped := ev.Config()
	if clamped.SampleBuckets != maxSampleBuckets {
		t.Errorf("SampleBuckets = %d, want clamped %d", clamped.SampleBuckets, maxSampleBuckets)
	}
	if clamped.BatchSize != maxBatchSize {
		t.Errorf("BatchSize = %d, want clamped %d", clamped.BatchSize, maxBatchSize)
	}
	if clamped.BatchDelay != maxBatchDelay {
		t.Errorf("BatchDelay = %v, want clamped %v", clamped.BatchDelay, maxBatchDelay)
	}

	clampLowerCfg := newCfg
	clampLowerCfg.SampleBuckets = 2
	clampLowerCfg.BatchSize = 50
	clampLowerCfg.BatchDelay = 50 * time.Microsecond
	if err := ev.UpdateConfig(clampLowerCfg); err != nil {
		t.Fatalf("UpdateConfig with lower bounds failed: %v", err)
	}
	clampedLower := ev.Config()
	if clampedLower.SampleBuckets != minSampleBuckets {
		t.Errorf("SampleBuckets = %d, want clamped %d", clampedLower.SampleBuckets, minSampleBuckets)
	}
	if clampedLower.BatchSize != minBatchSize {
		t.Errorf("BatchSize = %d, want clamped %d", clampedLower.BatchSize, minBatchSize)
	}
	if clampedLower.BatchDelay != minBatchDelay {
		t.Errorf("BatchDelay = %v, want clamped %v", clampedLower.BatchDelay, minBatchDelay)
	}

	// 7. Test defaulting of zero/negative values
	zeroCfg := newCfg
	zeroCfg.CheckInterval = 0
	zeroCfg.SampleBuckets = 0
	zeroCfg.BatchSize = 0
	zeroCfg.BatchDelay = 0
	zeroCfg.LazyTouchInterval = 0
	zeroCfg.MinBlobAge = 0
	if err := ev.UpdateConfig(zeroCfg); err != nil {
		t.Fatalf("UpdateConfig with zero values failed: %v", err)
	}
	defaulted := ev.Config()
	if defaulted.CheckInterval != 1*time.Minute {
		t.Errorf("CheckInterval = %v, want defaulted 1m", defaulted.CheckInterval)
	}
	if defaulted.SampleBuckets != 64 {
		t.Errorf("SampleBuckets = %d, want defaulted 64", defaulted.SampleBuckets)
	}
	if defaulted.BatchSize != 500 {
		t.Errorf("BatchSize = %d, want defaulted 500", defaulted.BatchSize)
	}
	if defaulted.BatchDelay != 1*time.Millisecond {
		t.Errorf("BatchDelay = %v, want defaulted 1ms", defaulted.BatchDelay)
	}
	if defaulted.LazyTouchInterval != 4*time.Hour {
		t.Errorf("LazyTouchInterval = %v, want defaulted 4h", defaulted.LazyTouchInterval)
	}
	if defaulted.MinBlobAge != 10*time.Minute {
		t.Errorf("MinBlobAge = %v, want defaulted 10m", defaulted.MinBlobAge)
	}
}

// TestEvictor_UpdateConfig_FlexibleBounds covers the shared check that
// replaced the old one, which compared the watermarks only when both were
// percentages or both byte counts and so let a mixed pair through in any
// order.
func TestEvictor_UpdateConfig_FlexibleBounds(t *testing.T) {
	cfg := DefaultEvictorConfig() // 15% and 25%, with 100 GiB reserved.
	// An effective total of 1000 GiB, so 10 GiB is 1% of it.
	ev, err := NewEvictor(t.TempDir(), cfg, func(string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1100 * testGiB, FreeBytes: 600 * testGiB}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	for _, tc := range []struct{ min, target string }{
		{"0%", "25%"},
		{"100%", "25%"},
		{"51%", "60%"},
		{"15%", "61%"},
		{"20%", "20.5%"},
		{"5gb", "25%"},
		{"300gb", "25%"}, // 30% against 25%: mixed kinds out of order.
		{"20%", "205gb"}, // 20.5% against 20%: mixed kinds too close.
	} {
		bad := cfg
		bad.MinFreeSpace, bad.TargetFreeSpace = tc.min, tc.target
		if err := ev.UpdateConfig(bad); err == nil {
			t.Errorf("UpdateConfig(%q, %q) succeeded, want an error", tc.min, tc.target)
		}
		if got := ev.Config(); got.MinFreeSpace != "15%" || got.TargetFreeSpace != "25%" {
			t.Errorf("after UpdateConfig(%q, %q) failed, watermarks = %q, %q, want the old 15%%, 25%%", tc.min, tc.target, got.MinFreeSpace, got.TargetFreeSpace)
		}
	}

	for _, tc := range []struct{ min, target string }{
		{"1%", "2%"},
		{"50%", "60%"},
		{"100gb", "25%"},
		{"10%", "300gb"},
	} {
		good := cfg
		good.MinFreeSpace, good.TargetFreeSpace = tc.min, tc.target
		if err := ev.UpdateConfig(good); err != nil {
			t.Errorf("UpdateConfig(%q, %q) failed: %v", tc.min, tc.target, err)
		}
	}
}

func TestStorage_UpdateEvictorConfig(t *testing.T) {
	tempDir := t.TempDir()
	store, err := New(tempDir)
	if err != nil {
		t.Fatalf("storage.New failed: %v", err)
	}

	cfg := DefaultEvictorConfig()

	// Test uninitialized evictor error returns
	if err := store.UpdateEvictorConfig(cfg); err == nil {
		t.Errorf("UpdateEvictorConfig on uninitialized store succeeded, want error")
	}
	if _, err := store.EvictorConfig(); err == nil {
		t.Errorf("EvictorConfig on uninitialized store succeeded, want error")
	}

	if err := store.StartEvictor(context.Background(), cfg); err != nil {
		t.Fatalf("StartEvictor failed: %v", err)
	}
	defer store.StopEvictor()

	newCfg := cfg
	newCfg.MinFreeSpace = "18%"
	newCfg.TargetFreeSpace = "28%"
	if err := store.UpdateEvictorConfig(newCfg); err != nil {
		t.Fatalf("store.UpdateEvictorConfig failed: %v", err)
	}

	readCfg, err := store.EvictorConfig()
	if err != nil {
		t.Fatalf("store.EvictorConfig failed: %v", err)
	}
	if readCfg.MinFreeSpace != "18%" || readCfg.TargetFreeSpace != "28%" {
		t.Errorf("store.EvictorConfig returned %+v, want min 18%% / target 28%%", readCfg)
	}
}

func TestEvictor_Run_TickerResetOnConfigUpdate(t *testing.T) {
	tempDir := t.TempDir()
	cfg := DefaultEvictorConfig()
	cfg.CheckInterval = 80 * time.Millisecond
	cfg.MinFreeSpace = "10%"
	cfg.TargetFreeSpace = "20%"

	tickTimes := make(chan time.Time, 20)
	ev, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		tickTimes <- time.Now()
		return DiskStats{TotalBytes: 1000, FreeBytes: 500}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	ev.Start(ctx)

	// Wait for the first tick at the initial 80ms interval
	select {
	case <-tickTimes:
	case <-time.After(1 * time.Second):
		t.Fatalf("timed out waiting for first tick")
	}

	// 1. Update config with same interval: desired == interval ensures ticker is not reset unnecessarily
	sameCfg := ev.Config()
	if err := ev.UpdateConfig(sameCfg); err != nil {
		t.Fatalf("UpdateConfig with same interval failed: %v", err)
	}

	// Wait for next tick
	select {
	case <-tickTimes:
	case <-time.After(1 * time.Second):
		t.Fatalf("timed out waiting for second tick")
	}

	// 2. Update config to a faster interval (20ms)
	fasterCfg := ev.Config()
	fasterCfg.CheckInterval = 20 * time.Millisecond
	if err := ev.UpdateConfig(fasterCfg); err != nil {
		t.Fatalf("UpdateConfig with faster interval failed: %v", err)
	}

	// Verify subsequent ticks fire at the new faster interval
	select {
	case t1 := <-tickTimes:
		select {
		case t2 := <-tickTimes:
			diff := t2.Sub(t1)
			if diff > 60*time.Millisecond {
				t.Errorf("ticker did not speed up after reset: interval was %v, want <= 60ms", diff)
			}
		case <-time.After(500 * time.Millisecond):
			t.Fatalf("timed out waiting for second fast tick")
		}
	case <-time.After(1 * time.Second):
		t.Fatalf("timed out waiting for first fast tick")
	}

	ev.Stop()
}

func TestEvictor_Run_NoTickerResetWhenIntervalUnchanged(t *testing.T) {
	tempDir := t.TempDir()
	cfg := DefaultEvictorConfig()
	cfg.CheckInterval = 120 * time.Millisecond
	cfg.MinFreeSpace = "10%"
	cfg.TargetFreeSpace = "20%"

	var tickCount atomic.Int32
	var workDoneTime atomic.Pointer[time.Time]
	tickTimes := make(chan time.Time, 20)

	ev, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		now := time.Now()
		tickTimes <- now
		if tickCount.Add(1) == 1 {
			// Simulate work taking a significant portion of CheckInterval.
			time.Sleep(90 * time.Millisecond)
			finish := time.Now()
			workDoneTime.Store(&finish)
		}
		return DiskStats{TotalBytes: 1000, FreeBytes: 500}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	ev.Start(ctx)

	// Wait for first tick
	select {
	case <-tickTimes:
	case <-time.After(1 * time.Second):
		t.Fatalf("timed out waiting for first tick")
	}

	// Wait for second tick
	select {
	case t2 := <-tickTimes:
		done := workDoneTime.Load()
		if done == nil {
			t.Fatalf("first tick workDoneTime was not recorded")
		}
		delayAfterWork := t2.Sub(*done)
		// Since CheckInterval was unchanged (120ms), ticker.Reset must NOT have been called.
		// If ticker was mistakenly reset at the end of tick 1 work, tick 2 would take >= 120ms from done.
		// Because ticker was not reset, tick 2 fires at the scheduled 120ms mark, which is only ~30ms after done.
		if delayAfterWork >= 90*time.Millisecond {
			t.Errorf("ticker was mistakenly reset when interval was unchanged: delay after tick 1 work finished was %v, want < 90ms", delayAfterWork)
		}
	case <-time.After(1 * time.Second):
		t.Fatalf("timed out waiting for second tick")
	}

	ev.Stop()
}

func TestEvictor_SnapshotConsistency(t *testing.T) {
	tempDir := t.TempDir()
	cfg := DefaultEvictorConfig()
	cfg.MinFreeSpace = "15%"
	cfg.TargetFreeSpace = "25%"
	cfg.ReservedSpaceGB = 100
	cfg.MinBlobAge = 10 * time.Minute

	ev, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1000 * 1024 * 1024 * 1024, FreeBytes: 900 * 1024 * 1024 * 1024}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	snap1 := ev.snapshot()
	expectedMin1 := int64(float64(900*1024*1024*1024) * 0.15)
	expectedTarget1 := int64(float64(900*1024*1024*1024) * 0.25)
	if snap1.minFreeBytes != expectedMin1 {
		t.Errorf("snap1 minFreeBytes = %d, want %d", snap1.minFreeBytes, expectedMin1)
	}
	if snap1.targetFreeBytes != expectedTarget1 {
		t.Errorf("snap1 targetFreeBytes = %d, want %d", snap1.targetFreeBytes, expectedTarget1)
	}
	if snap1.reservedBytes != 100*1024*1024*1024 {
		t.Errorf("snap1 reservedBytes = %d, want 100GB", snap1.reservedBytes)
	}
	if snap1.minBlobAge != 10*time.Minute {
		t.Errorf("snap1 minBlobAge = %v, want 10m", snap1.minBlobAge)
	}

	// Update configuration while holding the earlier snapshot
	newCfg := cfg
	newCfg.MinFreeSpace = "30%"
	newCfg.TargetFreeSpace = "40%"
	newCfg.ReservedSpaceGB = 200
	newCfg.MinBlobAge = 30 * time.Minute
	if err := ev.UpdateConfig(newCfg); err != nil {
		t.Fatalf("UpdateConfig failed: %v", err)
	}

	// Earlier snapshot must remain completely immutable and consistent
	if snap1.minFreeBytes != expectedMin1 {
		t.Errorf("snap1 minFreeBytes mutated: %d, want %d", snap1.minFreeBytes, expectedMin1)
	}
	if snap1.targetFreeBytes != expectedTarget1 {
		t.Errorf("snap1 targetFreeBytes mutated: %d, want %d", snap1.targetFreeBytes, expectedTarget1)
	}
	if snap1.reservedBytes != 100*1024*1024*1024 {
		t.Errorf("snap1 reservedBytes mutated: %d", snap1.reservedBytes)
	}
	if snap1.minBlobAge != 10*time.Minute {
		t.Errorf("snap1 minBlobAge mutated: %v", snap1.minBlobAge)
	}

	// New snapshot captures the updated values atomically
	snap2 := ev.snapshot()
	expectedMin2 := int64(float64(800*1024*1024*1024) * 0.30)
	expectedTarget2 := int64(float64(800*1024*1024*1024) * 0.40)
	if snap2.minFreeBytes != expectedMin2 {
		t.Errorf("snap2 minFreeBytes = %d, want %d", snap2.minFreeBytes, expectedMin2)
	}
	if snap2.targetFreeBytes != expectedTarget2 {
		t.Errorf("snap2 targetFreeBytes = %d, want %d", snap2.targetFreeBytes, expectedTarget2)
	}
	if snap2.reservedBytes != 200*1024*1024*1024 {
		t.Errorf("snap2 reservedBytes = %d, want 200GB", snap2.reservedBytes)
	}
	if snap2.minBlobAge != 30*time.Minute {
		t.Errorf("snap2 minBlobAge = %v, want 30m", snap2.minBlobAge)
	}
}

func TestEvictStream_BatchPacingAndTargetReached(t *testing.T) {
	tempDir := t.TempDir()
	store, err := New(tempDir)
	if err != nil {
		t.Fatalf("New failed: %v", err)
	}

	now := time.Now()
	for i := 0; i < 5; i++ {
		hash := fmt.Sprintf("11%02x%060x", i, i)
		data := []byte("content")
		if err := store.Write(hash, data); err != nil {
			t.Fatalf("Write failed: %v", err)
		}
		p := store.blobPath(hash)
		mTime := now.Add(-5 * time.Hour)
		_ = os.Chtimes(p, mTime, mTime)
	}

	statfs := func(path string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1000, FreeBytes: 900}, nil
	}

	cfg := DefaultEvictorConfig()
	cfg.ReservedSpaceGB = 0
	ev, err := NewEvictor(tempDir, cfg, statfs)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	snap := ev.snapshot()
	snap.batchSize = 2
	snap.batchDelay = 1 * time.Millisecond
	snap.reservedBytes = 0
	flight := ev.newFlight(snap)

	cutoff := now.Add(-1 * time.Hour)
	targetFreeBytes := int64(800)
	reclaimed, deleted, err := flight.evictStream(context.Background(), cutoff, targetFreeBytes, false)
	if err != nil {
		t.Fatalf("evictStream failed: %v", err)
	}
	if deleted != 2 {
		t.Errorf("deleted = %d, want 2 (stopped after reaching target)", deleted)
	}
	if reclaimed <= 0 {
		t.Errorf("reclaimed = %d, want > 0", reclaimed)
	}
}

func TestEvictStream_EmergencyMode(t *testing.T) {
	tempDir := t.TempDir()
	store, err := New(tempDir)
	if err != nil {
		t.Fatalf("New failed: %v", err)
	}

	now := time.Now()
	// Create a large blob (exceeding emergencyBlobSizeThreshold 50MB) but with a recent modTime (newer than cutoff, but older than MinBlobAge)
	hash := "3300" + strings.Repeat("0", 60)
	largeData := make([]byte, emergencyBlobSizeThreshold+1024)
	if err := store.Write(hash, largeData); err != nil {
		t.Fatalf("Write failed: %v", err)
	}
	p := store.blobPath(hash)
	modTime := now.Add(-30 * time.Minute) // older than MinBlobAge (10m), but newer than cutoff (1h ago)
	_ = os.Chtimes(p, modTime, modTime)

	ev, err := NewEvictor(tempDir, DefaultEvictorConfig(), func(string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1000 * 1024 * 1024, FreeBytes: 10 * 1024 * 1024}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	flight := ev.newFlight(ev.snapshot())
	cutoff := now.Add(-1 * time.Hour) // cutoff is 1 hour ago. Blob is 30 minutes old!

	// Normal mode (emergencyMode = false): blob should NOT be evicted because modTime is after cutoff
	reclaimed, deleted, err := flight.evictStream(context.Background(), cutoff, 500*1024*1024, false)
	if err != nil {
		t.Fatalf("evictStream failed: %v", err)
	}
	if deleted != 0 || reclaimed != 0 {
		t.Errorf("normal mode deleted = %d, reclaimed = %d; want 0, 0", deleted, reclaimed)
	}

	// Emergency mode (emergencyMode = true): large blob SHOULD be evicted despite being after cutoff
	reclaimed, deleted, err = flight.evictStream(context.Background(), cutoff, 500*1024*1024, true)
	if err != nil {
		t.Fatalf("evictStream emergency mode failed: %v", err)
	}
	if deleted != 1 {
		t.Errorf("emergency mode deleted = %d, want 1", deleted)
	}
	if reclaimed != int64(len(largeData)) {
		t.Errorf("reclaimed = %d, want %d", reclaimed, len(largeData))
	}
}

func TestEvictor_CheckIntervalUpdate(t *testing.T) {
	tempDir := t.TempDir()
	var checkCount atomic.Int32
	cfg := DefaultEvictorConfig()
	cfg.CheckInterval = 15 * time.Millisecond
	ev, err := NewEvictor(tempDir, cfg, func(string) (DiskStats, error) {
		checkCount.Add(1)
		return DiskStats{TotalBytes: 1000, FreeBytes: 900}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	waitForChecks := func(n int32, timeout time.Duration) error {
		start := checkCount.Load()
		deadline := time.Now().Add(timeout)
		for time.Now().Before(deadline) {
			if checkCount.Load() >= start+n {
				return nil
			}
			time.Sleep(2 * time.Millisecond)
		}
		return fmt.Errorf("timeout waiting for %d checks (got %d)", n, checkCount.Load()-start)
	}

	ev.Start(ctx)

	// Wait for at least 1 check at initial 15ms interval.
	if err := waitForChecks(1, 1*time.Second); err != nil {
		t.Fatalf("initial check failed: %v", err)
	}

	// 1. Slow down ticker to 70ms.
	cfg.CheckInterval = 70 * time.Millisecond
	if err := ev.UpdateConfig(cfg); err != nil {
		t.Fatalf("UpdateConfig failed: %v", err)
	}

	// Wait for 2 checks: first to pick up the config change and reset ticker, second at 70ms.
	if err := waitForChecks(2, 2*time.Second); err != nil {
		t.Fatalf("slowdown checks failed: %v", err)
	}

	// 2. Speed up ticker back to 15ms.
	// If `interval = desired` was deleted, interval remained 15ms,
	// so desired (15ms) != interval (15ms) is false, and ticker.Reset is never called,
	// leaving the ticker running at 70ms.
	cfg.CheckInterval = 15 * time.Millisecond
	if err := ev.UpdateConfig(cfg); err != nil {
		t.Fatalf("UpdateConfig failed: %v", err)
	}

	// Wait 1 check to fire and apply ticker.Reset(15ms).
	if err := waitForChecks(1, 2*time.Second); err != nil {
		t.Fatalf("speedup transition check failed: %v", err)
	}

	// After the reset, 3 checks at 15ms take ~45ms.
	// If stuck at 70ms (mutant), 3 checks take ~210ms and timeout at 120ms.
	if err := waitForChecks(3, 120*time.Millisecond); err != nil {
		t.Errorf("expected 3 checks at restored 15ms interval: %v", err)
	}

	// 3. Test that non-positive CheckInterval under lock is safely clamped without panic or error.
	ev.configMu.Lock()
	ev.config.CheckInterval = 0
	ev.configMu.Unlock()
	time.Sleep(30 * time.Millisecond)

	ev.Stop()
}

func TestEvictor_EvictInternal_TargetReclaimBytesExact(t *testing.T) {
	tempDir := t.TempDir()
	now := time.Now()

	cfg := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "35%",
		ReservedSpaceGB: 0,
		CheckInterval:   10 * time.Second,
		SampleBuckets:   1,
		BatchSize:       100,
		MinBlobAge:      1 * time.Hour,
	}

	// TotalBytes = 2000, FreeBytes = 200 (10% free space).
	// freePct = 10.0% >= 5.0%, so emergencyMode is false.
	// totalOccupancy = effectiveTotal - effectiveFree = 2000 - 200 = 1800.
	// targetFreeBytes = 35% of 2000 = 700.
	// targetReclaimBytes = targetFreeBytes - effectiveFree = 700 - 200 = 500.
	// stats.totalBytes in sampled bucket = 499 + 1 + 1300 = 1800.
	// targetFraction = 500 / 1800.
	// reclaimTargetVal = int64(1800 * (500 / 1800)) = 500.
	ev, err := NewEvictor(tempDir, cfg, func(path string) (DiskStats, error) {
		return DiskStats{TotalBytes: 2000, FreeBytes: 200}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ev.rand = rand.New(rand.NewSource(42))
	sampledPaths := ev.pickRandomBuckets(1)
	bucketDir := sampledPaths[0]
	if err := os.MkdirAll(bucketDir, 0755); err != nil {
		t.Fatalf("MkdirAll failed: %v", err)
	}

	// File 1: 499 bytes, age 12 hours
	f1 := filepath.Join(bucketDir, "0000000000000000000000000000000000000000000000000000000000000001")
	if err := os.WriteFile(f1, make([]byte, 499), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	t1 := now.Add(-12 * time.Hour)
	_ = os.Chtimes(f1, t1, t1)

	// File 2: 1 byte, age 10 hours
	f2 := filepath.Join(bucketDir, "0000000000000000000000000000000000000000000000000000000000000002")
	if err := os.WriteFile(f2, make([]byte, 1), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	t2 := now.Add(-10 * time.Hour)
	_ = os.Chtimes(f2, t2, t2)

	// File 3: 1300 bytes, age 5 hours
	f3 := filepath.Join(bucketDir, "0000000000000000000000000000000000000000000000000000000000000003")
	if err := os.WriteFile(f3, make([]byte, 1300), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	t3 := now.Add(-5 * time.Hour)
	_ = os.Chtimes(f3, t3, t3)

	// Reset RNG so estimateCutoffAge samples the exact same bucketDir
	ev.rand = rand.New(rand.NewSource(42))

	reclaimed, deleted, err := ev.EvictOnce(context.Background())
	if err != nil {
		t.Fatalf("EvictOnce failed: %v", err)
	}

	// With exact targetReclaimBytes (500):
	// - Bin 12 has 499 bytes: accumulated (499) < reclaimTargetVal (500).
	// - Bin 10 has 1 byte: accumulated (499 + 1 = 500) >= reclaimTargetVal (500).
	//   cutoffHours = 10, cutoff = now - 10h.
	// f1 (12h) and f2 (10h) are evicted (deleted = 2, reclaimed = 500). f3 (5h) is retained.
	//
	// If targetReclaimBytes was mutated to 499 (-1):
	// accumulated (499) >= 499 at bin 12, cutoffHours becomes 12, so only f1 is evicted (deleted = 1, reclaimed = 499).
	//
	// If targetReclaimBytes was mutated to 501 (+1):
	// accumulated (500) < 501 at bin 10, cutoffHours becomes 5, and all 3 files are evicted (deleted = 3, reclaimed = 1800).
	if deleted != 2 {
		t.Errorf("deleted = %d, want 2", deleted)
	}
	if reclaimed != 500 {
		t.Errorf("reclaimed = %d, want 500", reclaimed)
	}
	if _, err := os.Stat(f1); !os.IsNotExist(err) {
		t.Errorf("expected f1 to be deleted, err: %v", err)
	}
	if _, err := os.Stat(f2); !os.IsNotExist(err) {
		t.Errorf("expected f2 to be deleted, err: %v", err)
	}
	if _, err := os.Stat(f3); err != nil {
		t.Errorf("expected f3 to exist, err: %v", err)
	}
}

func TestEvictor_DeriveCutoffAge_ExactTargetBoundary(t *testing.T) {
	hist := make([]int64, 30*24+1)
	hist[12] = 499
	hist[10] = 1
	hist[5] = 1300
	stats := sampleStats{
		histogram:  hist,
		totalBytes: 1800,
		totalCount: 3,
		maxDays:    30,
	}

	ev := &Evictor{config: DefaultEvictorConfig()}
	flight := ev.newFlight(ev.snapshot())
	now := time.Now()

	// effectiveTotal = 2000, effectiveFree = 200 => occupancy = 1800.
	// reclaimTarget = 500 => targetFraction = 500/1800.
	// reclaimTargetVal = int64(1800 * (500/1800)) = 500.
	// Bin 12 (499) is < 500.
	// Bin 10 (499 + 1 = 500) is >= 500 => cutoffHours = 10.
	// If reclaimTargetVal is mutated by -1 (reclaimTargetVal = 499):
	// Bin 12 (499) is >= 499 => cutoffHours = 12 (fails!).
	_, cutoffHours := flight.deriveCutoffAge(stats, 2000, 200, 500, now)
	if cutoffHours != 10 {
		t.Errorf("deriveCutoffAge cutoffHours = %d, want 10", cutoffHours)
	}

	// Boundary check for reclaimTarget = 499:
	_, cutoffHours499 := flight.deriveCutoffAge(stats, 2000, 200, 499, now)
	if cutoffHours499 != 12 {
		t.Errorf("deriveCutoffAge cutoffHours for 499 = %d, want 12", cutoffHours499)
	}

	// Boundary check for reclaimTarget = 501:
	_, cutoffHours501 := flight.deriveCutoffAge(stats, 2000, 200, 501, now)
	if cutoffHours501 != 5 {
		t.Errorf("deriveCutoffAge cutoffHours for 501 = %d, want 5", cutoffHours501)
	}
}

func TestEvictor_Snapshot_Fields(t *testing.T) {
	tempDir := t.TempDir()
	cfg := EvictorConfig{
		MinFreeSpace:    "20%",
		TargetFreeSpace: "30%",
		ReservedSpaceGB: 50,
		MinBlobAge:      10 * time.Minute,
	}
	stats := DiskStats{TotalBytes: 500 * 1024 * 1024 * 1024, FreeBytes: 400 * 1024 * 1024 * 1024}
	ev, err := NewEvictor(tempDir, cfg, func(string) (DiskStats, error) {
		return stats, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	snap := ev.snapshot(stats)
	expectedMin := int64(float64(450*1024*1024*1024) * 0.20)
	expectedTarget := int64(float64(450*1024*1024*1024) * 0.30)
	if snap.minFreeBytes != expectedMin {
		t.Errorf("snap.minFreeBytes = %d, want %d", snap.minFreeBytes, expectedMin)
	}
	if snap.targetFreeBytes != expectedTarget {
		t.Errorf("snap.targetFreeBytes = %d, want %d", snap.targetFreeBytes, expectedTarget)
	}
	if snap.reservedBytes != 50*1024*1024*1024 {
		t.Errorf("snap.reservedBytes = %d, want 50GB", snap.reservedBytes)
	}
	if snap.minBlobAge != 10*time.Minute {
		t.Errorf("snap.minBlobAge = %v, want 10m", snap.minBlobAge)
	}
}

// linkOutside gives the file at path a second name outside the cache, the way
// casdownloader links a blob into a workspace, and returns that name.
func linkOutside(t *testing.T, path string) string {
	t.Helper()
	name := filepath.Join(t.TempDir(), "linked")
	if err := os.Link(path, name); err != nil {
		t.Fatalf("os.Link(%q, %q) failed: %v", path, name, err)
	}
	return name
}

func TestEvictStream_SkipsLinkedBlobs(t *testing.T) {
	tempDir := t.TempDir()
	store, err := New(tempDir)
	if err != nil {
		t.Fatalf("New failed: %v", err)
	}

	now := time.Now()
	mTime := now.Add(-5 * time.Hour)
	linkedHash := fmt.Sprintf("11%02x%060x", 1, 1)
	linkedData := []byte("linked-content-that-a-workspace-still-uses")
	unlinkedHash := fmt.Sprintf("11%02x%060x", 2, 2)
	unlinkedData := []byte("unlinked-content")
	for hash, data := range map[string][]byte{linkedHash: linkedData, unlinkedHash: unlinkedData} {
		if err := store.Write(hash, data); err != nil {
			t.Fatalf("Write failed: %v", err)
		}
		_ = os.Chtimes(store.blobPath(hash), mTime, mTime)
	}
	outside := linkOutside(t, store.blobPath(linkedHash))

	// Free space never reaches the target, so the flight walks every bucket.
	cfg := DefaultEvictorConfig()
	cfg.ReservedSpaceGB = 0
	ev, err := NewEvictor(tempDir, cfg, func(string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1000, FreeBytes: 0}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}
	snap := ev.snapshot()
	snap.reservedBytes = 0
	cutoff := now.Add(-1 * time.Hour)

	flight := ev.newFlight(snap)
	reclaimed, deleted, err := flight.evictStream(context.Background(), cutoff, 800, false)
	if err != nil {
		t.Fatalf("evictStream failed: %v", err)
	}
	if deleted != 1 || reclaimed != int64(len(unlinkedData)) {
		t.Errorf("evictStream() = (reclaimed %d, deleted %d), want (%d, 1)", reclaimed, deleted, len(unlinkedData))
	}
	if !store.Has(linkedHash) {
		t.Errorf("linked blob %s was evicted, want it kept while linked elsewhere", linkedHash)
	}
	if store.Has(unlinkedHash) {
		t.Errorf("unlinked blob %s was kept, want it evicted", unlinkedHash)
	}
	if flight.skippedLinkedFiles != 1 || flight.skippedLinkedBytes != int64(len(linkedData)) {
		t.Errorf("skipped linked = (%d files, %d bytes), want (1, %d)", flight.skippedLinkedFiles, flight.skippedLinkedBytes, len(linkedData))
	}

	// Once the outside name is gone, the cache holds the last name and
	// eviction reclaims the bytes.
	if err := os.Remove(outside); err != nil {
		t.Fatalf("os.Remove(%q) failed: %v", outside, err)
	}
	flight = ev.newFlight(snap)
	reclaimed, deleted, err = flight.evictStream(context.Background(), cutoff, 800, false)
	if err != nil {
		t.Fatalf("evictStream failed: %v", err)
	}
	if deleted != 1 || reclaimed != int64(len(linkedData)) {
		t.Errorf("evictStream() after unlink = (reclaimed %d, deleted %d), want (%d, 1)", reclaimed, deleted, len(linkedData))
	}
	if store.Has(linkedHash) {
		t.Errorf("blob %s was kept after its outside link was removed, want it evicted", linkedHash)
	}
	if flight.skippedLinkedFiles != 0 || flight.skippedLinkedBytes != 0 {
		t.Errorf("skipped linked after unlink = (%d files, %d bytes), want (0, 0)", flight.skippedLinkedFiles, flight.skippedLinkedBytes)
	}
}

func TestEvictStream_EmergencyModeSkipsLinkedBlobs(t *testing.T) {
	tempDir := t.TempDir()
	store, err := New(tempDir)
	if err != nil {
		t.Fatalf("New failed: %v", err)
	}

	now := time.Now()
	// A large blob newer than the cutoff, which emergency mode would
	// otherwise evict regardless of age.
	hash := "3300" + strings.Repeat("0", 60)
	largeData := make([]byte, emergencyBlobSizeThreshold+1024)
	if err := store.Write(hash, largeData); err != nil {
		t.Fatalf("Write failed: %v", err)
	}
	p := store.blobPath(hash)
	modTime := now.Add(-30 * time.Minute)
	_ = os.Chtimes(p, modTime, modTime)
	linkOutside(t, p)

	ev, err := NewEvictor(tempDir, DefaultEvictorConfig(), func(string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1000 * 1024 * 1024, FreeBytes: 10 * 1024 * 1024}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	flight := ev.newFlight(ev.snapshot())
	reclaimed, deleted, err := flight.evictStream(context.Background(), now.Add(-1*time.Hour), 500*1024*1024, true)
	if err != nil {
		t.Fatalf("evictStream failed: %v", err)
	}
	if deleted != 0 || reclaimed != 0 {
		t.Errorf("emergency mode evictStream() = (reclaimed %d, deleted %d), want (0, 0)", reclaimed, deleted)
	}
	if !store.Has(hash) {
		t.Errorf("linked large blob %s was evicted in emergency mode, want it kept", hash)
	}
	if flight.skippedLinkedFiles != 1 || flight.skippedLinkedBytes != int64(len(largeData)) {
		t.Errorf("skipped linked = (%d files, %d bytes), want (1, %d)", flight.skippedLinkedFiles, flight.skippedLinkedBytes, len(largeData))
	}
}

func TestBuildAgeHistogram_ExcludesLinkedBlobs(t *testing.T) {
	tempDir := t.TempDir()
	now := time.Now()

	cfg := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "25%",
		SampleBuckets:   1,
		MinBlobAge:      10 * time.Minute,
	}
	ev, err := NewEvictor(tempDir, cfg, nil)
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ev.rand = rand.New(rand.NewSource(42))
	bucketDir := ev.pickRandomBuckets(1)[0]
	if err := os.MkdirAll(bucketDir, 0755); err != nil {
		t.Fatalf("MkdirAll failed: %v", err)
	}

	mTime := now.Add(-2 * time.Hour)
	unlinked := filepath.Join(bucketDir, "0000000000000000000000000000000000000000000000000000000000000001")
	if err := os.WriteFile(unlinked, make([]byte, 1024), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	_ = os.Chtimes(unlinked, mTime, mTime)

	linked := filepath.Join(bucketDir, "0000000000000000000000000000000000000000000000000000000000000002")
	if err := os.WriteFile(linked, make([]byte, 10*1024), 0644); err != nil {
		t.Fatalf("WriteFile failed: %v", err)
	}
	_ = os.Chtimes(linked, mTime, mTime)
	linkOutside(t, linked)

	// Reset RNG so buildAgeHistogram samples the exact same bucketDir.
	ev.rand = rand.New(rand.NewSource(42))
	stats := ev.newFlight(ev.snapshot()).buildAgeHistogram(now)

	if stats.totalCount != 1 {
		t.Errorf("stats.totalCount = %d, want 1 (linked blob excluded)", stats.totalCount)
	}
	if stats.totalBytes != 1024 {
		t.Errorf("stats.totalBytes = %d, want 1024 (linked blob excluded)", stats.totalBytes)
	}
}

func TestEvictor_EvictOnce_RecordsSkippedLinkedStats(t *testing.T) {
	tempDir := t.TempDir()
	now := time.Now()

	cfg := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "35%",
		ReservedSpaceGB: 0,
		CheckInterval:   10 * time.Second,
		SampleBuckets:   1,
		BatchSize:       100,
		MinBlobAge:      1 * time.Hour,
	}

	// TotalBytes = 2000, FreeBytes = 200, so targetReclaimBytes = 700 - 200 =
	// 500 against an occupancy of 1800.
	ev, err := NewEvictor(tempDir, cfg, func(string) (DiskStats, error) {
		return DiskStats{TotalBytes: 2000, FreeBytes: 200}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor failed: %v", err)
	}

	ev.rand = rand.New(rand.NewSource(42))
	bucketDir := ev.pickRandomBuckets(1)[0]
	if err := os.MkdirAll(bucketDir, 0755); err != nil {
		t.Fatalf("MkdirAll failed: %v", err)
	}

	writeBlob := func(name string, size int, age time.Duration) string {
		t.Helper()
		p := filepath.Join(bucketDir, name)
		if err := os.WriteFile(p, make([]byte, size), 0644); err != nil {
			t.Fatalf("WriteFile failed: %v", err)
		}
		mTime := now.Add(-age)
		_ = os.Chtimes(p, mTime, mTime)
		return p
	}
	// The oldest blob is linked elsewhere. The histogram excludes it, so the
	// remaining 1800 bytes give reclaimTargetVal = 500, reached at the 10h bin.
	// The linked blob is older than that cutoff, so only the evictStream check
	// keeps it from being unlinked and miscounted as 600 reclaimed bytes.
	linked := writeBlob("0000000000000000000000000000000000000000000000000000000000000001", 600, 12*time.Hour)
	older := writeBlob("0000000000000000000000000000000000000000000000000000000000000002", 500, 10*time.Hour)
	newer := writeBlob("0000000000000000000000000000000000000000000000000000000000000003", 1300, 5*time.Hour)
	linkOutside(t, linked)

	// Reset RNG so estimateCutoffAge samples the exact same bucketDir.
	ev.rand = rand.New(rand.NewSource(42))
	reclaimed, deleted, err := ev.EvictOnce(context.Background())
	if err != nil {
		t.Fatalf("EvictOnce failed: %v", err)
	}

	if deleted != 1 || reclaimed != 500 {
		t.Errorf("EvictOnce() = (reclaimed %d, deleted %d), want (500, 1)", reclaimed, deleted)
	}
	if _, err := os.Stat(linked); err != nil {
		t.Errorf("expected linked blob to exist, err: %v", err)
	}
	if _, err := os.Stat(older); !os.IsNotExist(err) {
		t.Errorf("expected older blob to be deleted, err: %v", err)
	}
	if _, err := os.Stat(newer); err != nil {
		t.Errorf("expected newer blob to exist, err: %v", err)
	}

	got := ev.Stats()
	if got.LastSkippedLinkedFiles != 1 || got.LastSkippedLinkedBytes != 600 {
		t.Errorf("Stats() skipped linked = (%d files, %d bytes), want (1, 600)", got.LastSkippedLinkedFiles, got.LastSkippedLinkedBytes)
	}
}

func TestIsTempFile(t *testing.T) {
	validHash := "0000000000000000000000000000000000000000000000000000000000000001"
	tests := []struct {
		name  string
		entry string
		isDir bool
		want  bool
	}{
		{name: "staging_temp_file", entry: ".tmp." + validHash + ".12345.1", isDir: false, want: true},
		{name: "temp_directory", entry: ".tmp.dir", isDir: true, want: false},
		{name: "valid_blob", entry: validHash, isDir: false, want: false},
		{name: "evict_lock", entry: evictLockName, isDir: false, want: false},
		{name: "cap_check", entry: CapCheckName, isDir: false, want: false},
		{name: "other_dotfile", entry: ".other", isDir: false, want: false},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			if got := isTempFile(tc.entry, tc.isDir); got != tc.want {
				t.Errorf("isTempFile(%q, %v) = %v, want %v", tc.entry, tc.isDir, got, tc.want)
			}
		})
	}
	if got := (&Evictor{}).effectiveStaleTempAge(); got != defaultStaleTempAge {
		t.Errorf("(&Evictor{}).effectiveStaleTempAge() = %v, want %v", got, defaultStaleTempAge)
	}
}

func TestEvictor_EvictOnce_ReapsStaleTempFilesOnly(t *testing.T) {
	tempDir := t.TempDir()
	now := time.Now()

	cfg := EvictorConfig{
		MinFreeSpace:    "15%",
		TargetFreeSpace: "25%",
		ReservedSpaceGB: 0,
		CheckInterval:   10 * time.Second,
		SampleBuckets:   16,
		BatchSize:       200,
		MinBlobAge:      10 * time.Minute,
	}
	ev, err := NewEvictor(tempDir, cfg, func(string) (DiskStats, error) {
		return DiskStats{TotalBytes: 10000, FreeBytes: 1000}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor() failed: %v", err)
	}
	ev.layout = Layout256

	// Seed the RNG so estimateCutoffAge deterministically samples bucketDir.
	ev.rand = rand.New(rand.NewSource(42))
	bucketDir := ev.pickRandomBuckets(1)[0]
	bucketHex := filepath.Base(bucketDir)
	if err := os.MkdirAll(bucketDir, 0755); err != nil {
		t.Fatalf("os.MkdirAll(%q) failed: %v", bucketDir, err)
	}

	writeAged := func(path string, size int, age time.Duration) {
		t.Helper()
		if err := os.WriteFile(path, make([]byte, size), 0644); err != nil {
			t.Fatalf("os.WriteFile(%q) failed: %v", path, err)
		}
		mTime := now.Add(-age)
		if err := os.Chtimes(path, mTime, mTime); err != nil {
			t.Fatalf("os.Chtimes(%q) failed: %v", path, err)
		}
	}

	// Include a 49.5h-old blob and a 24h-old blob so the sampled LRU cutoff
	// lands around 49h ago (much older than the 1h stale-temp threshold).
	// The 2h-old stale temp must still be reaped independently of the blob
	// cutoff while the 24h-old blob is spared.
	oldBlob := filepath.Join(bucketDir, bucketHex+strings.Repeat("0", 61)+"1")
	midBlob := filepath.Join(bucketDir, bucketHex+strings.Repeat("0", 61)+"2")
	youngBlob := filepath.Join(bucketDir, bucketHex+strings.Repeat("0", 61)+"3")
	staleTemp := filepath.Join(bucketDir, ".tmp."+bucketHex+strings.Repeat("0", 61)+"4.1.1")
	freshTemp := filepath.Join(bucketDir, ".tmp."+bucketHex+strings.Repeat("0", 61)+"5.1.2")
	tempSubDir := filepath.Join(bucketDir, ".tmp.subdir")
	rootLock := filepath.Join(tempDir, evictLockName)
	rootCapCheck := filepath.Join(tempDir, CapCheckName)

	writeAged(oldBlob, 4096, 49*time.Hour+30*time.Minute)
	writeAged(midBlob, 4096, 24*time.Hour)
	writeAged(youngBlob, 1024, 2*time.Minute)
	writeAged(staleTemp, 4096, 2*time.Hour)
	writeAged(freshTemp, 2048, 10*time.Minute)
	writeAged(rootLock, 16, 2*time.Hour)
	writeAged(rootCapCheck, 16, 2*time.Hour)
	if err := os.MkdirAll(tempSubDir, 0755); err != nil {
		t.Fatalf("os.MkdirAll(%q) failed: %v", tempSubDir, err)
	}

	ev.rand = rand.New(rand.NewSource(42))
	flight := ev.newFlight(ev.snapshot(DiskStats{TotalBytes: 10000, FreeBytes: 1000}))
	reclaimed, deleted, err := flight.run(t.Context())
	if err != nil {
		t.Fatalf("flight.run() failed: %v", err)
	}
	if deleted != 2 || reclaimed != 8192 {
		t.Errorf("flight.run() = (reclaimed %d, deleted %d), want (8192, 2)", reclaimed, deleted)
	}
	if flight.reapedTempFiles != 1 || flight.reapedTempBytes != 4096 {
		t.Errorf("flight reaped temps = (%d files, %d bytes), want (1, 4096)", flight.reapedTempFiles, flight.reapedTempBytes)
	}

	for _, removed := range []string{oldBlob, staleTemp} {
		if _, err := os.Stat(removed); !os.IsNotExist(err) {
			t.Errorf("os.Stat(%q) = %v, want os.ErrNotExist", removed, err)
		}
	}
	for _, keep := range []string{midBlob, freshTemp, youngBlob, tempSubDir, rootLock, rootCapCheck} {
		if _, err := os.Stat(keep); err != nil {
			t.Errorf("os.Stat(%q) = %v, want nil (should not be deleted)", keep, err)
		}
	}
}

func TestSampleStats_AddBucket_StaleTempAge(t *testing.T) {
	bucketDir := t.TempDir()
	now := time.Now()

	writeAged := func(name string, age time.Duration) {
		t.Helper()
		p := filepath.Join(bucketDir, name)
		if err := os.WriteFile(p, []byte("tmp"), 0644); err != nil {
			t.Fatalf("os.WriteFile(%q) failed: %v", p, err)
		}
		mTime := now.Add(-age)
		if err := os.Chtimes(p, mTime, mTime); err != nil {
			t.Fatalf("os.Chtimes(%q) failed: %v", p, err)
		}
	}

	writeAged(".tmp.old.1.1", 2*time.Hour)
	writeAged(".tmp.mid.1.2", 30*time.Minute)
	writeAged(".tmp.fresh.1.3", 5*time.Minute)

	// Zero staleTempAge must fall back to defaultStaleTempAge (1h), counting
	// only the 2h-old file and ignoring the 30m and 5m files.
	defaultStats := newSampleStats(defaultMaxAgeDays)
	defaultStats.addBucket(bucketDir, now, 10*time.Minute, 0)
	if defaultStats.staleTempCount != 1 {
		t.Errorf("addBucket(staleTempAge=0) staleTempCount = %d, want 1", defaultStats.staleTempCount)
	}

	// Explicit positive staleTempAge (10m) must be honored rather than
	// overwritten with defaultStaleTempAge (1h), counting both 2h and 30m files.
	customStats := newSampleStats(defaultMaxAgeDays)
	customStats.addBucket(bucketDir, now, 10*time.Minute, 10*time.Minute)
	if customStats.staleTempCount != 2 {
		t.Errorf("addBucket(staleTempAge=10m) staleTempCount = %d, want 2", customStats.staleTempCount)
	}
}

func TestStorage_CheckAndEvict_ReapsStaleTempWhenAllBlobsPinned(t *testing.T) {
	tempDir := t.TempDir()
	now := time.Now()

	store, err := New(tempDir, WithLayout(Layout256))
	if err != nil {
		t.Fatalf("storage.New() failed: %v", err)
	}
	cfg := EvictorConfig{
		MinFreeSpace:    "20%",
		TargetFreeSpace: "40%",
		ReservedSpaceGB: 0,
		SampleBuckets:   64,
		BatchSize:       200,
		MinBlobAge:      10 * time.Minute,
	}
	ev, err := NewEvictor(tempDir, cfg, func(string) (DiskStats, error) {
		return DiskStats{TotalBytes: 10000, FreeBytes: 1000}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor() failed: %v", err)
	}
	store.SetEvictor(ev)

	// Pick a bucket that RNG seed 42 deterministically samples first so
	// unreachable() is exercised on every run.
	ev.rand = rand.New(rand.NewSource(42))
	bucketHex := filepath.Base(ev.pickRandomBuckets(1)[0])

	hash := bucketHex + strings.Repeat("0", 61) + "1"
	if err := store.Write(hash, make([]byte, 1024)); err != nil {
		t.Fatalf("store.Write(%q) failed: %v", hash, err)
	}
	blobPath := store.blobPath(hash)
	oldTime := now.Add(-2 * time.Hour)
	if err := os.Chtimes(blobPath, oldTime, oldTime); err != nil {
		t.Fatalf("os.Chtimes(%q) failed: %v", blobPath, err)
	}
	linkOutside(t, blobPath)

	// Without any stale temp file, sampling finds only the pinned blob and
	// exits early as unreachable.
	ev.rand = rand.New(rand.NewSource(42))
	noopRes, err := store.CheckAndEvict(t.Context())
	if err != nil {
		t.Fatalf("CheckAndEvict() without stale temp failed: %v", err)
	}
	if noopRes.Outcome != TrimOutcomeNoop || noopRes.SkippedLinked != 1024 {
		t.Fatalf("CheckAndEvict() without stale temp = %+v, want noop with SkippedLinked=1024", noopRes)
	}

	// Adding a stale .tmp.* file in the same sampled bucket must prevent the
	// early unreachable exit and reap the stale temp file.
	staleTemp := filepath.Join(filepath.Dir(blobPath), ".tmp."+hash+".1.1")
	if err := os.WriteFile(staleTemp, make([]byte, 2048), 0644); err != nil {
		t.Fatalf("os.WriteFile(%q) failed: %v", staleTemp, err)
	}
	if err := os.Chtimes(staleTemp, oldTime, oldTime); err != nil {
		t.Fatalf("os.Chtimes(%q) failed: %v", staleTemp, err)
	}

	ev.rand = rand.New(rand.NewSource(42))
	res, err := store.CheckAndEvict(t.Context())
	if err != nil {
		t.Fatalf("CheckAndEvict() failed: %v", err)
	}
	if res.Outcome != TrimOutcomeEvicted {
		t.Errorf("CheckAndEvict().Outcome = %q, want %q", res.Outcome, TrimOutcomeEvicted)
	}
	if res.FilesDeleted != 1 || res.BytesReclaimed != 2048 {
		t.Errorf("CheckAndEvict() deleted=(%d, %d bytes), want (1, 2048)", res.FilesDeleted, res.BytesReclaimed)
	}
	if _, err := os.Stat(staleTemp); !os.IsNotExist(err) {
		t.Errorf("os.Stat(%q) = %v, want os.ErrNotExist", staleTemp, err)
	}
	if _, err := os.Stat(blobPath); err != nil {
		t.Errorf("os.Stat(%q) = %v, want nil (pinned blob must stay)", blobPath, err)
	}
}

func TestEvictor_WorkersClampingAndSnapshot(t *testing.T) {
	tests := []struct {
		name string
		in   int
		want int
	}{
		{name: "negative", in: -3, want: 1},
		{name: "zero", in: 0, want: 1},
		{name: "min", in: 1, want: 1},
		{name: "xfs_default", in: DefaultXFSEvictionWorkers, want: 4},
		{name: "max", in: 16, want: 16},
		{name: "above_max", in: 64, want: 16},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			cfg := DefaultEvictorConfig()
			cfg.Workers = tc.in
			ev, err := NewEvictor(t.TempDir(), cfg, func(string) (DiskStats, error) {
				return DiskStats{TotalBytes: 1000 << 30, FreeBytes: 500 << 30}, nil
			})
			if err != nil {
				t.Fatalf("NewEvictor(Workers=%d) failed: %v", tc.in, err)
			}
			if got := ev.Config().Workers; got != tc.want {
				t.Errorf("NewEvictor(Workers=%d).Config().Workers = %d, want %d", tc.in, got, tc.want)
			}
			if got := ev.snapshot().workers; got != tc.want {
				t.Errorf("ev.snapshot().workers = %d, want %d", got, tc.want)
			}

			upd := ev.Config()
			upd.Workers = tc.in
			if err := ev.UpdateConfig(upd); err != nil {
				t.Fatalf("UpdateConfig(Workers=%d) failed: %v", tc.in, err)
			}
			if got := ev.Config().Workers; got != tc.want {
				t.Errorf("UpdateConfig(Workers=%d).Config().Workers = %d, want %d", tc.in, got, tc.want)
			}
		})
	}
}

func TestIsXFS_NonExistentPath(t *testing.T) {
	if got := IsXFS(filepath.Join(t.TempDir(), "does-not-exist")); got {
		t.Errorf("IsXFS(nonexistent) = %v, want false", got)
	}
	// Calling IsXFS on an existing directory must succeed without panicking on
	// any host filesystem.
	_ = IsXFS(t.TempDir())
}

func TestReadBucketEntries(t *testing.T) {
	dir := t.TempDir()
	wantNames := map[string]bool{
		"bbbb": true,
		"aaaa": true,
		"cccc": true,
		"sub":  true,
	}
	for name := range wantNames {
		p := filepath.Join(dir, name)
		if name == "sub" {
			if err := os.Mkdir(p, 0755); err != nil {
				t.Fatalf("os.Mkdir(%q) failed: %v", p, err)
			}
		} else if err := os.WriteFile(p, []byte(name), 0644); err != nil {
			t.Fatalf("os.WriteFile(%q) failed: %v", p, err)
		}
	}

	entries, err := readBucketEntries(dir)
	if err != nil {
		t.Fatalf("readBucketEntries(%q) failed: %v", dir, err)
	}
	if len(entries) != len(wantNames) {
		t.Fatalf("len(readBucketEntries(%q)) = %d, want %d", dir, len(entries), len(wantNames))
	}
	seen := make(map[string]bool, len(entries))
	for _, entry := range entries {
		seen[entry.Name()] = true
		if entry.Name() == "sub" && !entry.IsDir() {
			t.Errorf("entry %q IsDir() = false, want true", entry.Name())
		}
	}
	for name := range wantNames {
		if !seen[name] {
			t.Errorf("readBucketEntries(%q) missing entry %q", dir, name)
		}
	}

	if _, err := readBucketEntries(filepath.Join(dir, "missing")); err == nil {
		t.Errorf("readBucketEntries(missing) = nil error, want non-nil error")
	}
}

func TestEvictStream_ParallelWorkers(t *testing.T) {
	tempDir := t.TempDir()
	store, err := New(tempDir, WithLayout(Layout256))
	if err != nil {
		t.Fatalf("New() failed: %v", err)
	}

	now := time.Now()
	oldTime := now.Add(-5 * time.Hour)
	youngTime := now.Add(-2 * time.Minute)

	const numBuckets = 64
	var wantReclaimed int64
	var wantDeleted int
	var wantReapedTemp int64
	var wantReapedTempBytes int64
	var wantSkippedLinked int64
	var wantSkippedLinkedBytes int64
	var keepPaths []string
	var removePaths []string

	for b := 0; b < numBuckets; b++ {
		prefix := fmt.Sprintf("%02x", b)
		// 2 eligible old blobs per bucket.
		for j := 0; j < 2; j++ {
			hash := fmt.Sprintf("%s%062x", prefix, j+1)
			data := make([]byte, 512)
			if err := store.Write(hash, data); err != nil {
				t.Fatalf("store.Write(%q) failed: %v", hash, err)
			}
			p := store.blobPath(hash)
			if err := os.Chtimes(p, oldTime, oldTime); err != nil {
				t.Fatalf("os.Chtimes(%q) failed: %v", p, err)
			}
			removePaths = append(removePaths, p)
			wantDeleted++
			wantReclaimed += int64(len(data))
		}

		// 1 young blob per bucket (must remain).
		youngHash := fmt.Sprintf("%s%062x", prefix, 100)
		if err := store.Write(youngHash, make([]byte, 256)); err != nil {
			t.Fatalf("store.Write(%q) failed: %v", youngHash, err)
		}
		youngPath := store.blobPath(youngHash)
		if err := os.Chtimes(youngPath, youngTime, youngTime); err != nil {
			t.Fatalf("os.Chtimes(%q) failed: %v", youngPath, err)
		}
		keepPaths = append(keepPaths, youngPath)

		// 1 stale temp file in every even bucket (must be reaped).
		if b%2 == 0 {
			tmpPath := filepath.Join(filepath.Dir(youngPath), ".tmp."+youngHash+".1.1")
			if err := os.WriteFile(tmpPath, make([]byte, 128), 0644); err != nil {
				t.Fatalf("os.WriteFile(%q) failed: %v", tmpPath, err)
			}
			if err := os.Chtimes(tmpPath, oldTime, oldTime); err != nil {
				t.Fatalf("os.Chtimes(%q) failed: %v", tmpPath, err)
			}
			removePaths = append(removePaths, tmpPath)
			wantDeleted++
			wantReclaimed += 128
			wantReapedTemp++
			wantReapedTempBytes += 128
		}

		// 1 linked old blob in every 4th bucket (must be skipped).
		if b%4 == 0 {
			linkedHash := fmt.Sprintf("%s%062x", prefix, 200)
			if err := store.Write(linkedHash, make([]byte, 300)); err != nil {
				t.Fatalf("store.Write(%q) failed: %v", linkedHash, err)
			}
			linkedPath := store.blobPath(linkedHash)
			if err := os.Chtimes(linkedPath, oldTime, oldTime); err != nil {
				t.Fatalf("os.Chtimes(%q) failed: %v", linkedPath, err)
			}
			linkOutside(t, linkedPath)
			keepPaths = append(keepPaths, linkedPath)
			wantSkippedLinked++
			wantSkippedLinkedBytes += 300
		}
	}

	cfg := DefaultEvictorConfig()
	cfg.ReservedSpaceGB = 0
	cfg.Workers = 4
	ev, err := NewEvictor(tempDir, cfg, func(string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1 << 30, FreeBytes: 0}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor() failed: %v", err)
	}
	store.SetEvictor(ev)

	flight := ev.newFlight(ev.snapshot())
	reclaimed, deleted, err := flight.evictStream(t.Context(), now.Add(-1*time.Hour), 500<<20, false)
	if err != nil {
		t.Fatalf("evictStream(workers=4) failed: %v", err)
	}
	if deleted != wantDeleted || reclaimed != wantReclaimed {
		t.Errorf("evictStream(workers=4) = (reclaimed %d, deleted %d), want (%d, %d)", reclaimed, deleted, wantReclaimed, wantDeleted)
	}
	if flight.reapedTempFiles != wantReapedTemp || flight.reapedTempBytes != wantReapedTempBytes {
		t.Errorf("reaped temps = (%d files, %d bytes), want (%d, %d)", flight.reapedTempFiles, flight.reapedTempBytes, wantReapedTemp, wantReapedTempBytes)
	}
	if flight.skippedLinkedFiles != wantSkippedLinked || flight.skippedLinkedBytes != wantSkippedLinkedBytes {
		t.Errorf("skipped linked = (%d files, %d bytes), want (%d, %d)", flight.skippedLinkedFiles, flight.skippedLinkedBytes, wantSkippedLinked, wantSkippedLinkedBytes)
	}
	for _, p := range removePaths {
		if _, err := os.Stat(p); !os.IsNotExist(err) {
			t.Errorf("os.Stat(%q) = %v, want os.ErrNotExist", p, err)
		}
	}
	for _, p := range keepPaths {
		if _, err := os.Stat(p); err != nil {
			t.Errorf("os.Stat(%q) = %v, want nil", p, err)
		}
	}
}

func TestEvictStream_ParallelWorkers_EarlyStopReclaimGoal(t *testing.T) {
	tempDir := t.TempDir()
	store, err := New(tempDir, WithLayout(Layout256))
	if err != nil {
		t.Fatalf("New() failed: %v", err)
	}

	now := time.Now()
	oldTime := now.Add(-5 * time.Hour)
	const totalFiles = 128
	const fileSize = 1024
	for i := 0; i < totalFiles; i++ {
		hash := fmt.Sprintf("%02x%062x", i, i+1)
		if err := store.Write(hash, make([]byte, fileSize)); err != nil {
			t.Fatalf("store.Write(%q) failed: %v", hash, err)
		}
		if err := os.Chtimes(store.blobPath(hash), oldTime, oldTime); err != nil {
			t.Fatalf("os.Chtimes() failed: %v", err)
		}
	}

	cfg := DefaultEvictorConfig()
	cfg.ReservedSpaceGB = 0
	cfg.Workers = 4
	ev, err := NewEvictor(tempDir, cfg, func(string) (DiskStats, error) {
		return DiskStats{TotalBytes: 1 << 30, FreeBytes: 0}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor() failed: %v", err)
	}
	store.SetEvictor(ev)

	flight := ev.newFlight(ev.snapshot())
	flight.reclaimGoal = 10 * fileSize

	reclaimed, deleted, err := flight.evictStream(t.Context(), now.Add(-1*time.Hour), 500<<20, false)
	if err != nil {
		t.Fatalf("evictStream(workers=4, reclaimGoal) failed: %v", err)
	}
	if reclaimed < flight.reclaimGoal {
		t.Errorf("reclaimed = %d, want >= %d", reclaimed, flight.reclaimGoal)
	}
	// Workers stop immediately once reclaimGoal is crossed, so at most
	// workers-1 extra files can be in-flight at the same instant.
	if deleted >= totalFiles {
		t.Errorf("deleted = %d, want early stop well below %d total files", deleted, totalFiles)
	}
}

func TestEvictStream_ParallelWorkers_EarlyStopTargetFree(t *testing.T) {
	tempDir := t.TempDir()
	store, err := New(tempDir, WithLayout(Layout256))
	if err != nil {
		t.Fatalf("New() failed: %v", err)
	}

	now := time.Now()
	oldTime := now.Add(-5 * time.Hour)
	const totalFiles = 128
	for i := 0; i < totalFiles; i++ {
		hash := fmt.Sprintf("%02x%062x", i, i+1)
		if err := store.Write(hash, make([]byte, 512)); err != nil {
			t.Fatalf("store.Write(%q) failed: %v", hash, err)
		}
		if err := os.Chtimes(store.blobPath(hash), oldTime, oldTime); err != nil {
			t.Fatalf("os.Chtimes() failed: %v", err)
		}
	}

	cfg := DefaultEvictorConfig()
	cfg.ReservedSpaceGB = 0
	cfg.Workers = 4
	var statfsCalls atomic.Int32
	ev, err := NewEvictor(tempDir, cfg, func(string) (DiskStats, error) {
		statfsCalls.Add(1)
		return DiskStats{TotalBytes: 1000, FreeBytes: 900}, nil
	})
	if err != nil {
		t.Fatalf("NewEvictor() failed: %v", err)
	}
	store.SetEvictor(ev)

	snap := ev.snapshot()
	statfsCalls.Store(0) // Reset count after snapshot().
	snap.batchSize = 10
	snap.batchDelay = 0
	snap.reservedBytes = 0
	flight := ev.newFlight(snap)

	_, deleted, err := flight.evictStream(t.Context(), now.Add(-1*time.Hour), 800, false)
	if err != nil {
		t.Fatalf("evictStream(workers=4, targetFree) failed: %v", err)
	}
	// statfs fires on aggregate unlink #10 (not waiting for all 4 workers to
	// each unlink 10 files), so overshoot stays well below workers*batchSize.
	if deleted < 10 || deleted >= 40 {
		t.Errorf("deleted = %d, want in [10, 40) (aggregate statfs at batchSize=10)", deleted)
	}
	if calls := statfsCalls.Load(); calls < 1 {
		t.Errorf("statfsCalls = %d, want >= 1", calls)
	}
}

func TestEvictStream_ParallelWorkers_CancelAndStop(t *testing.T) {
	const (
		numBuckets = 64
		perBucket  = 4
		totalFiles = numBuckets * perBucket
		blobSize   = 512
	)
	populate := func(t *testing.T) (*Storage, time.Time) {
		t.Helper()
		store, err := New(t.TempDir(), WithLayout(Layout256))
		if err != nil {
			t.Fatalf("New() failed: %v", err)
		}
		now := time.Now()
		oldTime := now.Add(-5 * time.Hour)
		for b := 0; b < numBuckets; b++ {
			prefix := fmt.Sprintf("%02x", b)
			for j := 0; j < perBucket; j++ {
				hash := fmt.Sprintf("%s%062x", prefix, j+1)
				if err := store.Write(hash, make([]byte, blobSize)); err != nil {
					t.Fatalf("store.Write(%q) failed: %v", hash, err)
				}
				if err := os.Chtimes(store.blobPath(hash), oldTime, oldTime); err != nil {
					t.Fatalf("os.Chtimes() failed: %v", err)
				}
			}
		}
		return store, now
	}

	t.Run("context_canceled_before_start", func(t *testing.T) {
		cfg := DefaultEvictorConfig()
		cfg.Workers = 4
		ev, err := NewEvictor(t.TempDir(), cfg, func(string) (DiskStats, error) {
			return DiskStats{TotalBytes: 1000, FreeBytes: 0}, nil
		})
		if err != nil {
			t.Fatalf("NewEvictor() failed: %v", err)
		}

		ctx, cancel := context.WithCancel(t.Context())
		cancel()

		flight := ev.newFlight(ev.snapshot())
		_, _, err = flight.evictStream(ctx, time.Now(), 500, false)
		if err != context.Canceled {
			t.Errorf("evictStream(canceled ctx) err = %v, want context.Canceled", err)
		}
	})

	t.Run("stop_chan_closed_before_start", func(t *testing.T) {
		cfg := DefaultEvictorConfig()
		cfg.Workers = 4
		ev, err := NewEvictor(t.TempDir(), cfg, func(string) (DiskStats, error) {
			return DiskStats{TotalBytes: 1000, FreeBytes: 0}, nil
		})
		if err != nil {
			t.Fatalf("NewEvictor() failed: %v", err)
		}
		close(ev.stopChan)

		flight := ev.newFlight(ev.snapshot())
		reclaimed, deleted, err := flight.evictStream(t.Context(), time.Now(), 500, false)
		if err != nil {
			t.Errorf("evictStream(stopped) err = %v, want nil", err)
		}
		if reclaimed != 0 || deleted != 0 {
			t.Errorf("evictStream(stopped) = (reclaimed %d, deleted %d), want (0, 0)", reclaimed, deleted)
		}
	})

	t.Run("mid_flight_context_canceled", func(t *testing.T) {
		store, now := populate(t)
		ctx, cancel := context.WithCancel(t.Context())
		defer cancel()

		var armed atomic.Bool
		var triggerOnce sync.Once
		cfg := DefaultEvictorConfig()
		cfg.ReservedSpaceGB = 0
		cfg.Workers = 4
		ev, err := NewEvictor(store.RootDir(), cfg, func(string) (DiskStats, error) {
			if armed.Load() {
				triggerOnce.Do(cancel)
			}
			return DiskStats{TotalBytes: 1 << 30, FreeBytes: 0}, nil
		})
		if err != nil {
			t.Fatalf("NewEvictor() failed: %v", err)
		}
		store.SetEvictor(ev)

		snap := ev.snapshot()
		snap.batchSize = 2
		snap.batchDelay = 0
		snap.reservedBytes = 0
		armed.Store(true)

		flight := ev.newFlight(snap)
		reclaimed, deleted, err := flight.evictStream(ctx, now.Add(-1*time.Hour), 500<<20, false)
		if err != context.Canceled {
			t.Errorf("evictStream(mid-flight cancel) err = %v, want context.Canceled", err)
		}
		if deleted < 2 || deleted >= totalFiles {
			t.Errorf("evictStream(mid-flight cancel) deleted = %d, want in [2, %d)", deleted, totalFiles)
		}
		if wantReclaimed := int64(deleted) * blobSize; reclaimed != wantReclaimed {
			t.Errorf("evictStream(mid-flight cancel) reclaimed = %d, want %d", reclaimed, wantReclaimed)
		}
	})

	t.Run("mid_flight_stop_chan_closed", func(t *testing.T) {
		store, now := populate(t)

		var armed atomic.Bool
		var triggerOnce sync.Once
		var ev *Evictor
		cfg := DefaultEvictorConfig()
		cfg.ReservedSpaceGB = 0
		cfg.Workers = 4
		var err error
		ev, err = NewEvictor(store.RootDir(), cfg, func(string) (DiskStats, error) {
			if armed.Load() {
				triggerOnce.Do(func() {
					ev.stopOnce.Do(func() { close(ev.stopChan) })
				})
			}
			return DiskStats{TotalBytes: 1 << 30, FreeBytes: 0}, nil
		})
		if err != nil {
			t.Fatalf("NewEvictor() failed: %v", err)
		}
		store.SetEvictor(ev)

		snap := ev.snapshot()
		snap.batchSize = 2
		snap.batchDelay = 0
		snap.reservedBytes = 0
		armed.Store(true)

		flight := ev.newFlight(snap)
		reclaimed, deleted, err := flight.evictStream(t.Context(), now.Add(-1*time.Hour), 500<<20, false)
		if err != nil {
			t.Errorf("evictStream(mid-flight stop) err = %v, want nil", err)
		}
		if deleted < 2 || deleted >= totalFiles {
			t.Errorf("evictStream(mid-flight stop) deleted = %d, want in [2, %d)", deleted, totalFiles)
		}
		if wantReclaimed := int64(deleted) * blobSize; reclaimed != wantReclaimed {
			t.Errorf("evictStream(mid-flight stop) reclaimed = %d, want %d", reclaimed, wantReclaimed)
		}
	})
}
