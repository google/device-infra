package common

import (
	"math"
	"runtime/debug"

	log "github.com/golang/glog"
)

const bytesPerMiB = 1024 * 1024

// SetMemoryLimit sets the Go runtime's soft memory limit to limitMiB MiB.
// A non-positive value leaves the current limit (e.g. from GOMEMLIMIT)
// unchanged.
func SetMemoryLimit(limitMiB int64) {
	if limitMiB <= 0 {
		if curLimit := debug.SetMemoryLimit(-1); curLimit != math.MaxInt64 {
			log.Infof("Using existing memory limit: %v", curLimit)
		}
		return
	}
	limitInBytes := int64(math.MaxInt64)
	if limitMiB <= math.MaxInt64/bytesPerMiB {
		limitInBytes = limitMiB * bytesPerMiB
	}
	prevLimit := debug.SetMemoryLimit(limitInBytes)
	log.Infof("Memory limit set: %v (was %v)", limitInBytes, prevLimit)
}
