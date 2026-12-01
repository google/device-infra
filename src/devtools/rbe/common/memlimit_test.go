package common

import (
	"math"
	"runtime/debug"
	"testing"
)

func TestSetMemoryLimit(t *testing.T) {
	orig := debug.SetMemoryLimit(-1)
	t.Cleanup(func() {
		debug.SetMemoryLimit(orig)
	})

	tests := []struct {
		name         string
		initialBytes int64
		limitMiB     int64
		wantBytes    int64
	}{
		{
			name:         "unset_keeps_default",
			initialBytes: math.MaxInt64,
			limitMiB:     0,
			wantBytes:    math.MaxInt64,
		},
		{
			name:         "unset_preserves_existing",
			initialBytes: 512 * bytesPerMiB,
			limitMiB:     0,
			wantBytes:    512 * bytesPerMiB,
		},
		{
			name:         "negative_preserves_existing",
			initialBytes: 512 * bytesPerMiB,
			limitMiB:     -1,
			wantBytes:    512 * bytesPerMiB,
		},
		{
			name:         "positive_sets_from_default",
			initialBytes: math.MaxInt64,
			limitMiB:     1024,
			wantBytes:    1024 * bytesPerMiB,
		},
		{
			name:         "positive_overrides_existing",
			initialBytes: 512 * bytesPerMiB,
			limitMiB:     1024,
			wantBytes:    1024 * bytesPerMiB,
		},
		{
			name:         "overflow_clamps_to_max_int64",
			initialBytes: 512 * bytesPerMiB,
			limitMiB:     math.MaxInt64,
			wantBytes:    math.MaxInt64,
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			debug.SetMemoryLimit(tc.initialBytes)
			SetMemoryLimit(tc.limitMiB)
			if got := debug.SetMemoryLimit(-1); got != tc.wantBytes {
				t.Errorf("SetMemoryLimit(%d) with initial limit %d left limit = %d, want %d",
					tc.limitMiB, tc.initialBytes, got, tc.wantBytes)
			}
		})
	}
}
