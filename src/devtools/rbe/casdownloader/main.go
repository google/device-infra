// package main is the downloader to download files and directories from RBE CAS
package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"syscall"
	"time"

	_ "embed"

	"flag"
	
	log "github.com/golang/glog"
	"github.com/bazelbuild/remote-apis-sdks/go/pkg/client"
	repb "github.com/bazelbuild/remote-apis/build/bazel/remote/execution/v2"
	"github.com/google/device-infra/src/devtools/rbe/casdownloader/cache"
	"github.com/google/device-infra/src/devtools/rbe/casdownloader/download"
	"github.com/google/device-infra/src/devtools/rbe/common"
	"github.com/google/device-infra/src/devtools/rbe/common/monitoring"
	"github.com/google/device-infra/src/devtools/rbe/rbeclient"
	"google.golang.org/grpc"
	"google.golang.org/grpc/metadata"
	"google.golang.org/grpc/status"
	"google.golang.org/protobuf/proto"
)

//go:embed adc_credentials.sh
var adcCredentialsScriptContent []byte

var (
	version = "dev"
)

const (
	// The headers key of our RequestMetadata.
	remoteHeadersKey = "build.bazel.remote.execution.v2.requestmetadata-bin"
	// RBECASConcurrency is the default maximum number of concurrent upload and download operations for RBE clients.
	RBECASConcurrency = 25 // Reduced from the default of 500 to avoid unexpected traffic spikes.
	// DefaultRPCTimeout is the default RPC timeout for per-rpc deadline.
	DefaultRPCTimeout = 60 * time.Second // 60s to match AB (CAS default is 20s)
	// DefaultGetCapabilitiesTimeout is the default RPC timeout for GetCapabilities.
	DefaultGetCapabilitiesTimeout = 5 * time.Second // CAS default is 5s
	// DefaultBatchUpdateBlobsTimeout is the default RPC timeout for BatchUpdateBlobs.
	DefaultBatchUpdateBlobsTimeout = time.Minute // 1m to match current CAS default.
	// DefaultBatchReadBlobsTimeout is the default RPC timeout for BatchReadBlobs.
	DefaultBatchReadBlobsTimeout = time.Minute // 1m to match current CAS default.
	// DefaultGetTreeTimeout is the default RPC timeout for GetTree.
	DefaultGetTreeTimeout = time.Minute // 1m to match current CAS default.
	// DefaultCacheMaxBlobSize is the default size, in bytes, above which a blob bypasses the local
	// cache. The largest blob seen on any surveyed host was 1.485 GiB (b/572891754).
	DefaultCacheMaxBlobSize = 2 * 1024 * 1024 * 1024 // 2GiB
)

var (
	printVersion = flag.Bool("version", false, "Print version information")

	// Flags for download jobs
	rootDigest       = flag.String("digest", "", `Digest of root directory proto "<digest hash>/<size bytes>".`)
	dir              = flag.String("dir", "", "Directory to download the tree. Files already in it at paths the tree writes are replaced, unless -disable-overwrite is set; if the download fails, they are left untouched. Downloaded files, including those restored from chunked artifacts, do not keep any original modification time: a file linked to the local cache shares the cached blob's mtime, which the cache updates as it uses the blob.")
	disableOverwrite = flag.Bool("disable-overwrite", false, "Fail the download if a file it would write is already in -dir, rather than replace it.")
	dumpJSON         = flag.String("dump-json", "", "Dump download stats to json file.")
	enableStreamz    = flag.Bool("enable-streamz", false, "Enable direct Streamz metrics collection via murdockd.")
	murdockAddr      = flag.String("murdock-addr", "", "Address (host:port) of murdockd daemon. If empty, defaults to localhost:2444, or the MURDOCK_ADDR environment variable if set.")

	// Flags for local cache
	disableCache    = flag.Bool("disable-cache", false, "Disable local cache.")
	cacheDir        = flag.String("cache-dir", "", "Cache directory to store downloaded files.")
	cacheMaxSize    = flag.Int64("cache-max-size", 0, "Cache is trimmed if the cache gets larger than this value. If 0, the cache is effectively a leak. With -enable-lock-free-cache it is an advisory cap in bytes, where 0 means no cap: a trim that finds the cache above it removes the oldest blobs down to 90% of it. A download starts such a trim when the last check against the cap is at least -cache-cap-check-interval old.")
	enableCacheLock = flag.Bool("cache-lock", false,
		"Enable cache lock. When using local cache (-cache-dir is set) and enable cache lock, the downloader will add lock when it changes cache, so you can safely run multiple downloader instances simultaneously.")
	useHardlink = flag.Bool("use-hardlink", true, "By default local cache will use hardlink when push and pull files. This only concerns links between the local cache and -dir: files of one download with the same content and mode are hardlinked to each other either way. Use -copy-filters for files that must not share an inode with anything.")
	// This defaults to a non-zero value because -cache-max-size defaults to 0 (unbounded), and even
	// when it is set it only bounds the logical size of the cache, so neither bound on its own
	// prevents the volume from filling up. The default depends on the cache, so it is applied by
	// the cache package; an empty value selects it.
	cacheMinFreeSpace = flag.String("cache-min-free-space", "",
		fmt.Sprintf("Cache is trimmed if free space on the filesystem holding the cache drops below this value: a byte count, bare or with a unit, such as 1073741824 or \"1gb\", or with -enable-lock-free-cache also a percentage of the volume such as \"20%%\". The units are b, k, kb, kib, m, mb, mib, g, gb, gib, t, tb and tib, in any case, and all are binary: \"1gb\" is 1073741824 bytes. Defaults to %d bytes, or %s with -enable-lock-free-cache. A value that does not parse, such as a negative number, falls back to the default with a warning, and the cache stays on; so does %q, which is reserved, and, without -enable-lock-free-cache, a percentage. Without -enable-lock-free-cache, 0 means free space is not enforced. With it, the value must be 5-45%% of the volume, a byte count being compared as a share of the volume, and is clamped to the nearest bound with a warning.",
			cache.DefaultLegacyMinFreeSpace, cache.DefaultLockFreeMinFreeSpace, cache.SelfAdaptive))
	// Read by the download rather than by the cache, so it applies to both cache implementations.
	cacheMaxBlobSize = flag.Int64("cache-max-blob-size", DefaultCacheMaxBlobSize,
		"Blobs larger than this are downloaded directly and never stored in or served from the local cache; the rest of the artifact still uses the cache. 0 means no limit. This flag is ignored if -disable-cache is specified.")
	enableLockFreeCache = flag.Bool("enable-lock-free-cache", false,
		"Use the lock-free local cache instead of the default one. The default cache serializes every downloader on the host behind a single file lock and only trims after files are written; the lock-free cache needs no lock, and is trimmed by a separate casdownloader -trim-only pass, which a download starts in the background when free space is below -cache-min-free-space or a check against -cache-max-size is due. Blobs are kept in a separate subdirectory of -cache-dir, so switching starts from a cold cache. -cache-lock has no effect when this is set.")
	// Eviction tuning for the lock-free cache. Each defaults to casdownloader's
	// own value or to the shared evictor's default, and each is ignored unless
	// -enable-lock-free-cache or -trim-only is set.
	//
	// TODO: plumb these through CasOptions so Tradefed hosts can be
	// tuned per cluster. They are individual scalars rather than a config file
	// precisely so that each maps onto one @Option.
	cacheTargetFreeSpace = flag.String("cache-target-free-space", "",
		fmt.Sprintf("Free space at which a trim stops: a byte count or a percentage of the volume, like -cache-min-free-space. Defaults to %s, as does a value that does not parse, with a warning. The value must be 10-50%% of the volume and is clamped to the nearest bound with a warning. If it is less than 5 percentage points above -cache-min-free-space, the minimum plus 5 points is used instead, with a warning.",
			cache.DefaultLockFreeTargetFreeSpace))
	cacheSampleBuckets = flag.Int("cache-eviction-sample-buckets", 0,
		"Least number of random leaf directories read to estimate the eviction cutoff age before anything is evicted (safe range: 16-64). If 0, 64 is used. Leave unset unless optimizing.")
	cacheBatchSize = flag.Int("cache-eviction-batch-size", 0,
		"Number of file unlinks per batch before yielding and re-checking free space (safe range: 200-2000). If 0, 200 is used. Leave unset unless optimizing.")
	cacheBatchDelay = flag.Duration("cache-eviction-batch-delay", 0,
		"Cooperative pause between unlink batches (safe range: 500us-2ms). If 0, the shared default is used. Leave unset unless optimizing.")
	cacheLazyTouchInterval = flag.Duration("cache-lazy-touch-interval", 0,
		"Minimum age before a cache hit refreshes a blob's mtime. If 0, the shared default is used. Larger values mean fewer writes and coarser recency.")
	cacheMinBlobAge = flag.Duration("cache-min-blob-age", 0,
		"Grace period during which a newly written blob is exempt from eviction. If 0, the shared default is used.")
	cacheCapCheckInterval = flag.Duration("cache-cap-check-interval", cache.DefaultCapCheckInterval,
		"With -cache-max-size, how often the lock-free cache is checked against it: a download starts a trim when the last check is at least this old. Every trim checks the cap, whatever started it. If 0 or less, the default is used.")

	// Flags for trimming the lock-free cache in a process of its own.
	trimOnly = flag.Bool("trim-only", false,
		"Instead of downloading, run one eviction pass over the lock-free cache in -cache-dir and exit. The pass exits at once if another process is already trimming; otherwise it removes the oldest blobs until free space reaches -cache-target-free-space (or -trim-target-free) and, with -cache-max-size, until the cache is within 90% of that cap if it was over it, all within -trim-max-duration. Implies -enable-lock-free-cache; only -cache-dir, -cache-max-size, the free-space flags and the eviction tuning flags are read.")
	trimTargetFree = flag.String("trim-target-free", "",
		"With -trim-only, the free space at which this pass stops, overriding -cache-target-free-space: a byte count or a percentage of the volume, held to the same range and gap as -cache-target-free-space. A value that does not parse is ignored with a warning, and the pass uses -cache-target-free-space.")
	trimMaxDuration = flag.Duration("trim-max-duration", cache.DefaultTrimMaxDuration,
		"With -trim-only, the longest the pass may run. It stops where it is when the time is up, which is safe. 0 means no limit.")

	// Flag for removing chunk data in a process of its own.
	removeChunkTrash = flag.String("remove-chunk-trash", "",
		"Internal. Instead of downloading, remove everything in this directory, a "+download.ChunkTrashDirName+" directory in -cache-dir that downloads move the chunk data of chunked artifacts into, and exit. A download starts this in the background once it has committed.")

	// Flags for RBE CAS configurations
	casInstance    = flag.String("cas-instance", "", "RBE instance")
	casAddr        = flag.String("cas-addr", "remotebuildexecution.googleapis.com:443", "RBE server addr")
	casProxyAddr   = flag.String("cas-proxy-addr", "", "Local proxy address of the remote execution CAS server. If specified, dialing will use plaintext (insecure) gRPC bypass.")
	serviceAccount = flag.String("service-account-json", "", "Path to JSON file with service account credentials to use.")
	useADC         = flag.Bool("use-adc", false, "True to use Application Default Credentials (ADC).")

	// Flags for metadata
	invocationID = flag.String("invocation-id", "", "comma-separated list of key-value pairs, like 'bid=<build-id>,branch=<branch>,flavor=<flavor>'.")

	// Flags for chunked version of artifacts.
	chunksOnly           = flag.Bool("chunks-only", false, "Only download chunk files and the index file (skip file restoration) for chunked version of artifacts.")
	verifyRestoredChunks = flag.Bool("verify-restored-chunks", false,
		"When restoring files from the chunked version of an artifact, check each chunk against its SHA-256 as it is copied. A chunk that does not match fails the download and is removed from the local cache, so that the next download fetches it again. This reads every restored byte into user space instead of letting the kernel copy it with copy_file_range. Small blobs the server may have sent with BatchReadBlobs are verified either way.")
	filterChunked = flag.Bool("filter-chunked", true,
		"Apply -include-filters and -exclude-filters to the files of the chunked version of an artifact, as listed in its chunks index, and download only the chunks of the files that match. With -chunks-only, the downloaded chunks index lists only those files. A chunked artifact that holds a single compressed archive (the _chunked_ variant) can only be kept or dropped as a whole, which is logged as an error. If false, the filters apply to the paths of the chunk data instead, as they did before this flag existed.")

	// Flags for concurrency (affects peak memory), specify 0 for default.
	casConcurrency = flag.Int("cas-concurrency", RBECASConcurrency, "the maximum number of concurrent download operations.")

	// Report memory status and set memory limit.
	memoryLimit = flag.Int64("memory-limit", 0, "Soft memory limit in MiB. If 0 or negative, the Go runtime's existing limit (such as GOMEMLIMIT) is kept.")
	// Flag for minimum download speed.
	minDownloadMbps = flag.Int64("min-download-mbps", 0, "Minimum download speed in megabytes per second. If set, an effective timeout will be calculated and applied to the download.")
	// Flag for fixed download timeout.
	downloadTimeout = flag.Duration("download-timeout", 0, "Fixed timeout for the entire download process. If set, the download will fail if it takes longer than this duration, but stats will still be dumped.")

	// Flag for the RPC timeout for per-rpc deadline. Specify 0 to use default value.
	rpcTimeout              = flag.Duration("rpc-timeout", DefaultRPCTimeout, "Default RPC timeout as duration, like 20s, 1m etc.")
	getCapabilitesTimeout   = flag.Duration("get-capabilities-timeout", DefaultGetCapabilitiesTimeout, "RPC timeout for GetCapabilities, like 20s, 1m etc.")
	batchUpdateBlobsTimeout = flag.Duration("batch-update-blobs-timeout", DefaultBatchUpdateBlobsTimeout, "RPC timeout for BatchUpdateBlobs, like 2m, 5m etc.")
	batchReadBlobsTimeout   = flag.Duration("batch-read-blobs-timeout", DefaultBatchReadBlobsTimeout, "RPC timeout for BatchReadBlobs, like 2m, 5m etc.")
	getTreeTimeout          = flag.Duration("get-tree-timeout", DefaultGetTreeTimeout, "RPC timeout for GetTree, like 2m, 5m etc.")

	excludeFilters common.MultiStringFlag
	includeFilters common.MultiStringFlag
	copyFilters    common.MultiStringFlag
)

func fileInfo(path string) (os.FileInfo, error) {
	info, err := os.Stat(path)
	if os.IsNotExist(err) {
		mkdirErr := os.MkdirAll(path, 0755)
		if mkdirErr != nil {
			return nil, fmt.Errorf("failed to create directory %s: %v", path, mkdirErr)
		}
		info, err = os.Stat(path)
	}
	if err != nil {
		return nil, fmt.Errorf("failed to stat directory %s: %v", path, err)
	}
	return info, nil
}

func isSameFilesystem(path1, path2 string) (bool, error) {
	info1, err := fileInfo(path1)
	if err != nil {
		return false, err
	}
	info2, err := fileInfo(path2)
	if err != nil {
		return false, err
	}
	return info1.Sys().(*syscall.Stat_t).Dev == info2.Sys().(*syscall.Stat_t).Dev, nil
}

func checkFlags() error {
	if *disableCache == false && *cacheDir == "" {
		return errors.New("-cache-dir must be specified")
	}
	if *rootDigest == "" {
		return errors.New("-digest must be specified")
	}
	if *dir == "" {
		return errors.New("-dir must be specified")
	}
	if *casInstance == "" {
		return errors.New("-cas-instance must be specified")
	}

	authMethodsCount := 0
	if *useADC {
		authMethodsCount++
	}
	if *serviceAccount != "" {
		authMethodsCount++
	}

	if authMethodsCount != 1 {
		authErrStr := "exactly one of -use-adc or -service-account-json must be specified"
		return errors.New(authErrStr)
	}

	if isSameFilesystem, err := isSameFilesystem(*cacheDir, *dir); err == nil {
		if *useHardlink && !isSameFilesystem {
			log.Warningf("Hardlink will not be used as cache dir %s and download dir %s are not in the same filesystem.", *cacheDir, *dir)
			*useHardlink = false
		}
	}
	if *chunksOnly && len(copyFilters) > 0 {
		log.Warningf("-copy-filters is ignored with -chunks-only, which restores no files.")
		copyFilters = nil
	}
	if *chunksOnly && *verifyRestoredChunks {
		log.Warningf("-verify-restored-chunks is ignored with -chunks-only, which restores no files.")
	}
	if !*disableCache {
		warnAboutIgnoredCacheFlags(explicitFlags(), *enableLockFreeCache)
	}
	warnAboutIgnoredTrimFlags(explicitFlags())
	return nil
}

// explicitFlags reports which flags the caller actually passed, as opposed to
// which ones merely have a value.
//
// The difference matters twice over: a flag left at its default must not be
// reported as an operator's choice, and a flag deliberately set to its default
// must not be treated as absent when it decides precedence against the
// configuration file.
func explicitFlags() map[string]bool {
	set := make(map[string]bool)
	flag.Visit(func(f *flag.Flag) {
		set[f.Name] = true
	})
	return set
}

// lockFreeOnlyFlags tune the lock-free cache's evictor and do nothing else.
var lockFreeOnlyFlags = []string{
	"cache-target-free-space",
	"cache-eviction-sample-buckets",
	"cache-eviction-batch-size",
	"cache-eviction-batch-delay",
	"cache-lazy-touch-interval",
	"cache-min-blob-age",
	"cache-cap-check-interval",
}

// standardOnlyFlags are honored by the default cache and by nothing else.
// -cache-max-size is not one of them: the lock-free cache takes it as its
// advisory cap.
var standardOnlyFlags = []string{
	"cache-lock",
}

// trimOnlyFlags are read by a -trim-only run and by nothing else.
var trimOnlyFlags = []string{
	"trim-target-free",
	"trim-max-duration",
}

// warnAboutIgnoredCacheFlags reports, once per run, which of the caller's cache
// flags the selected implementation will not read.
//
// Silence is the failure mode worth guarding against here: a flag that stops
// taking effect looks exactly like a flag that worked. These arguments are
// baked into launcher scripts, Borg configs and CasOptions defaults that nobody
// re-reads, so whichever way -enable-lock-free-cache is set, the operator
// deserves to be told which of their arguments just became inert.
//
// One warning, not one per flag: the useful unit is "here is what this run
// ignored", and a list stays readable where six consecutive lines would not.
//
// TODO: gate CasFileDownloader's -cache-lock on the same CasOptions
// setting that enables the lock-free cache. It is hardcoded into the argument
// list it builds, so until then this warning would fire on every Tradefed
// invocation, naming a flag the operator reading the log cannot remove. That
// change is a no-op while the option is off, so it can ship on any lab
// release; once it has, enabling the cache flips both sides at once.
func warnAboutIgnoredCacheFlags(explicit map[string]bool, lockFree bool) {
	candidates, advice := standardOnlyFlags, "The lock-free cache needs no lock to run concurrently."
	if !lockFree {
		candidates, advice = lockFreeOnlyFlags, "These tune the lock-free cache's evictor. Set -enable-lock-free-cache to use them."
	}

	var ignored []string
	for _, name := range candidates {
		if explicit[name] {
			ignored = append(ignored, "-"+name)
		}
	}
	if len(ignored) == 0 {
		return
	}
	log.Warningf("%s %s is ignored with -enable-lock-free-cache=%t. %s",
		strings.Join(ignored, ", "), pluralVerb(len(ignored)), lockFree, advice)
}

// warnAboutIgnoredTrimFlags reports trim flags passed to a download, which
// reads none of them, for the reason warnAboutIgnoredCacheFlags gives.
func warnAboutIgnoredTrimFlags(explicit map[string]bool) {
	var ignored []string
	for _, name := range trimOnlyFlags {
		if explicit[name] {
			ignored = append(ignored, "-"+name)
		}
	}
	if len(ignored) == 0 {
		return
	}
	log.Warningf("%s %s ignored without -trim-only.", strings.Join(ignored, ", "), pluralVerb(len(ignored)))
}

func pluralVerb(n int) string {
	if n == 1 {
		return "is"
	}
	return "are"
}

// ContextWithMetadata attaches metadata to the passed-in context, returning a new context. It uses
// the already created context to generate a new one containing the metadata header.
func ContextWithMetadata(ctx context.Context) (context.Context, error) {
	meta := &repb.RequestMetadata{
		ToolDetails: &repb.ToolDetails{
			ToolName:    "casdownloader",
			ToolVersion: version,
		},
	}
	meta.ToolInvocationId = *invocationID

	// Marshal the proto to a binary buffer
	buf, err := proto.Marshal(meta)
	if err != nil {
		return nil, err
	}

	// metadata package converts the binary buffer to a base64 string, so no need to encode before
	// sending.
	mdPair := metadata.Pairs(remoteHeadersKey, string(buf))
	return metadata.NewOutgoingContext(ctx, mdPair), nil
}

func main() {
	os.Exit(runMain())
}

func runMain() int {
	flag.Var(&excludeFilters, "exclude-filters", "Regular expression of paths, relative to -dir, of files not to download. Repeatable. A file is downloaded if it matches an -include-filters expression, or there are none, and matches no -exclude-filters expression. See -filter-chunked for chunked artifacts.")
	flag.Var(&includeFilters, "include-filters", "Regular expression of paths, relative to -dir, of files to download. Repeatable. If none is given, every file not excluded by -exclude-filters is downloaded. See -filter-chunked for chunked artifacts.")
	flag.Var(&copyFilters, "copy-filters", "Regular expression of paths, relative to -dir, that must be materialized as private copies instead of hardlinks to the local cache or to other files, so they can safely be modified in place and their mtime does not change when other downloads use the cache. Repeatable. Needed even with -use-hardlink=false or no cache: files of one download with the same content and mode are hardlinked to each other regardless.")

	flag.Set("silent_init", "true")
	flag.Set("logtostderr", "true")
	flag.Set("stderrthreshold", "INFO")
	flag.Set("logtostderr", "true")
	flag.Parse()

	if *printVersion == true {
		fmt.Printf("version: %s\n", version)
		return 0
	}

	// Background chunk-trash removal has no staging state in -dir to roll back
	// on SIGTERM, and is not a casdownloader download run for Streamz metrics.
	if *removeChunkTrash != "" {
		if err := download.RemoveChunkTrash(*removeChunkTrash); err != nil {
			log.Errorf("casdownloader chunk trash removal failed: %v", err)
			return 1
		}
		return 0
	}

	// Initialize unified metrics collection.
	if *enableStreamz {
		var opts []monitoring.Option
		if mAddr := murdockAddress(); mAddr != "" {
			opts = append(opts, monitoring.WithMurdockAddr(mAddr))
		}
		if *trimOnly {
			opts = append(opts, monitoring.WithTrimOnly())
		}
		monitoring.Init("casdownloader", opts...)
		defer monitoring.Shutdown()
	}

	// On SIGINT or SIGTERM, cancel rather than die, so that the download
	// stops and removes what it wrote, leaving -dir as it was. A second
	// signal kills the process.
	ctx, stop := common.CancelOnSignal(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	if ctxMd, err := ContextWithMetadata(ctx); err != nil {
		log.InfoContextf(ctx, "Failed to add metadata to context: %v", err)
	} else {
		ctx = ctxMd
	}

	var success bool
	var exitCode int
	defer func() {
		// A -trim-only process is not a run of casdownloader: downloads
		// start it in the background, and counting it would inflate the
		// run count by every trim. runTrim records it as a trim instead.
		// RecordUsage itself also ignores a process Init'ed WithTrimOnly.
		if *enableStreamz && !*trimOnly {
			caller, _, _, _ := parseInvocationID(*invocationID)
			monitoring.RecordUsage(success, exitCode, caller)
		}
	}()

	if err := run(ctx); err != nil {
		log.ErrorContextf(ctx, "casdownloader execution failed: %v", err)
		exitCode = 1
		return 1
	}

	success = true
	return 0
}

// murdockAddress is the murdockd address from -murdock-addr, or else from
// MURDOCK_ADDR. Empty means monitoring's default.
func murdockAddress() string {
	if *murdockAddr != "" {
		return *murdockAddr
	}
	return os.Getenv("MURDOCK_ADDR")
}

func run(ctx context.Context) error {
	if *trimOnly {
		return runTrim(ctx)
	}
	if err := checkFlags(); err != nil {
		return err
	}

	if *casProxyAddr != "" {
		ctx = metadata.AppendToOutgoingContext(ctx, "x-cas-upstream-address", *casAddr)
		ctx = metadata.AppendToOutgoingContext(ctx, "x-cas-upstream-instance", *casInstance)
	}

	common.SetMemoryLimit(*memoryLimit)

	rpcTimeouts := map[string]time.Duration{
		"default":          *rpcTimeout,
		"GetCapabilities":  *getCapabilitesTimeout,
		"BatchUpdateBlobs": *batchUpdateBlobsTimeout,
		"BatchReadBlobs":   *batchReadBlobsTimeout,
		"GetTree":          *getTreeTimeout,
	}

	if *casConcurrency != RBECASConcurrency {
		log.InfoContextf(ctx, "casConcurrency: %v\n", *casConcurrency)
	}

	clientOpts := rbeclient.Opts{
		Instance:              *casInstance,
		ServiceAddress:        *casAddr,
		ProxyAddress:          *casProxyAddr,
		ServiceAccountJSON:    *serviceAccount,
		UseApplicationDefault: *useADC,
		CASConcurrency:        *casConcurrency,
		RPCTimeouts:           rpcTimeouts,
	}

	tracker := download.NewProxyHitTracker()
	clientOpts.DialOpts = append(clientOpts.DialOpts,
		grpc.WithChainStreamInterceptor(tracker.StreamInterceptor()),
		grpc.WithChainUnaryInterceptor(tracker.UnaryInterceptor()),
	)

	useProxy := *casProxyAddr != ""
	proxyStatus := ""
	var rbeClient *client.Client
	var err error

	// 1. Try to connect to CAS proxy first if configured
	if useProxy {
		log.InfoContextf(ctx, "Attempting to connect to CAS proxy at %s...", *casProxyAddr)

		rbeClient, err = rbeclient.New(ctx, clientOpts)

		if err != nil {
			log.WarningContextf(ctx, "Failed to connect to CAS proxy at %s: %v. Falling back to direct RBE connection...", *casProxyAddr, err)
			if rbeClient != nil {
				rbeClient.Close()
				rbeClient = nil
			}
			useProxy = false // Disable proxy usage for the rest of the run
			proxyStatus = fmt.Sprintf("unavailable: %v", err)
		}
	}

	// 2. Direct connection (Fallback / Default path if proxy was not set or failed to connect)
	if !useProxy {
		rbeClient, err = newDirectClient(ctx, clientOpts)
		if err != nil {
			if strings.Contains(err.Error(), "rpc error: code = PermissionDenied") && *useADC == true {
				logAdcCredentials()
			}
			return err
		}
	}

	defer func() {
		if rbeClient != nil {
			rbeClient.Close()
		}
	}()

	var jobNotes []download.Note
	localCache, cacheNote, watermarksNote := cache.OpenOrDegrade(ctx, cacheFlagValues(), "the download")
	if cacheNote != "" {
		jobNotes = append(jobNotes, download.Note{Reason: download.NoteCacheSetupFailed, Message: cacheNote})
	}
	if watermarksNote != "" {
		jobNotes = append(jobNotes, download.Note{Reason: download.NoteCacheWatermarksAdjusted, Message: watermarksNote})
	}

	d := download.DownloadJob{
		Client:               rbeClient,
		Digest:               *rootDigest,
		Dir:                  *dir,
		DumpJSON:             *dumpJSON,
		Cache:                localCache,
		CacheMaxBlobSize:     *cacheMaxBlobSize,
		CASProxyStatus:       proxyStatus,
		IncludeFilters:       includeFilters,
		ExcludeFilters:       excludeFilters,
		LegacyChunkedFilters: !*filterChunked,
		CopyFilters:          copyFilters,
		ChunksOnly:           *chunksOnly,
		VerifyRestoredChunks: *verifyRestoredChunks,
		DisableOverwrite:     *disableOverwrite,
		MinDownloadMbps:      *minDownloadMbps,
		DownloadTimeout:      *downloadTimeout,
		UseProxy:             useProxy,
		Tracker:              tracker,
		Notes:                jobNotes,
	}
	if !*disableCache && *cacheDir != "" && *useHardlink {
		// Chunk data is linked from the cache, so the cache directory is on
		// its filesystem, where moving it out of -dir is a single rename.
		// checkFlags clears -use-hardlink when the two are on different
		// filesystems; the rename would then fail with EXDEV on every
		// download, so the chunk data is removed in place instead.
		d.ChunkTrashDir = filepath.Join(*cacheDir, download.ChunkTrashDirName)
		d.StartChunkTrashRemoval = startChunkTrashRemoval
	}
	reportMemoryStats()

	start := time.Now()
	err = d.DoDownload(ctx)

	// 3. Download-time fallback: If download fails and we were actively using the proxy
	//
	// Only a failure talking to casproxy warrants it. A local failure -- disk
	// full, a bad chunk, a timeout while restoring -- would recur against CAS
	// remote too, and by then Push may already have put casproxy's bytes into
	// the local cache, where the retry would book them as local hits. Leaving
	// it alone reports the real error and keeps the proxy tiers accurate.
	if err != nil && ctx.Err() != nil {
		// Cancelled, by a signal: a retry would only be cancelled too.
		log.WarningContextf(ctx, "Download cancelled: %v", context.Cause(ctx))
	} else if err != nil && useProxy && !d.RemoteFailed() {
		log.WarningContextf(ctx, "Download failed locally, not in CAS proxy; not falling back to direct RBE CAS: %v", err)
	} else if err != nil && useProxy {
		proxyErr := err
		log.WarningContextf(ctx, "Download failed mid-run using CAS proxy: %v. Falling back to direct RBE CAS connection...", proxyErr)

		// Close dead proxy client
		rbeClient.Close()
		rbeClient = nil

		// NOTE: When falling back from proxy to direct RBE, DoDownload applies a new per-attempt
		// timeout. Under worst-case proxy failure near the deadline, total elapsed time may reach
		// up to ~2x DownloadTimeout. We preserve this behavior for simplicity during fallback.

		// Re-initialize direct RBE client (ignoring proxy)
		rbeClient, err = newDirectClient(ctx, clientOpts)
		if err != nil {
			return fmt.Errorf("direct RBE fallback client initialization failed: %w", err)
		}

		// Ensure the old cache is closed to release any file locks before re-creating.
		if d.Cache != nil {
			_ = d.Cache.Close()
		}

		// Re-initialize cache since the previous attempt closed it. Its flags
		// are the first attempt's, which already noted any adjustment to the
		// watermarks.
		localCache, cacheNote, _ := cache.OpenOrDegrade(ctx, cacheFlagValues(), "the direct RBE retry")
		if cacheNote != "" {
			d.Notes = append(d.Notes, download.Note{Reason: download.NoteCacheSetupFailed, Message: cacheNote})
		}

		// The retry talks to CAS remote, so neither the hits recorded against
		// casproxy nor the proxied attribution apply to it any more.
		tracker.Reset()
		// Reassign client, cache, and updated proxy status to download job
		d.Client = rbeClient
		d.Cache = localCache
		d.UseProxy = false
		d.CASProxyStatus = fmt.Sprintf("fallback: %v", proxyErr)

		err = d.DoDownload(ctx)
	}
	duration := time.Since(start)

	downloadSuccess := (err == nil)
	rbeStatusStr := "OK"
	if err != nil {
		rbeStatusStr = status.Code(err).String()
		if ctx.Err() != nil {
			// Canceled, rather than the Unknown of a non-gRPC error.
			rbeStatusStr = status.FromContextError(ctx.Err()).Code().String()
		}
	}

	if *enableStreamz {
		recordDownloadMetrics(downloadSuccess, rbeStatusStr, duration, &d, err)
	}

	reportMemoryStats()
	return err
}

// newDirectClient connects to RBE directly, ignoring opts.ProxyAddress.
func newDirectClient(ctx context.Context, opts rbeclient.Opts) (*client.Client, error) {
	opts.ProxyAddress = ""
	return rbeclient.New(ctx, opts)
}

func logAdcCredentials() {
	tmpDir, err := os.MkdirTemp("", "mybashscript")
	if err != nil {
		log.Errorf("Failed to create temp dir: %v", err)
	}
	defer os.RemoveAll(tmpDir)

	scriptPath := filepath.Join(tmpDir, "adc_credentials.sh")

	if err := os.WriteFile(scriptPath, adcCredentialsScriptContent, 0700); err != nil {
		log.Errorf("Failed to write script to temp file: %v", err)
		return
	}

	log.Warningf("Attempting to log ADC credentials due to PermissionDenied...")
	cmd := exec.Command(scriptPath)
	output, err := cmd.CombinedOutput()
	if err != nil {
		log.Errorf("Failed to run adc_credentials.sh: %v", err)
	}
	log.Infof("adc_credentials.sh output: %s", output)
}

// cacheFlagValues snapshots the flags that configure the cache.
func cacheFlagValues() cache.Options {
	return cache.Options{
		Disabled:         *disableCache,
		LockFree:         *enableLockFreeCache,
		Dir:              *cacheDir,
		MaxSize:          *cacheMaxSize,
		MinFreeSpace:     *cacheMinFreeSpace,
		TargetFreeSpace:  *cacheTargetFreeSpace,
		Lock:             *enableCacheLock,
		UseHardlink:      *useHardlink,
		Overrides:        evictorOverrides(explicitFlags()),
		CapCheckInterval: *cacheCapCheckInterval,
		// A download starts a -trim-only process if the cache needs one.
		StartTrims:  true,
		Streamz:     *enableStreamz,
		MurdockAddr: murdockAddress(),
	}
}

// runTrim is -trim-only: one eviction pass over the lock-free cache, then
// exit. See cache.Trim. A peer already trimming, a pass with nothing to do and
// a pass stopped by -trim-max-duration all succeed; only a pass that failed
// returns an error. With -enable-streamz, the pass is recorded once, whatever
// its outcome.
func runTrim(ctx context.Context) error {
	if *cacheDir == "" {
		if *enableStreamz {
			// Counted as a failed trim, so that a misconfigured evictor shows
			// up rather than reporting nothing.
			monitoring.RecordTrim(cache.FailedTrimMonitoringStats())
		}
		return errors.New("-cache-dir must be specified with -trim-only")
	}
	// Empty leftover chunk trash first, so that hardlinks in .chunk-trash do
	// not pin cached chunk blobs (st.Nlink > 1) against eviction. Without
	// waiting: a removal already in progress is doing that unpinning, and a
	// trim started for free space should not queue behind it.
	trashDir := filepath.Join(*cacheDir, download.ChunkTrashDirName)
	if count, oldest, err := download.ChunkTrashBacklog(trashDir); err != nil {
		log.WarningContextf(ctx, "Could not measure the chunk trash backlog in %s: %v", trashDir, err)
	} else if count > 0 {
		log.InfoContextf(ctx, "%d entries in %s, the oldest %s old.", count, trashDir, oldest.Truncate(time.Second))
	}
	if err := download.TryRemoveChunkTrash(trashDir); errors.Is(err, download.ErrChunkTrashBusy) {
		log.InfoContextf(ctx, "Another process is already emptying %s; trimming without waiting for it.", trashDir)
	} else if err != nil {
		log.WarningContextf(ctx, "Failed to empty %s before trimming: %v", trashDir, err)
	}
	res, err := cache.Trim(ctx, cache.TrimOptions{
		Dir:             *cacheDir,
		MinFreeSpace:    *cacheMinFreeSpace,
		TargetFreeSpace: *cacheTargetFreeSpace,
		TrimTargetFree:  *trimTargetFree,
		MaxDuration:     *trimMaxDuration,
		Overrides:       evictorOverrides(explicitFlags()),
		MaxSize:         *cacheMaxSize,
	})
	if *enableStreamz {
		monitoring.RecordTrim(cache.TrimMonitoringStats(res))
	}
	return err
}

// startChunkTrashRemoval starts `casdownloader -remove-chunk-trash=trashDir`
// as a process of its own, which outlives this one, logging to trashDir.log.
// It is a download's StartChunkTrashRemoval.
//
// Like a trim, it is not started if another process is already emptying the
// trash: that one picks up what this download moved there if it arrives
// before its last pass, and the next download or trim sweeps anything left.
// Starting one anyway would only queue a process on the lock and truncate the
// running removal's log.
func startChunkTrashRemoval(trashDir string) error {
	if busy, err := download.ChunkTrashRemovalInProgress(trashDir); err != nil {
		log.Warningf("Could not check whether %s is being emptied: %v. Starting a removal anyway.", trashDir, err)
	} else if busy {
		log.Infof("Another process is already emptying %s; not starting another removal.", trashDir)
		return nil
	}
	return cache.SpawnSelfDetached([]string{"-remove-chunk-trash=" + trashDir}, trashDir+".log")
}

// evictorOverrides collects the eviction tuning flags the caller actually
// passed.
//
// Only flags present in explicit are forwarded. A flag left alone must not be
// forwarded as a zero, because zero is a legal value for several of these
// settings and would be indistinguishable from "use the default".
func evictorOverrides(explicit map[string]bool) cache.EvictorOverrides {
	var o cache.EvictorOverrides
	if explicit["cache-eviction-sample-buckets"] {
		o.SampleBuckets = cacheSampleBuckets
	}
	if explicit["cache-eviction-batch-size"] {
		o.BatchSize = cacheBatchSize
	}
	if explicit["cache-eviction-batch-delay"] {
		o.BatchDelay = cacheBatchDelay
	}
	if explicit["cache-lazy-touch-interval"] {
		o.LazyTouchInterval = cacheLazyTouchInterval
	}
	if explicit["cache-min-blob-age"] {
		o.MinBlobAge = cacheMinBlobAge
	}
	return o
}

func reportMemoryStats() {
	var memStats runtime.MemStats
	runtime.ReadMemStats(&memStats)
	log.Infof("Total memory allocated: %v, heap allocation: %v\n", memStats.TotalAlloc, memStats.HeapAlloc)
}

func parseInvocationID(invocationID string) (string, string, string, string) {
	caller := "unknown"
	bid := "unknown"
	branch := "unknown"
	flavor := "unknown"

	if invocationID == "" {
		return caller, bid, branch, flavor
	}
	parts := strings.Split(invocationID, ",")
	for _, part := range parts {
		kv := strings.SplitN(part, "=", 2)
		if len(kv) != 2 {
			continue
		}
		switch kv[0] {
		case "caller":
			caller = kv[1]
		case "bid":
			bid = kv[1]
		case "branch":
			branch = kv[1]
		case "flavor":
			flavor = kv[1]
		}
	}
	return caller, bid, branch, flavor
}

// noteReasonStrings converts note reasons to the plain strings the monitoring
// package takes, which cannot import the download package.
func noteReasonStrings(reasons []download.NoteReason) []string {
	out := make([]string, len(reasons))
	for i, r := range reasons {
		out[i] = string(r)
	}
	return out
}

func recordDownloadMetrics(success bool, rbeStatus string, duration time.Duration, d *download.DownloadJob, err error) {
	// Record download latency.
	monitoring.RecordLatency(success, rbeStatus, duration)

	// Record the payload that had to come from CAS remote.
	if success {
		monitoring.RecordBytes(true, d.WANSize())
	} else {
		monitoring.RecordBytes(false, 0)
	}

	// Record detailed download stats.
	stats := d.Stats()
	if stats == nil {
		stats = &download.Stats{
			DownloadError: "unknown error (stats nil)",
		}
		if err != nil {
			stats.DownloadError = err.Error()
		}
	}
	caller, bid, branch, flavor := parseInvocationID(*invocationID)
	mStats := &monitoring.DownloadStats{
		SizeHot:            stats.SizeHot,
		SizeDedup:          stats.SizeDedup,
		SizeProxyHot:       stats.SizeProxyHot,
		SizeProxyCold:      stats.SizeProxyCold,
		SizeCold:           stats.SizeCold,
		CountHot:           stats.CountHot,
		CountDedup:         stats.CountDedup,
		CountProxyHot:      stats.CountProxyHot,
		CountProxyCold:     stats.CountProxyCold,
		CountCold:          stats.CountCold,
		E2ETimeMS:          stats.E2ETimeMS,
		DirRetrieveTimeMS:  stats.DirRetrieveTimeMS,
		DirPrepareTimeMS:   stats.DirPrepareTimeMS,
		FileDownloadTimeMS: stats.FileDownloadTimeMS,
		ChunkRestoreTimeMS: stats.ChunkRestoreTimeMS,
		DownloadError:      stats.DownloadError,
		NoteReasons:        noteReasonStrings(stats.NoteReasons),
		Caller:             caller,
		Version:            version,
		BuildID:            bid,
		Branch:             branch,
		Flavor:             flavor,
	}
	// Whether the run had a cache, not whether one was asked for. These differ
	// whenever setup failed and the job degraded to downloading without one,
	// and the flag would then label a cacheless run as cached -- turning a
	// handful of hosts with a broken cache directory into an apparently poor
	// hit rate for the cache itself, which is the number this metric exists to
	// measure.
	monitoring.RecordDownloadStats(mStats, *casInstance, d.Cache != nil, *chunksOnly)
	cacheStats := cache.MonitoringStats(d.Cache)
	cacheStats.Caller = caller
	cacheStats.BypassedFiles = int64(stats.CacheBypassedFiles)
	cacheStats.BypassedBytes = stats.CacheBypassedBytes
	if d.Cache != nil {
		cacheStats.Volume = cache.VolumeMonitoringStats(*cacheDir)
	}
	monitoring.RecordLocalCacheStats(cacheStats, *casInstance)
}
