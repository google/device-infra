package storage

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"time"
)

// Canonical command line flag names for the evictor settings.
//
// These exist so that every binary sharing this cache presents operators with
// the same vocabulary. A flag that means "evict below this much free space"
// should be spelled the same way whether it is passed to a long-running proxy
// or to a one-shot downloader, because the person tuning a host under disk
// pressure should not have to remember which tool they are talking to.
const (
	FlagMinFreeSpace      = "min-free-space"
	FlagTargetFreeSpace   = "target-free-space"
	FlagReservedSpaceGB   = "reserved-space-gb"
	FlagCheckInterval     = "eviction-check-interval"
	FlagSampleBuckets     = "eviction-sample-buckets"
	FlagBatchSize         = "eviction-batch-size"
	FlagBatchDelay        = "eviction-batch-delay"
	FlagWorkers           = "eviction-workers"
	FlagLazyTouchInterval = "lazy-touch-interval"
	FlagMinBlobAge        = "min-blob-age"
)

// ConfigFields records which evictor settings the caller set explicitly,
// as opposed to having received a default.
//
// This distinction cannot be recovered from the values themselves: a flag left
// at its default is indistinguishable from one a user deliberately set to the
// same value, and treating the two alike would let a stale configuration file
// silently override an explicit command line argument.
type ConfigFields struct {
	MinFreeSpace      bool
	TargetFreeSpace   bool
	ReservedSpaceGB   bool
	CheckInterval     bool
	SampleBuckets     bool
	BatchSize         bool
	BatchDelay        bool
	Workers           bool
	LazyTouchInterval bool
	MinBlobAge        bool
}

// ConfigFieldsFromFlagNames converts a set of flag names, such as the one a
// caller builds from flag.Visit, into a ConfigFields using the canonical names
// above. Names it does not recognize are ignored, so callers can pass the
// whole set of flags they saw.
func ConfigFieldsFromFlagNames(explicit map[string]bool) ConfigFields {
	return ConfigFields{
		MinFreeSpace:      explicit[FlagMinFreeSpace],
		TargetFreeSpace:   explicit[FlagTargetFreeSpace],
		ReservedSpaceGB:   explicit[FlagReservedSpaceGB],
		CheckInterval:     explicit[FlagCheckInterval],
		SampleBuckets:     explicit[FlagSampleBuckets],
		BatchSize:         explicit[FlagBatchSize],
		BatchDelay:        explicit[FlagBatchDelay],
		Workers:           explicit[FlagWorkers],
		LazyTouchInterval: explicit[FlagLazyTouchInterval],
		MinBlobAge:        explicit[FlagMinBlobAge],
	}
}

// LoadConfigFile applies the settings in the JSON file at path on top of cfg.
//
// Only the keys present in the file are touched, so a file may configure a
// single setting without having to restate the rest. Parsing stops at the
// first malformed duration and returns an error; cfg may have been partially
// updated at that point, and the caller is expected to discard it or fall back
// to its defaults.
func LoadConfigFile(path string, cfg *EvictorConfig) error {
	data, err := os.ReadFile(path)
	if err != nil {
		return err
	}

	var updateMap map[string]any
	if err := json.Unmarshal(data, &updateMap); err != nil {
		return fmt.Errorf("failed to parse JSON: %w", err)
	}

	if val, ok := updateMap["min_free_space"].(string); ok && val != "" {
		cfg.MinFreeSpace = val
	}
	if val, ok := updateMap["target_free_space"].(string); ok && val != "" {
		cfg.TargetFreeSpace = val
	}
	if val, ok := updateMap["reserved_space_gb"].(float64); ok {
		cfg.ReservedSpaceGB = int64(val)
	}
	if val, ok := updateMap["eviction_check_interval"].(string); ok && val != "" {
		d, err := time.ParseDuration(val)
		if err != nil {
			return fmt.Errorf("invalid eviction_check_interval: %w", err)
		}
		cfg.CheckInterval = d
	}
	if val, ok := updateMap["sample_buckets"].(float64); ok {
		cfg.SampleBuckets = int(val)
	}
	if val, ok := updateMap["batch_size"].(float64); ok {
		cfg.BatchSize = int(val)
	}
	if val, ok := updateMap["batch_delay"].(string); ok && val != "" {
		d, err := time.ParseDuration(val)
		if err != nil {
			return fmt.Errorf("invalid batch_delay: %w", err)
		}
		cfg.BatchDelay = d
	}
	if val, ok := updateMap["eviction_workers"].(float64); ok {
		cfg.Workers = int(val)
	}
	if val, ok := updateMap["lazy_touch_interval"].(string); ok && val != "" {
		d, err := time.ParseDuration(val)
		if err != nil {
			return fmt.Errorf("invalid lazy_touch_interval: %w", err)
		}
		cfg.LazyTouchInterval = d
	}
	if val, ok := updateMap["min_blob_age"].(string); ok && val != "" {
		d, err := time.ParseDuration(val)
		if err != nil {
			return fmt.Errorf("invalid min_blob_age: %w", err)
		}
		cfg.MinBlobAge = d
	}
	return nil
}

// ResolveConfig combines flag values with a configuration file using the
// conventional command line precedence:
//
//	explicit flags > configuration file > flag defaults
//
// base holds the caller's flag values, defaults included. explicit says which
// of those the user actually passed. configFilePath may be empty, in which
// case base is returned unchanged.
//
// A failure to read or parse the configuration file is returned alongside a
// usable configuration rather than instead of one: the returned config is base,
// with nothing from the rejected file applied to it. Refusing to start because
// a tuning file is malformed would be a poor trade for a cache: callers are
// expected to log the error and carry on with their flag values.
//
// check, if not nil, vets the watermarks the configuration file sets, after
// the explicit flags are applied over it. It is meant to return a
// *WatermarkError, as CheckWatermarks does, so that the two watermarks can
// be told apart. If check fails, the file's other settings are still
// applied, but its watermarks are dropped in favour of the flag values, and
// each one dropped is returned as an IgnoredWatermark:
//
//   - a watermark that is invalid by itself (it does not parse or is out of
//     its bounds) is dropped;
//   - if the pair is still invalid then, or was invalid only as a pair (too
//     close or out of order), every watermark left from the file is dropped
//     too, so that both come from the flags. A pair has no single culprit,
//     and both flag values are known to be good together.
//
// If the flag values fail check as well, nothing is returned as ignored and
// the flag watermarks are returned, so that the caller, which checks them,
// reports only the bad flag. A check error that is not a *WatermarkError
// counts as a pair error. casproxy uses check so that a saved file with bad
// watermarks makes it fall back to its flags for them instead of failing to
// start on every restart.
func ResolveConfig(base EvictorConfig, explicit ConfigFields, configFilePath string, check func(EvictorConfig) error) (EvictorConfig, []IgnoredWatermark, error) {
	cfg := base

	var loadErr error
	if configFilePath != "" {
		if err := LoadConfigFile(configFilePath, &cfg); err != nil {
			loadErr = err
			// LoadConfigFile applies settings as it parses them, so a failure
			// partway through leaves cfg holding whatever it managed to apply
			// before giving up. Those values come from a file we have just
			// judged malformed, and the explicit-flag pass below only restores
			// the fields the user actually typed, so the rest would silently
			// survive. Start over from the flag values instead.
			cfg = base
		}
	}

	if explicit.MinFreeSpace {
		cfg.MinFreeSpace = base.MinFreeSpace
	}
	if explicit.TargetFreeSpace {
		cfg.TargetFreeSpace = base.TargetFreeSpace
	}
	if explicit.ReservedSpaceGB {
		cfg.ReservedSpaceGB = base.ReservedSpaceGB
	}
	if explicit.CheckInterval {
		cfg.CheckInterval = base.CheckInterval
	}
	if explicit.SampleBuckets {
		cfg.SampleBuckets = base.SampleBuckets
	}
	if explicit.BatchSize {
		cfg.BatchSize = base.BatchSize
	}
	if explicit.BatchDelay {
		cfg.BatchDelay = base.BatchDelay
	}
	if explicit.Workers {
		cfg.Workers = base.Workers
	}
	if explicit.LazyTouchInterval {
		cfg.LazyTouchInterval = base.LazyTouchInterval
	}
	if explicit.MinBlobAge {
		cfg.MinBlobAge = base.MinBlobAge
	}

	if configFilePath == "" || loadErr != nil || check == nil {
		return cfg, nil, loadErr
	}
	cfg, ignored := dropInvalidFileWatermarks(cfg, base, check)
	return cfg, ignored, nil
}

// IgnoredWatermark is a watermark in the configuration file that
// ResolveConfig did not apply because it failed the caller's check.
type IgnoredWatermark struct {
	// Field is its key in the file, min_free_space or target_free_space.
	Field string
	// Value is the value the file gives it.
	Value string
	// Used is the flag value used instead.
	Used string
	// Reason says why it was ignored.
	Reason error
}

// dropInvalidFileWatermarks applies the rule ResolveConfig describes for
// watermarks that fail check to cfg, the file with the explicit flags over
// it, given base, the flag values.
func dropInvalidFileWatermarks(cfg, base EvictorConfig, check func(EvictorConfig) error) (EvictorConfig, []IgnoredWatermark) {
	// The explicit flags have been applied, so a watermark that differs
	// from the flag value came from the file. One the file sets to the flag
	// value counts as the flag's: dropping it would change nothing.
	fileMin := cfg.MinFreeSpace != base.MinFreeSpace
	fileTarget := cfg.TargetFreeSpace != base.TargetFreeSpace
	if !fileMin && !fileTarget {
		return cfg, nil
	}
	err := check(cfg)
	if err == nil {
		return cfg, nil
	}
	flagsOnly := cfg
	flagsOnly.MinFreeSpace, flagsOnly.TargetFreeSpace = base.MinFreeSpace, base.TargetFreeSpace
	if check(flagsOnly) != nil {
		// The flags are bad too, and dropping the file's watermarks cannot
		// help. That is the error the caller reports; blaming the file as
		// well would only mislead.
		return flagsOnly, nil
	}

	var ignored []IgnoredWatermark
	dropMin := func(reason error) {
		ignored = append(ignored, IgnoredWatermark{Field: "min_free_space", Value: cfg.MinFreeSpace, Used: base.MinFreeSpace, Reason: reason})
		cfg.MinFreeSpace, fileMin = base.MinFreeSpace, false
	}
	dropTarget := func(reason error) {
		ignored = append(ignored, IgnoredWatermark{Field: "target_free_space", Value: cfg.TargetFreeSpace, Used: base.TargetFreeSpace, Reason: reason})
		cfg.TargetFreeSpace, fileTarget = base.TargetFreeSpace, false
	}

	var werr *WatermarkError
	if errors.As(err, &werr) {
		if fileMin && werr.Min != nil {
			dropMin(werr.Min)
		}
		if fileTarget && werr.Target != nil {
			dropTarget(werr.Target)
		}
		if len(ignored) > 0 {
			if err = check(cfg); err == nil {
				return cfg, ignored
			}
		}
	}
	// What is left from the file is invalid only paired with the other
	// watermark, so it goes too, and both come from the flags, which
	// passed check above.
	if fileMin {
		dropMin(err)
	}
	if fileTarget {
		dropTarget(err)
	}
	return cfg, ignored
}

// ConfigFileName is the conventional name of the evictor configuration file
// kept alongside the cache it configures.
const ConfigFileName = "config.json"

// ResolveConfigFilePath determines which configuration file to use.
//
// An empty flag means "the one that belongs to this cache", which keeps the
// configuration with the data it describes rather than at some absolute path
// that will not follow the cache when it moves. The sentinel values "none" and
// "/dev/null" return the empty string, disabling configuration file support
// entirely for callers that want their flags to be the only source of truth.
func ResolveConfigFilePath(configFileFlag, cacheDir string) string {
	if configFileFlag == "none" || configFileFlag == "/dev/null" {
		return ""
	}
	if configFileFlag != "" {
		return configFileFlag
	}
	return filepath.Join(cacheDir, ConfigFileName)
}
