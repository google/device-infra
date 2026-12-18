package monitoring

import (
	"slices"
	"strings"
	"testing"
	"time"
)

func TestMonitoringWorkflows(t *testing.T) {
	// Initialize monitoring with a mock/test client name
	Init("test-client")

	expectedEnabled := isBorg || isMurdockdPresent("localhost:2444")
	if enabled != expectedEnabled {
		t.Errorf("enabled = %v, expected %v (isBorg = %v, isMurdockdPresent = %v)", enabled, expectedEnabled, isBorg, isMurdockdPresent("localhost:2444"))
	}

	t.Logf("isBorg: %v", isBorg)
	t.Logf("binaryName: %s", binaryName)
	t.Logf("arch: %s", arch)

	// Record various telemetry data points
	RecordUsage(true, 0, "tradefed")
	RecordUsage(false, 1, "tradefed")

	RecordLatency(true, "OK", 100*time.Millisecond)
	RecordLatency(false, "INTERNAL", 500*time.Millisecond)

	RecordBytes(true, 1024)
	RecordBytes(false, 0)

	// Test new RecordDownloadStats API
	stats := &DownloadStats{
		SizeCold:           100,
		SizeHot:            200,
		CountCold:          1,
		CountHot:           2,
		E2ETimeMS:          300,
		DirRetrieveTimeMS:  50,
		DirPrepareTimeMS:   10,
		FileDownloadTimeMS: 200,
		ChunkRestoreTimeMS: 40,
		DownloadError:      "test-err",
		Caller:             "test-caller",
		Version:            "test-ver",
		BuildID:            "test-bid",
		Branch:             "test-branch",
		Flavor:             "test-flavor",
	}
	RecordDownloadStats(stats, "test-instance", true, false)

	// Test CASProxy metrics APIs
	Init("casproxy")

	testMu.Lock()
	lastRecordedMethod = ""
	testMu.Unlock()
	RecordCacheRequest("ByteStream.Read", true)
	testMu.Lock()
	if lastRecordedMethod != "ByteStream.Read" {
		t.Errorf("RecordCacheRequest: lastRecordedMethod = %q, want %q", lastRecordedMethod, "ByteStream.Read")
	}
	testMu.Unlock()

	testMu.Lock()
	lastRecordedServedBytes = 0
	testMu.Unlock()
	RecordServedBytes("local_cache", 2048)
	testMu.Lock()
	if lastRecordedServedBytes != 2048 {
		t.Errorf("RecordServedBytes: lastRecordedServedBytes = %d, want 2048", lastRecordedServedBytes)
	}
	testMu.Unlock()

	testMu.Lock()
	lastRecordedWANBytes = 0
	testMu.Unlock()
	RecordWANBytes("ByteStream.Read", 4096)
	testMu.Lock()
	if lastRecordedWANBytes != 4096 {
		t.Errorf("RecordWANBytes: lastRecordedWANBytes = %d, want 4096", lastRecordedWANBytes)
	}
	testMu.Unlock()

	testMu.Lock()
	lastRecordedTotal = 0
	testMu.Unlock()
	RecordStorageUsage(100*1024*1024*1024, 25*1024*1024*1024)
	testMu.Lock()
	if lastRecordedTotal != 100*1024*1024*1024 {
		t.Errorf("RecordStorageUsage: lastRecordedTotal = %d, want %d", lastRecordedTotal, int64(100*1024*1024*1024))
	}
	testMu.Unlock()

	testMu.Lock()
	lastRecordedStatus = ""
	testMu.Unlock()
	RecordEvictionRun("evicted", 1024*1024, 5, 25*time.Millisecond)
	testMu.Lock()
	if lastRecordedStatus != "evicted" {
		t.Errorf("RecordEvictionRun: lastRecordedStatus = %q, want %q", lastRecordedStatus, "evicted")
	}
	testMu.Unlock()

	testMu.Lock()
	lastRecordedUpstreamRPC = ""
	testMu.Unlock()
	RecordUpstreamRPC("CAS.BatchReadBlobs", "NOT_FOUND", 120*time.Millisecond)
	testMu.Lock()
	if lastRecordedUpstreamRPC != "CAS.BatchReadBlobs" {
		t.Errorf("RecordUpstreamRPC: lastRecordedUpstreamRPC = %q, want %q", lastRecordedUpstreamRPC, "CAS.BatchReadBlobs")
	}
	testMu.Unlock()

	// Signal shutdown to verify flushing logic does not panic or deadlock
	Shutdown()
}

func TestNormalizeCaller(t *testing.T) {
	tests := []struct {
		name   string
		caller string
		want   string
	}{
		{name: "known setup", caller: "tradefed", want: "tradefed"},
		{name: "hyphen", caller: "tradefed-cloud", want: "tradefed-cloud"},
		{name: "underscore and digits", caller: "cf_arm64", want: "cf_arm64"},
		{name: "lowercased and trimmed", caller: " Oxygenation ", want: "oxygenation"},
		{name: "empty", caller: "", want: "unknown"},
		{name: "blank", caller: "  ", want: "unknown"},
		{name: "longest accepted", caller: strings.Repeat("a", maxCallerLen), want: strings.Repeat("a", maxCallerLen)},
		{name: "too long", caller: strings.Repeat("a", maxCallerLen+1), want: "other"},
		{name: "whole invocation id", caller: "caller=tradefed,bid=123", want: "other"},
		{name: "slash", caller: "arm/em25", want: "other"},
		{name: "non-ascii", caller: "tradéfed", want: "other"},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			if got := normalizeCaller(tc.caller); got != tc.want {
				t.Errorf("normalizeCaller(%q) = %q, want %q", tc.caller, got, tc.want)
			}
		})
	}
}

func TestDistinctNoteReasons(t *testing.T) {
	tests := []struct {
		name string
		in   []string
		want []string
	}{
		{name: "none", in: nil, want: nil},
		{name: "one", in: []string{"a"}, want: []string{"a"}},
		{name: "repeats keep first appearance order", in: []string{"b", "a", "b", "a"}, want: []string{"b", "a"}},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			if got := distinctNoteReasons(tc.in); !slices.Equal(got, tc.want) {
				t.Errorf("distinctNoteReasons(%q) = %q, want %q", tc.in, got, tc.want)
			}
		})
	}
}

// TestRecordDownloadStats_CountsEachReasonOncePerRun pins the note counter's
// unit: runs affected, not notes written. A run whose cache failed to open on
// both the proxy attempt and the direct retry carries the reason twice.
func TestRecordDownloadStats_CountsEachReasonOncePerRun(t *testing.T) {
	Init("casdownloader")
	RecordDownloadStats(&DownloadStats{
		NoteReasons: []string{"cache_setup_failed", "cache_write_failed", "cache_setup_failed"},
	}, "test-instance", false, false)

	testMu.Lock()
	got := lastRecordedNoteReasons
	testMu.Unlock()
	want := []string{"cache_setup_failed", "cache_write_failed"}
	if !slices.Equal(got, want) {
		t.Errorf("recorded note reasons = %q, want %q", got, want)
	}
	Shutdown()
}

func TestRecordDownloadStats_RecordsCaller(t *testing.T) {
	Init("casdownloader")
	RecordDownloadStats(&DownloadStats{Caller: "em25-arm"}, "test-instance", false, false)

	testMu.Lock()
	got := lastRecordedCaller
	testMu.Unlock()
	if got != "em25-arm" {
		t.Errorf("recorded caller = %q, want %q", got, "em25-arm")
	}
	Shutdown()
}

// TestRecordDownloadStats_NilStatsIsNoOp checks that nil stats neither panic
// nor overwrite what the previous run recorded.
func TestRecordDownloadStats_NilStatsIsNoOp(t *testing.T) {
	Init("casdownloader")
	RecordDownloadStats(&DownloadStats{
		Caller:      "previous-caller",
		NoteReasons: []string{"cache_write_failed"},
	}, "test-instance", false, false)

	RecordDownloadStats(nil, "test-instance", false, false)

	testMu.Lock()
	gotCaller := lastRecordedCaller
	gotReasons := lastRecordedNoteReasons
	testMu.Unlock()
	if gotCaller != "previous-caller" {
		t.Errorf("recorded caller after nil stats = %q, want %q", gotCaller, "previous-caller")
	}
	if want := []string{"cache_write_failed"}; !slices.Equal(gotReasons, want) {
		t.Errorf("recorded note reasons after nil stats = %q, want %q", gotReasons, want)
	}
	Shutdown()
}

func TestRecordLocalCacheStats(t *testing.T) {
	Init("casdownloader")
	defer Shutdown()

	activity := &LocalCacheActivity{PermDriftHits: 2, CorruptBlobs: 1}
	RecordLocalCacheStats(&LocalCacheStats{Impl: "lockfree", Activity: activity}, "test-instance")
	testMu.Lock()
	gotImpl, gotActivity := lastRecordedCacheImpl, lastRecordedCacheActivity
	testMu.Unlock()
	if gotImpl != "lockfree" || gotActivity != activity {
		t.Errorf("recorded (%q, %+v), want (%q, %+v)", gotImpl, gotActivity, "lockfree", activity)
	}

	RecordLocalCacheStats(&LocalCacheStats{Impl: "none"}, "test-instance")
	testMu.Lock()
	gotImpl, gotActivity = lastRecordedCacheImpl, lastRecordedCacheActivity
	testMu.Unlock()
	if gotImpl != "none" || gotActivity != nil {
		t.Errorf("recorded (%q, %+v), want (%q, nil)", gotImpl, gotActivity, "none")
	}

	// nil stats neither panic nor overwrite what was recorded before.
	RecordLocalCacheStats(nil, "test-instance")
	testMu.Lock()
	gotImpl = lastRecordedCacheImpl
	testMu.Unlock()
	if gotImpl != "none" {
		t.Errorf("recorded impl after nil stats = %q, want %q", gotImpl, "none")
	}
}

func TestMonitoringWithMurdockAddr(t *testing.T) {
	// Initialize with custom address option
	Init("casdownloader", WithMurdockAddr("127.0.0.1:2444"))
	RecordUsage(true, 0, "tradefed")
	Shutdown()
}

func TestRecordTrim(t *testing.T) {
	Init("casdownloader", WithTrimOnly())
	defer Shutdown()

	stats := &TrimStats{
		Outcome:           "evicted",
		Duration:          2 * time.Second,
		BytesReclaimed:    1 << 20,
		FilesDeleted:      3,
		StartFreeFraction: 0.15,
		Sample: &TrimSampleStats{
			SizeBytes: 80 << 30, Exact: true, PinnedBytes: 1 << 30,
			CapCheckBuckets: 256,
		},
	}
	RecordTrim(stats)
	testMu.Lock()
	got := lastRecordedTrim
	testMu.Unlock()
	if got != stats {
		t.Errorf("recorded trim %+v, want %+v", got, stats)
	}

	// A busy pass measured nothing, and nil stats neither panic nor
	// overwrite what was recorded before.
	busy := &TrimStats{Outcome: "busy", StartFreeFraction: -1}
	RecordTrim(busy)
	RecordTrim(nil)
	testMu.Lock()
	got = lastRecordedTrim
	testMu.Unlock()
	if got != busy {
		t.Errorf("recorded trim after nil stats = %+v, want %+v", got, busy)
	}
}

// A -trim-only evictor is not a casdownloader run: whatever its caller does,
// it leaves usage_count alone. A process initialized as a download counts.
func TestRecordUsage_NotInATrimOnlyProcess(t *testing.T) {
	lastUsage := func() int {
		testMu.Lock()
		defer testMu.Unlock()
		return lastRecordedUsageExitCode
	}
	Init("casdownloader", WithTrimOnly())
	testMu.Lock()
	lastRecordedUsageExitCode = -1
	testMu.Unlock()
	RecordUsage(false, 1, "arm")
	if got := lastUsage(); got != -1 {
		t.Errorf("A trim-only process recorded a run with exit code %d, want none", got)
	}
	Shutdown()

	Init("casdownloader")
	defer Shutdown()
	RecordUsage(false, 3, "arm")
	if got := lastUsage(); got != 3 {
		t.Errorf("A download recorded exit code %d, want 3", got)
	}
}

// A download records its evictor starts, out-of-space errors, bypassed blobs
// and cache volume with its local-cache stats, whatever its Activity, and a
// run without a cache can still report out-of-space errors.
func TestRecordLocalCacheStats_DownloadSide(t *testing.T) {
	Init("casdownloader")
	defer Shutdown()

	stats := &LocalCacheStats{
		Impl:             "luci",
		BypassedFiles:    2,
		BypassedBytes:    3 << 30,
		OutOfSpaceErrors: 1,
		TrimStarts:       []TrimStart{{Reason: "free_space", Result: "started"}, {Reason: "enospc", Result: "busy"}},
		Volume:           &VolumeStats{TotalBytes: 100 << 30, FreeBytes: 20 << 30, UsedBytes: 75 << 30},
	}
	RecordLocalCacheStats(stats, "test-instance")
	testMu.Lock()
	got := lastRecordedLocalCache
	testMu.Unlock()
	if got != stats {
		t.Errorf("recorded %+v, want %+v", got, stats)
	}

	none := &LocalCacheStats{Impl: "none", OutOfSpaceErrors: 1}
	RecordLocalCacheStats(none, "test-instance")
	testMu.Lock()
	got = lastRecordedLocalCache
	testMu.Unlock()
	if got != none {
		t.Errorf("recorded %+v for a run without a cache, want %+v", got, none)
	}
}

func TestRecordConfigWatermarkIgnored(t *testing.T) {
	Init("casproxy")
	defer Shutdown()

	testMu.Lock()
	lastRecordedIgnoredWatermark = ""
	testMu.Unlock()
	RecordConfigWatermarkIgnored("target_free_space")
	testMu.Lock()
	got := lastRecordedIgnoredWatermark
	testMu.Unlock()
	if got != "target_free_space" {
		t.Errorf("RecordConfigWatermarkIgnored recorded %q, want %q", got, "target_free_space")
	}
}
