// Package download is the library for downloading files and directories from RBE CAS.
package download

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"regexp"
	"runtime"
	"slices"
	"sort"
	"strings"
	"syscall"
	"time"

	log "github.com/golang/glog"

	"github.com/bazelbuild/remote-apis-sdks/go/pkg/client"
	"github.com/bazelbuild/remote-apis-sdks/go/pkg/digest"
	repb "github.com/bazelbuild/remote-apis/build/bazel/remote/execution/v2"
	"github.com/google/device-infra/src/devtools/rbe/casdownloader/cache"
	"golang.org/x/sync/errgroup"

	"github.com/google/device-infra/src/devtools/rbe/common/chunker"
	"github.com/google/device-infra/src/devtools/rbe/common/chunkerutil"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
	"go.chromium.org/luci/common/data/text/units"
)

// DownloadJob is one download: the tree to fetch, where to put it, and the
// client, cache and limits to do it with. The caller fills it in and hands it
// to DoDownload, which may consult it more than once -- a proxy failure is
// retried directly -- so it describes the work rather than the attempt.
type DownloadJob struct {
	Client *client.Client
	Digest string
	// Dir is where the tree is downloaded. Files get the canonical modes of
	// cache.FileMode, short of the drift Stats.PermDriftHits counts, but no
	// particular mtime, whether or not they are restored from a chunked
	// artifact: a file linked to the cache or to a chunk shares the blob's
	// mtime, which the cache changes whenever the blob is used, and any other
	// file has the time it was written. In particular, the mtime a chunks
	// index records for a file is not restored.
	Dir      string
	DumpJSON string
	Cache    cache.Cache
	// CacheMaxBlobSize is the largest blob, in bytes, that goes through Cache.
	// A larger blob is fetched straight into Dir: it is not looked up in the
	// cache, even if the cache holds it, and it is not added to the cache
	// afterwards. The rest of the tree still uses the cache. Zero or less means
	// no limit. Without a Cache it has no effect.
	//
	// Blobs that large are rare, and each one can displace thousands of the
	// small blobs that make up most of the cache's hits.
	CacheMaxBlobSize int64
	// IncludeFilters and ExcludeFilters are regular expressions on paths
	// relative to Dir that select the files to download: a file is
	// downloaded if it matches an include filter, or there are none, and
	// matches no exclude filter.
	//
	// For a chunked artifact, they select the files restored from it, as
	// listed in its chunks index, and only the chunks those files need are
	// downloaded; see LegacyChunkedFilters. A chunked artifact uploaded from
	// a single archive holds just that archive, which the filters can only
	// keep or drop as a whole; that is logged as an error and noted with
	// NoteFiltersOnArchive.
	IncludeFilters []string
	ExcludeFilters []string
	// LegacyChunkedFilters applies IncludeFilters and ExcludeFilters to the
	// paths of a chunked artifact's chunk data, _chunks/<sha256> and the
	// chunks index, as casdownloader did before it filtered the files of
	// chunked artifacts, instead of to the files restored from it.
	LegacyChunkedFilters bool
	// CopyFilters are regular expressions on paths relative to Dir. Downloaded
	// files that match are left as private copies rather than hardlinks, so
	// callers can modify them in place without corrupting the cache.
	//
	// That covers links to other files in Dir as well as to the cache: a blob
	// that appears at several paths with the same mode is fetched once and
	// hardlinked to the rest (see materializeDuplicate), whether or not there
	// is a cache and whatever the cache's hardlink setting. A matched file
	// gets its own inode in either case.
	CopyFilters   []string
	DownloadStats *Stats
	ChunksOnly    bool
	// VerifyRestoredChunks checks each chunk of a chunked artifact against
	// its SHA-256 while files are restored from it. A chunk that does not
	// match fails the download with a *chunker.ChunkMismatchError and is
	// removed from the local cache, so that the next run fetches it again;
	// see Stats.CorruptChunks. It makes every restored file a copy, and every
	// restored byte pass through user space and SHA-256. Otherwise chunks are
	// copied unread, by the kernel where it can, and a single-chunk file is
	// hard linked to its chunk if its executable bit allows, which reads
	// nothing. Blobs the SDK may have fetched with BatchReadBlobs are
	// verified whatever this is set to.
	VerifyRestoredChunks bool
	// DisableOverwrite fails the download if a file it would write, other
	// than chunk data, is already in Dir, rather than replace it. Either way,
	// what is in Dir is left alone if the download fails before it commits.
	DisableOverwrite bool
	// ChunkTrashDir, if set, is a directory named ChunkTrashDirName that a
	// chunked artifact's chunk data is moved into, with a single rename, once
	// its files have been restored, rather than removed from Dir an unlink at
	// a time before the download can commit. It must be on Dir's filesystem
	// for the rename to work; if it fails, the chunk data is removed in place.
	ChunkTrashDir string
	// StartChunkTrashRemoval starts removing everything in ChunkTrashDir,
	// such as with RemoveChunkTrash, without waiting for it to finish. It is
	// called once the download has committed. If it is nil or fails, the
	// chunk data the download moved to ChunkTrashDir is removed before
	// DoDownload returns.
	StartChunkTrashRemoval func(trashDir string) error
	MinDownloadMbps        int64
	DownloadTimeout        time.Duration
	CASProxyStatus         string
	// UseProxy reports whether Client is pointed at a casproxy rather than at
	// CAS remote. It decides which side of the WAN the bytes this job had to
	// fetch are attributed to, so it must agree with the address Client dialed.
	UseProxy bool
	Tracker  *ProxyHitTracker
	// Notes carries remarks the caller established before the download began,
	// which is where anything about setting the job up has to be reported from:
	// the stats do not exist yet at that point, and on a fallback attempt they
	// are replaced. Seeded into every attempt's stats so that a condition that
	// is still true on the retry is still reported on the retry.
	Notes []Note

	// remoteFailed records whether the last DoDownload failed in a call to
	// Client, as opposed to in local work before or after the fetch. Callers
	// read it through the [DownloadJob.RemoteFailed] method, whose comment
	// explains why the distinction matters.
	remoteFailed bool
}

// RemoteFailed reports whether the last DoDownload failed while talking to
// Client: reading the root directory, walking the tree, or fetching blobs. A
// fetch that failed because the local disk is full does not count.
//
// Only such a failure can be blamed on casproxy, so only such a failure
// justifies retrying against CAS remote. Everything else DoDownload does --
// pulling from and pushing to the local cache, reserving disk space, copying
// duplicates, restoring chunks -- is local, and switching remotes cannot fix
// it. Worse, a retry after Push has run finds casproxy's bytes in the local
// cache and books them as local hits, erasing the proxy tiers from the stats.
func (d *DownloadJob) RemoteFailed() bool {
	return d.remoteFailed
}

// Stats holds the telemetry data for a download job.
//
// The five size fields partition the tree: every byte the job needed is
// attributed to exactly one of them, and together they sum to the tree's
// logical size. The counts partition the file list the same way.
//
//   - Hot: served by the local cache. Never left the host.
//   - Dedup: a blob the tree references from more than one path. Only the first
//     reference is fetched; the rest are linked or copied locally. These bytes
//     were spared a download, but they say nothing about how well the local
//     cache is working, which is why they are not folded into Hot.
//   - ProxyHot: served from casproxy's own disk cache. Crossed the lab, not
//     the WAN. This is the traffic casproxy exists to eliminate.
//   - ProxyCold: fetched through casproxy, which did not have the blob. An
//     upper bound on WAN traffic rather than a measurement of it: casproxy
//     coalesces concurrent misses for the same blob, so several clients can
//     each book a blob cold that crossed the WAN exactly once. casproxy's own
//     wan_bytes metric is the authoritative number.
//   - Cold: fetched straight from CAS remote with no casproxy in the path,
//     because none was configured, it was unreachable, or the job fell back to
//     a direct connection mid-run.
//
// Hit rates stay binary per cache, as they should: the local cache's is
// Hot/total, and casproxy's, as seen by this client, is
// ProxyHot/(ProxyHot+ProxyCold).
type Stats struct {
	SizeHot            int64 `json:"size_hot"`
	SizeDedup          int64 `json:"size_dedup"`
	SizeProxyHot       int64 `json:"size_proxy_hot"`
	SizeProxyCold      int64 `json:"size_proxy_cold"`
	SizeCold           int64 `json:"size_cold"`
	CountHot           int   `json:"count_hot"`
	CountDedup         int   `json:"count_dedup"`
	CountProxyHot      int   `json:"count_proxy_hot"`
	CountProxyCold     int   `json:"count_proxy_cold"`
	CountCold          int   `json:"count_cold"`
	E2ETimeMS          int64 `json:"e2e_time_ms"`
	DirRetrieveTimeMS  int64 `json:"dir_retrieve_time_ms"`
	DirPrepareTimeMS   int64 `json:"dir_prepare_time_ms"`
	FileDownloadTimeMS int64 `json:"file_download_time_ms"`
	ChunkRestoreTimeMS int64 `json:"chunk_restore_time_ms"`
	// ChunkCleanupTimeMS is the time spent taking a chunked artifact's chunk
	// data out of Dir once its files were restored: moving it to
	// ChunkTrashDir and starting its removal, or else removing it.
	ChunkCleanupTimeMS int64 `json:"chunk_cleanup_time_ms"`
	// ChunkTrashBacklog is how many entries were in ChunkTrashDir before this
	// download moved its chunk data there, and ChunkTrashOldestAgeS how long
	// ago the oldest of them was written: what earlier runs' removals have
	// left behind. Normally zero, or one entry a removal still in progress
	// is working on; a count that grows run over run, or an age of hours,
	// means an entry removals keep failing on. See ChunkTrashBacklog. Zero
	// without a ChunkTrashDir or for an artifact that is not chunked.
	ChunkTrashBacklog    int   `json:"chunk_trash_backlog"`
	ChunkTrashOldestAgeS int64 `json:"chunk_trash_oldest_age_s"`
	// CommitTimeMS is the time spent moving the downloaded files into place.
	CommitTimeMS        int64  `json:"commit_time_ms"`
	CacheLockWaitTimeMS int64  `json:"cache_lock_wait_time_ms"`
	DownloadError       string `json:"download_error,omitempty"`
	Notes               string `json:"notes,omitempty"`
	CASProxy            string `json:"casproxy,omitempty"`
	// CorruptBlobsQuarantined is how many local cache hits were found to be
	// the wrong size, removed from the cache, and downloaded again, so they
	// are not counted in Hot. Zero for a cache that does not check, such as
	// LocalCache.
	CorruptBlobsQuarantined int64 `json:"corrupt_blobs_quarantined"`
	// CorruptChunks is how many chunks of a chunked artifact were found not
	// to match their SHA-256 while files were being restored from them, which
	// fails the download. Each one is removed from the local cache, if it is
	// there, so that the next run downloads it again rather than failing on
	// the same bytes. A restore stops at the first such chunk, so this is
	// zero or one. Chunks are only checked with
	// DownloadJob.VerifyRestoredChunks; without it, this is always zero.
	CorruptChunks int64 `json:"corrupt_chunks"`
	// ExecMismatchCopies counts local cache hits whose blob had the other
	// executable bit and were copied instead of linked; ExecMismatchBytes is
	// what those copies wrote. They are counted in Hot: the bytes still came
	// from the cache. PermDriftHits counts hits whose blob had the right
	// executable bit but other permission bits a consumer had changed, linked
	// as is, and UnreadableRepairs hits whose blob its owner could not read,
	// fixed in place. See cache.ModeCopyStats. Zero for a cache that does not
	// check, such as LocalCache.
	ExecMismatchCopies int64 `json:"exec_mismatch_copies"`
	ExecMismatchBytes  int64 `json:"exec_mismatch_bytes"`
	PermDriftHits      int64 `json:"perm_drift_hits"`
	UnreadableRepairs  int64 `json:"unreadable_repairs"`
	// CacheBypassedFiles and CacheBypassedBytes count the distinct blobs of
	// the tree, and their bytes, that were larger than CacheMaxBlobSize and
	// so skipped the local cache: a blob at several paths counts once, as it
	// is fetched once. They overlap the cold and proxy-cold tiers rather than
	// forming a tier of their own. They are exported as metrics only, not
	// written to the JSON: they describe the fleet, not one download.
	CacheBypassedFiles int   `json:"-"`
	CacheBypassedBytes int64 `json:"-"`
	// NoteReasons classifies Notes, one entry per note in the same order. It
	// is exported as a metric rather than written to the JSON: the note text
	// already reaches AnTS, and CF, which does not read the JSON, needs the
	// metric.
	NoteReasons []NoteReason `json:"-"`
}

// noteSeparator joins the notes of a single run into the one string the stats
// carry. Chosen over a newline because the field ends up in a JSON blob that is
// read by eye as often as by machine. sanitizeNote guarantees no entry contains
// its "|", so splitting on "|" recovers exactly the entries.
const noteSeparator = " | "

// noteSanitizer replaces what could make one note read as several: the
// separator's "|", and line breaks, which would also split the field across
// lines in the stats JSON and in AnTS. "_" is used for "|" because it is ASCII
// and cannot be mistaken for a separator or for path structure.
var noteSanitizer = strings.NewReplacer("|", "_", "\r\n", " ", "\r", " ", "\n", " ")

// sanitizeNote makes msg safe to join with noteSeparator.
func sanitizeNote(msg string) string {
	return noteSanitizer.Replace(msg)
}

// NoteReason classifies a note with a bounded code that can be used as a metric
// field. The note text cannot be: it embeds paths and raw OS errors, so its
// cardinality is unbounded, and it can carry details that should stay on the
// host.
//
// Every note has exactly one reason, assigned where the note is written. Do not
// recover a reason from the text afterwards; that silently reclassifies the day
// a message changes.
type NoteReason string

// Reasons for notes. Adding one is cheap, but each is a value in a metric
// field that dashboards and alerts may key on, so an existing value should not
// be renamed.
const (
	// NoteCacheSetupFailed means the local cache could not be opened, so the run
	// downloaded without one.
	NoteCacheSetupFailed NoteReason = "cache_setup_failed"
	// NoteCacheWriteFailed means the download succeeded but its files could not be
	// pushed to the local cache, so they will be fetched again next time.
	NoteCacheWriteFailed NoteReason = "cache_write_failed"
	// NoteChunksIndexMoveFailed means the chunks index could not be moved to its
	// primary location.
	NoteChunksIndexMoveFailed NoteReason = "chunks_index_move_failed"
	// NoteLegacyChunksIndexMoved means the chunks index was found in its legacy
	// location and moved. Not a degradation; counted so that it is visible when
	// no build needs that code path any more.
	NoteLegacyChunksIndexMoved NoteReason = "legacy_chunks_index_moved"
	// NoteProxyOverreportClamped means casproxy reported serving more than was
	// downloaded, and the proxy tiers were clamped.
	NoteProxyOverreportClamped NoteReason = "proxy_overreport_clamped"
	// NoteExistingFilesReplaced means the download replaced files that were
	// already in Dir. Not a degradation; counted to show how often
	// DisableOverwrite would have failed a run.
	NoteExistingFilesReplaced NoteReason = "existing_files_replaced"
	// NoteCacheWatermarksAdjusted means a free-space flag of the local cache
	// could not be used as given -- it did not parse, was out of range, or
	// left too little room between the watermarks -- so the cache used a
	// default or the nearest legal value instead. Not a failure; counted so
	// that misconfigured hosts can be found.
	NoteCacheWatermarksAdjusted NoteReason = "cache_watermarks_adjusted"
	// NoteFiltersOnArchive means include or exclude filters were applied to a
	// chunked artifact that holds a single compressed archive, such as the
	// _chunked_ variant of a zip, so they could only keep or drop the archive
	// as a whole rather than select files inside it.
	NoteFiltersOnArchive NoteReason = "filters_on_archive"
)

// Note is a remark about a run, with the reason that classifies it.
type Note struct {
	Reason  NoteReason
	Message string
}

// addNote records something the operator should know about a run that is going
// to succeed anyway.
//
// It is the counterpart to DownloadError, which is for the reason a run failed.
// Anything that degrades a download without invalidating it belongs here: the
// bytes are correct and the caller is not going to be told otherwise, so
// without a note the only evidence is a log line on one host among thousands.
//
// Notes accumulate rather than overwrite. There can be more than one thing
// worth saying about a run, and the second one is not more important than the
// first. The log line keeps the message verbatim; only the copy in the stats is
// sanitized.
func (d *DownloadJob) addNote(reason NoteReason, format string, args ...any) {
	msg := fmt.Sprintf(format, args...)
	log.Warningf("%s", msg)
	if d.DownloadStats == nil {
		return
	}
	d.DownloadStats.appendNote(Note{Reason: reason, Message: msg})
}

// appendNote adds note to the stats' notes and reasons.
func (s *Stats) appendNote(note Note) {
	s.NoteReasons = append(s.NoteReasons, note.Reason)
	msg := sanitizeNote(note.Message)
	if s.Notes == "" {
		s.Notes = msg
		return
	}
	s.Notes += noteSeparator + msg
}

// Stats returns the download stats for the job.
func (d *DownloadJob) Stats() *Stats {
	return d.DownloadStats
}

// prepareSymLinksAndDirs creates directories and symbolic links. It is executed before checking
// with cache or downloading files from remote since the TreeOutput contains information of
// directories and symbolic links. It returns a new list of *client.TreeOutput excluding created
// directories and symbolic links.
//
// Symbolic links are created at the temporary names s.stage gave them, so a
// name that is taken is an error, not something to replace: the existing
// path is replaced when s commits.
func prepareSymLinksAndDirs(s *staging, outputs []*client.TreeOutput) ([]*client.TreeOutput, error) {
	unresolved := make([]*client.TreeOutput, 0)
	dirSet := make(map[string]bool)

	for _, output := range outputs {
		var dir string
		if output.IsEmptyDirectory {
			dir = output.Path
		} else {
			dir = filepath.Dir(output.Path)
		}
		dirSet[dir] = true
	}

	if err := s.mkdirAll(s.dir); err != nil {
		return nil, fmt.Errorf("failed to create the root directory: %w", err)
	}

	for dir := range dirSet {
		if err := s.mkdirAll(dir); err != nil {
			return nil, fmt.Errorf("failed to create directory: %w", err)
		}
	}

	numEmptyDir, numSymLink := 0, 0
	for _, output := range outputs {
		if output.IsEmptyDirectory {
			numEmptyDir++
			continue
		}
		if output.SymlinkTarget != "" {
			if err := os.Symlink(output.SymlinkTarget, output.Path); err != nil {
				return nil, fmt.Errorf("failed to create symlink to %s: %w", output.Path, err)
			}
			numSymLink++
			continue
		}
		unresolved = append(unresolved, output)
	}
	log.Infof("created %d directories (%d empty directories) and %d symlinks. %d files are unresolved.",
		len(dirSet), numEmptyDir, numSymLink, len(unresolved))

	return unresolved, nil
}

func copyFile(dstPath string, srcPath string, mode os.FileMode) error {
	src, err := os.Open(srcPath)
	if err != nil {
		return err
	}
	defer src.Close()

	dst, err := os.OpenFile(dstPath, os.O_CREATE|os.O_EXCL|os.O_WRONLY, mode)
	if err != nil {
		return err
	}
	defer dst.Close()

	// The mode passed to OpenFile is filtered through the umask. Set it
	// explicitly so a copied duplicate carries exactly the canonical mode,
	// as a linked one does.
	if err := dst.Chmod(mode); err != nil {
		return err
	}
	_, err = io.Copy(dst, src)
	return err
}

// materializeDuplicate writes dst, whose blob was already fetched to src, by
// hard linking src if the modes match and copying it otherwise. It is a
// variable so that tests can make it fail.
var materializeDuplicate = func(dst, src *client.TreeOutput) error {
	if fileMode(dst) == fileMode(src) {
		// Create a hard link if file mode matches.
		err := os.Link(src.Path, dst.Path)
		if err == nil {
			return nil
		}
		log.Infof("failed to link file from '%s' to '%s': %v", src.Path, dst.Path, err)
		// Fall back to copy the file.
	}
	if err := copyFile(dst.Path, src.Path, fileMode(dst)); err != nil {
		return fmt.Errorf("failed to copy file from '%s' to '%s': %w", src.Path, dst.Path, err)
	}
	return nil
}

func copyFiles(ctx context.Context, dsts []*client.TreeOutput, srcs map[digest.Digest]*client.TreeOutput) error {
	eg, _ := errgroup.WithContext(ctx)

	// limit the number of concurrent I/O operations.
	ch := make(chan struct{}, runtime.NumCPU())

	for _, dst := range dsts {
		dst := dst
		src := srcs[dst.Digest]
		ch <- struct{}{}
		eg.Go(func() (err error) {
			defer func() { <-ch }()
			return materializeDuplicate(dst, src)
		})
	}
	return eg.Wait()
}

// fileMode is the mode a downloaded file gets: the cache package's canonical
// mode for its tree node, so that a file comes out the same whether it was
// downloaded, pulled from the cache or copied from a duplicate.
func fileMode(output *client.TreeOutput) os.FileMode {
	return cache.FileMode(output.IsExecutable)
}

// updateDownloadStats attributes every byte of the tree to exactly one tier.
// See Stats for what the tiers mean.
//
// all is the full file list, including each path a duplicated blob appears at;
// downloaded is keyed by digest and so holds one entry per blob actually
// fetched; dups is the remainder, the paths that were folded away.
func (d *DownloadJob) updateDownloadStats(all []*client.TreeOutput, downloaded map[digest.Digest]*client.TreeOutput, dups []*client.TreeOutput) {
	var sizeTotal int64
	for _, output := range all {
		sizeTotal += output.Digest.Size
	}

	var sizeDownloaded int64
	for _, output := range downloaded {
		sizeDownloaded += output.Digest.Size
	}

	var sizeDedup int64
	for _, output := range dups {
		sizeDedup += output.Digest.Size
	}

	// Whatever was neither fetched nor deduplicated came out of the local cache.
	sizeHot := sizeTotal - sizeDownloaded - sizeDedup
	countHot := len(all) - len(downloaded) - len(dups)

	// What casproxy reported serving from its own disk, via response trailers.
	var sizeProxyHot int64
	var countProxyHot int
	if d.Tracker != nil {
		sizeProxyHot = d.Tracker.HitBytes()
		countProxyHot = d.Tracker.HitCount()
		// A blob re-read after a stream failure can be reported twice. Clamping
		// keeps the partition adding up, but over-reporting is the signature of
		// a bug, and left silent it looks exactly like a perfect proxy hit rate.
		if sizeProxyHot > sizeDownloaded || countProxyHot > len(downloaded) {
			d.addNote(NoteProxyOverreportClamped, "casproxy reported serving more than was downloaded (%v in %d blobs reported, %v in %d downloaded); clamping, proxy hit rate is understated",
				units.Size(sizeProxyHot), countProxyHot, units.Size(sizeDownloaded), len(downloaded))
			if sizeProxyHot > sizeDownloaded {
				sizeProxyHot = sizeDownloaded
			}
			if countProxyHot > len(downloaded) {
				countProxyHot = len(downloaded)
			}
		}
	}

	// Everything fetched that casproxy did not serve came over the WAN. Which
	// side of it the job pulled from is decided once, when the client dials: a
	// mid-run fallback to CAS remote resets the tracker and restarts the
	// download, so a single set of stats never mixes the two paths.
	sizeMissed := sizeDownloaded - sizeProxyHot
	countMissed := len(downloaded) - countProxyHot
	var sizeProxyCold, sizeCold int64
	var countProxyCold, countCold int
	if d.UseProxy {
		sizeProxyCold, countProxyCold = sizeMissed, countMissed
	} else {
		sizeCold, countCold = sizeMissed, countMissed
	}

	log.Infof("Stats of cache: hot: %v (%d), dedup: %v (%d), proxy-hot: %v (%d), proxy-cold: %v (%d), cold: %v (%d)",
		units.Size(sizeHot), countHot,
		units.Size(sizeDedup), len(dups),
		units.Size(sizeProxyHot), countProxyHot,
		units.Size(sizeProxyCold), countProxyCold,
		units.Size(sizeCold), countCold)

	d.DownloadStats.SizeHot = sizeHot
	d.DownloadStats.SizeDedup = sizeDedup
	d.DownloadStats.SizeProxyHot = sizeProxyHot
	d.DownloadStats.SizeProxyCold = sizeProxyCold
	d.DownloadStats.SizeCold = sizeCold
	d.DownloadStats.CountHot = countHot
	d.DownloadStats.CountDedup = len(dups)
	d.DownloadStats.CountProxyHot = countProxyHot
	d.DownloadStats.CountProxyCold = countProxyCold
	d.DownloadStats.CountCold = countCold
}

func dumpStats(path string, stats *Stats) error {
	statsJSON, err := json.Marshal(stats)

	if err != nil {
		return fmt.Errorf("failed to marshal stats json: %w", err)
	}
	if err := os.WriteFile(path, statsJSON, 0600); err != nil {
		return fmt.Errorf("failed to write stats json: %w", err)
	}
	return nil
}

// pathFilter is the compiled IncludeFilters and ExcludeFilters of a job.
type pathFilter struct {
	include []*regexp.Regexp
	exclude []*regexp.Regexp
}

func compilePathFilter(include, exclude []string) (*pathFilter, error) {
	f := &pathFilter{}
	for _, filter := range include {
		p, err := regexp.Compile(filter)
		if err != nil {
			return nil, fmt.Errorf("fail to compile filter %s: %w", filter, err)
		}
		f.include = append(f.include, p)
	}
	for _, filter := range exclude {
		p, err := regexp.Compile(filter)
		if err != nil {
			return nil, fmt.Errorf("fail to compile filter %s: %w", filter, err)
		}
		f.exclude = append(f.exclude, p)
	}
	return f, nil
}

// match reports whether the file at relativePath, relative to Dir, is to be
// downloaded: it matches an include filter, or there are none, and matches no
// exclude filter.
func (f *pathFilter) match(relativePath string) bool {
	matched := len(f.include) == 0
	for _, ip := range f.include {
		if ip.MatchString(relativePath) {
			matched = true
			break
		}
	}
	if !matched {
		return false
	}
	for _, ep := range f.exclude {
		if ep.MatchString(relativePath) {
			return false
		}
	}
	return true
}

func (d *DownloadJob) filterFiles(fullSet map[string]*client.TreeOutput, f *pathFilter) map[string]*client.TreeOutput {
	matchedSet := make(map[string]*client.TreeOutput)
	for path, output := range fullSet {
		relativePath, err := filepath.Rel(d.Dir, path)
		if err != nil {
			log.Warningf("failed to get relative path of %s, skip", path)
			continue
		}
		if f.match(relativePath) {
			matchedSet[path] = output
		}
	}
	log.Infof("applied include/exclude-filters on %d files, will partially download %d files",
		len(fullSet), len(matchedSet))
	return matchedSet
}

// chunksIndexOutput returns the chunks index in fullSet, the flattened tree,
// or nil if the tree is not a chunked artifact. Like
// chunkerutil.FindChunksIndex, it prefers _chunks/_chunks_index.json to the
// legacy _chunks_index.json at the root.
func (d *DownloadJob) chunksIndexOutput(fullSet map[string]*client.TreeOutput) *client.TreeOutput {
	for _, path := range []string{
		filepath.Join(d.Dir, chunkerutil.ChunksDirName, chunkerutil.ChunksIndexFileName),
		filepath.Join(d.Dir, chunkerutil.ChunksIndexFileName),
	} {
		if o := fullSet[path]; o != nil && !o.IsEmptyDirectory && o.SymlinkTarget == "" {
			return o
		}
	}
	return nil
}

// filterChunkedFiles applies f to the files of a chunked artifact, as listed
// in index, its chunks index, rather than to its chunk data, which is all
// fullSet, the flattened tree, otherwise holds.
//
// It returns the outputs to download: the chunks the matching files need,
// and whatever else is in the tree, filtered by filterFiles. The chunks index
// is not among them. Instead, filteredIndex is the chunks index of the
// matching files alone, which the caller writes in place of the original, so
// that restoring, or mounting the chunk data of a -chunks-only download, does
// not look for chunks that were not downloaded. If no file matches,
// filteredIndex is nil, and there is nothing to restore, unless the job is
// ChunksOnly, whose chunk data is then an index of no files.
func (d *DownloadJob) filterChunkedFiles(ctx context.Context, fullSet map[string]*client.TreeOutput, index *client.TreeOutput, f *pathFilter) (outputs map[string]*client.TreeOutput, filteredIndex []byte, err error) {
	// The index is needed before anything is downloaded, to know which
	// chunks to download. It is small, and read straight from the remote. It
	// is not one of the files the stats account for, so casproxy serving it
	// is not counted either.
	var data []byte
	err = d.Tracker.Exclude(func() error {
		var err error
		data, _, err = d.Client.ReadBlob(ctx, index.Digest)
		return err
	})
	if err != nil {
		d.remoteFailed = true
		return nil, nil, fmt.Errorf("failed to read the chunks index %s: %w", index.Digest, err)
	}
	var entries []chunkerutil.ChunksIndex
	if err := json.Unmarshal(data, &entries); err != nil {
		return nil, nil, fmt.Errorf("failed to parse the chunks index %s: %w", index.Digest, err)
	}
	d.checkFiltersOnArchive(ctx, entries)

	// Not nil, so that an index of no files is written as [].
	kept := []chunkerutil.ChunksIndex{}
	needed := make(map[string]bool)
	for _, entry := range entries {
		if !f.match(filepath.Clean(entry.Path)) {
			continue
		}
		kept = append(kept, entry)
		for _, chunk := range entry.Chunks {
			needed[chunk.SHA256] = true
		}
	}

	chunksDir := filepath.Join(d.Dir, chunkerutil.ChunksDirName)
	legacyIndex := filepath.Join(d.Dir, chunkerutil.ChunksIndexFileName)
	outputs = make(map[string]*client.TreeOutput)
	rest := make(map[string]*client.TreeOutput)
	chunks := 0
	for path, o := range fullSet {
		switch {
		case path == legacyIndex || path == index.Path:
			// Replaced by filteredIndex.
		case path == chunksDir || strings.HasPrefix(path, chunksDir+string(filepath.Separator)):
			if filepath.Dir(path) != chunksDir {
				continue
			}
			chunks++
			if needed[filepath.Base(path)] {
				outputs[path] = o
			}
		default:
			rest[path] = o
		}
	}
	neededChunks := len(outputs)
	if len(rest) > 0 {
		for path, o := range d.filterFiles(rest, f) {
			outputs[path] = o
		}
	}
	log.InfoContextf(ctx, "applied include/exclude-filters on %d files of the chunked artifact, will restore %d files from %d of %d chunks",
		len(entries), len(kept), neededChunks, chunks)
	// With -chunks-only, the chunk data is the output, and is expected to
	// have a chunks index even if it lists no files.
	if len(kept) == 0 && !d.ChunksOnly {
		return outputs, nil, nil
	}
	if index.Path == legacyIndex {
		d.addNote(NoteLegacyChunksIndexMoved, "Chunks index found at its legacy location %s; the filtered index is written to %s.",
			legacyIndex, filepath.Join(chunksDir, chunkerutil.ChunksIndexFileName))
	}
	filteredIndex, err = json.MarshalIndent(kept, "", "  ")
	if err != nil {
		return nil, nil, fmt.Errorf("failed to marshal the filtered chunks index: %w", err)
	}
	return outputs, filteredIndex, nil
}

// archiveExtensions are the file name extensions, in lower case, of the
// compressed archives checkFiltersOnArchive recognizes.
var archiveExtensions = []string{".zip", ".tar", ".tgz", ".gz", ".bz2", ".xz", ".zst", ".7z"}

// checkFiltersOnArchive logs an error, and notes it with NoteFiltersOnArchive,
// if entries, the chunks index of a chunked artifact that is being filtered,
// holds a single compressed archive, as casuploader -file-path -chunk writes
// for the _chunked_ variant of a zip. The filters can then only keep or drop
// the archive as a whole, which is unlikely to be what the caller meant. The
// _chunked_dir_ variant, from casuploader -zip-path -chunk, lists the files
// inside the zip instead, which the filters can select.
//
// The artifact's name is not known here, so it is recognized by its index:
// one entry, at the root, with an archive's extension. The download goes on
// with the filters applied to the archive's name, so a filter that names the
// archive still works.
func (d *DownloadJob) checkFiltersOnArchive(ctx context.Context, entries []chunkerutil.ChunksIndex) {
	if len(entries) != 1 {
		return
	}
	name := entries[0].Path
	if strings.ContainsRune(filepath.ToSlash(name), '/') {
		return
	}
	lower := strings.ToLower(name)
	if !slices.ContainsFunc(archiveExtensions, func(ext string) bool { return strings.HasSuffix(lower, ext) }) {
		return
	}
	msg := fmt.Sprintf("-include-filters and -exclude-filters apply to %s as a whole: this chunked artifact is a single compressed archive, so files inside it cannot be selected. Download its uncompressed (_chunked_dir_) variant to filter its files.", name)
	log.ErrorContextf(ctx, "%s", msg)
	if d.DownloadStats != nil {
		d.DownloadStats.appendNote(Note{Reason: NoteFiltersOnArchive, Message: msg})
	}
}

func compileCopyFilters(filters []string) ([]*regexp.Regexp, error) {
	var patterns []*regexp.Regexp
	for _, f := range filters {
		p, err := regexp.Compile(f)
		if err != nil {
			return nil, fmt.Errorf("invalid -copy-filters pattern %q: %w", f, err)
		}
		patterns = append(patterns, p)
	}
	return patterns, nil
}

// applyCopyFilters replaces each hardlinked file in files whose final path
// relative to d.Dir matches patterns with a private copy, so modifying it in
// place cannot alter the cache or other files. It works on the temporary
// files, before they are committed.
func (d *DownloadJob) applyCopyFilters(ctx context.Context, patterns []*regexp.Regexp, files []stagedFile) error {
	if len(patterns) == 0 {
		return nil
	}
	for _, f := range files {
		if err := ctx.Err(); err != nil {
			return err
		}
		rel, err := filepath.Rel(d.Dir, f.final)
		if err != nil || !slices.ContainsFunc(patterns, func(p *regexp.Regexp) bool { return p.MatchString(filepath.ToSlash(rel)) }) {
			continue
		}
		info, err := os.Lstat(f.tmp)
		if err == nil && !info.Mode().IsRegular() {
			continue // e.g. a symlink.
		}
		if err != nil {
			return err
		}
		if info.Sys().(*syscall.Stat_t).Nlink <= 1 {
			continue
		}
		// The copy exists to be modified in place, so it gets the canonical
		// mode for its executable bit, which the owner can always write,
		// rather than whatever a consumer may have chmod'ed the shared inode
		// to (the lock-free cache links a blob as is when only bits other
		// than the executable bit have drifted).
		if err := replaceLinkWithCopy(f.tmp, cache.FileMode(cache.IsExecutableMode(info.Mode().Perm()))); err != nil {
			return fmt.Errorf("failed to replace hardlink %s with a copy: %w", f.final, err)
		}
	}
	return nil
}

// replaceLinkWithCopy is how applyCopyFilters unshares a file. It is a
// variable so that tests can make it fail as a full disk would.
var replaceLinkWithCopy = replaceWithCopy

// replaceWithCopy atomically replaces path with a copy of itself on a new inode.
func replaceWithCopy(path string, mode os.FileMode) error {
	src, err := os.OpenFile(path, os.O_RDONLY|syscall.O_NOFOLLOW, 0)
	if err != nil {
		return err
	}
	defer src.Close()
	tmp, err := os.CreateTemp(filepath.Dir(path), "."+filepath.Base(path)+".copy.*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name()) // No-op after a successful rename.
	defer tmp.Close()
	if _, err := io.Copy(tmp, src); err != nil {
		return err
	}
	if err := tmp.Chmod(mode); err != nil {
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmp.Name(), path)
}

// convertTreeOutputListToMap converts a list of client.TreeOutput instances to a map from the
// digest to the client.TreeOutput instance. Meanwhile, it will also returns a list of instances
// whose digest is duplicate with a instance already in the map.
// In the downloader use case, usually, files have the same digest are downloaded only once, and
// will copy duplicated files later.
func convertTreeOutputListToMap(inputs []*client.TreeOutput) (digestMap map[digest.Digest]*client.TreeOutput, dups []*client.TreeOutput) {
	digestMap = make(map[digest.Digest]*client.TreeOutput)

	for _, input := range inputs {
		if _, ok := digestMap[input.Digest]; ok {
			dups = append(dups, input)
		} else {
			digestMap[input.Digest] = input
		}
	}
	return digestMap, dups
}

// removeLeftOverFiles removes the files if they exist.
//
// It is only given outputs that staging has pointed at this attempt's own
// temporary names or at chunk data the attempt claimed, so it never removes a
// file that was in Dir before the run. staging.abort cleans up the rest.
func removeLeftOverFiles(files []*client.TreeOutput) {
	log.Infof("Cleanup on error: remove %d files.", len(files))
	for _, item := range files {
		if err := os.Remove(item.Path); err != nil && !os.IsNotExist(err) {
			// Ignore the error if the file does not exist.
			log.Errorf("failed to remove file %s: %v", item.Path, err)
		}
	}
}

// downloadFilesWithAbsolutePath takes a map of digests to TreeOutput with absolute paths,
// converts these paths to be relative to d.Dir, and then calls d.Client.DownloadFiles.
func (d *DownloadJob) downloadFilesWithAbsolutePath(ctx context.Context, toDownload map[digest.Digest]*client.TreeOutput) error {
	toDownloadRelative := make(map[digest.Digest]*client.TreeOutput, len(toDownload))
	for dg, output := range toDownload {
		// Convert absolute output.Path to be relative to d.Dir
		relPath, err := filepath.Rel(d.Dir, output.Path)
		if err != nil {
			return fmt.Errorf("failed to make path relative for %s: %w", output.Path, err)
		}
		// Create a new TreeOutput with the relative path
		relOutput := *output // Shallow copy
		relOutput.Path = relPath
		toDownloadRelative[dg] = &relOutput
	}

	// Call d.Client.DownloadFiles with d.Dir as destDir and relative paths.
	// We ignore the returned map as it's not used by the callers.
	if _, err := downloadFiles(d.Client, ctx, d.Dir, toDownloadRelative); err != nil {
		return err
	}
	if err := d.verifyBatchEligibleBlobs(ctx, toDownload); err != nil {
		return err
	}
	return normalizeModes(toDownload)
}

// downloadFiles is client.Client.DownloadFiles. It is a variable so that tests
// can make the fetch fail as a full disk would, which the fake CAS cannot.
var downloadFiles = (*client.Client).DownloadFiles

// errBlobDigestMismatch is wrapped by the error for a downloaded blob whose
// file does not match its digest.
var errBlobDigestMismatch = errors.New("downloaded blob does not match its digest")

// verifyBatchEligibleBlobs checks the size and digest of each file in
// downloaded, which the SDK has just written, whose blob it may have fetched
// with BatchReadBlobs. It runs before the files are pushed to the cache or
// committed, so a corrupt blob fails the download rather than poisoning the
// local cache, which would serve it to every later run on the host, or the
// caller's tree.
//
// The SDK verifies the digest of a blob it streams with ByteStream.Read, but
// writes a blob from a BatchReadBlobs response to disk without checking either
// its digest or its size. Only those blobs are checked here, so the cost is a
// read, mostly from the page cache, of files no larger than a batch:
//
//   - The SDK batches only blobs whose sizes, together, fit in
//     Client.MaxBatchSize: BatchDownloadBlobsWithStats fails a batch whose
//     sizes add up to more. A larger blob is always streamed, and verified
//     by the SDK, so it is not read again here. The limit is read from the
//     client after the download, so that it is the one the SDK used,
//     including a server's lower limit, which the client adopts when it
//     connects.
//   - Whether a smaller blob was batched depends on the other blobs fetched
//     with it and on how the client was configured, which the SDK does not
//     report, so every one of them is checked. Empty blobs are too; they
//     cost an open and nothing else.
//
// Blobs served by the local cache are not in downloaded and are not read:
// that would defeat the point of linking them. Duplicates are copied from
// the file checked here.
//
// A mismatch is reported as a failure to fetch, as the SDK's own digest
// mismatch is: corrupt bytes from casproxy are a reason to retry against CAS
// remote. If ctx is done before every blob was checked, the check fails with
// ctx's error, so that blobs it did not read are not pushed or committed.
func (d *DownloadJob) verifyBatchEligibleBlobs(ctx context.Context, downloaded map[digest.Digest]*client.TreeOutput) error {
	limit := int64(d.Client.MaxBatchSize)
	eg, egCtx := errgroup.WithContext(ctx)
	// Like copyFiles, bound the number of files read at once.
	eg.SetLimit(runtime.NumCPU())
	for dg, output := range downloaded {
		if egCtx.Err() != nil {
			// A blob already failed, or ctx is done; the rest need not be
			// read.
			break
		}
		if dg.Size > limit {
			continue
		}
		eg.Go(func() error {
			if err := egCtx.Err(); err != nil {
				return err
			}
			return verifyDownloadedBlob(output.Path, dg)
		})
	}
	if err := eg.Wait(); err != nil {
		return err
	}
	// The loop stops early, without an error from any blob, once ctx is done,
	// which leaves the remaining blobs unchecked.
	return ctx.Err()
}

// verifyDownloadedBlob fails, with an error wrapping errBlobDigestMismatch,
// unless the file at path has digest dg. It is a variable so that tests can
// see which blobs are checked.
var verifyDownloadedBlob = func(path string, dg digest.Digest) error {
	got, err := digest.NewFromFile(path)
	if err != nil {
		return fmt.Errorf("reading downloaded blob %s to verify it: %w", dg, err)
	}
	if got != dg {
		return fmt.Errorf("%w: %s, written to %s, has digest %s", errBlobDigestMismatch, dg, path, got)
	}
	return nil
}

// normalizeModes gives each downloaded file the canonical mode of its tree
// node.
//
// The SDK's own modes depend on how it fetched a blob: it creates batched
// files with ExecutableMode or RegularMode filtered through the umask, but
// chmods streamed executables to ExecutableMode exactly, so a large
// executable comes out 0777 and a small one 0755. Normalizing here makes the
// result the same on every path -- with or without a cache, and whether or
// not Push succeeds -- and independent of the umask. On the cache path Push
// sets the same mode again before sharing the file, which costs nothing
// further.
func normalizeModes(outputs map[digest.Digest]*client.TreeOutput) error {
	for _, output := range outputs {
		if err := os.Chmod(output.Path, fileMode(output)); err != nil {
			return fmt.Errorf("failed to set mode of downloaded file %s: %w", output.Path, err)
		}
	}
	return nil
}

// CalculateTimeout calculates the effective download timeout based on minDownloadMbps and size.
func CalculateTimeout(minDownloadMbps int64, size int64) time.Duration {
	const minTimeout = 10 * time.Second
	if minDownloadMbps <= 0 || size <= 0 {
		return minTimeout // Never return 0 duration.
	}
	// size is in bytes, minDownloadMbps is in megabytes per second.
	// Convert minDownloadMbps to bytes per second for calculation.
	bps := minDownloadMbps * 1024 * 1024
	seconds := float64(size) / float64(bps)
	// Use time.Duration(seconds*float64(time.Second)) to convert seconds to Duration.
	// Add minTimeout to ensure a base timeout.
	// Cap the calculated duration to avoid overflow if seconds is very large.
	// MaxInt64 / time.Second is roughly 292 years, which is a sufficiently large timeout.
	maxDuration := time.Duration(1<<63 - 1)
	calculatedDuration := time.Duration(seconds * float64(time.Second))
	if calculatedDuration < 0 || calculatedDuration > maxDuration-minTimeout { // Check for overflow
		return maxDuration
	}
	return minTimeout + calculatedDuration
}

func calculateAndLogTimeout(ctx context.Context, downloadTimeout time.Duration, minDownloadMbps int64, size int64) time.Duration {
	calculatedTimeout := CalculateTimeout(minDownloadMbps, size)
	log.InfoContextf(ctx, "Calculated dynamic timeout %v based on size %v and min-download-mbps %v", calculatedTimeout.Truncate(time.Millisecond), units.Size(size), minDownloadMbps)

	if parentDeadline, ok := ctx.Deadline(); ok {
		parentRemaining := time.Until(parentDeadline)
		if parentRemaining < calculatedTimeout {
			log.InfoContextf(ctx, "The effective timeout is constrained by download-timeout: %v (%v remaining)", downloadTimeout.Truncate(time.Millisecond), parentRemaining.Truncate(time.Millisecond))
		}
	}
	return calculatedTimeout
}

func (d *DownloadJob) downloadWithoutLocalCache(ctx context.Context, outputs []*client.TreeOutput) error {
	// A blob referenced from several paths is worth fetching only once, but the
	// paths that were folded away still have to be materialized afterwards.
	// Building the map by hand here would silently drop them.
	toDownload, dups := convertTreeOutputListToMap(outputs)

	var sumSize int64
	for _, output := range toDownload {
		sumSize += output.Digest.Size
	}

	var cancel context.CancelFunc = func() {}
	if d.MinDownloadMbps > 0 { // only set timeout if minDownloadMbps is positive.
		timeout := calculateAndLogTimeout(ctx, d.DownloadTimeout, d.MinDownloadMbps, sumSize)
		// Use a child context with the speed-based timeout. Go's context.WithTimeout ensures
		// that the child's deadline is no later than the parent's deadline (the fixed timeout),
		// so the shorter of the two will be used.
		ctx, cancel = context.WithTimeout(ctx, timeout)
	}
	defer cancel()

	start := time.Now()
	if err := d.downloadFilesWithAbsolutePath(ctx, toDownload); err != nil {
		// A full disk is local, and would be just as full for CAS remote.
		d.remoteFailed = !cache.HandleOutOfSpace(d.Cache, err)
		removeLeftOverFiles(outputs)
		if ctx.Err() == context.DeadlineExceeded {
			return context.DeadlineExceeded
		}
		return fmt.Errorf("failed to download files: %w", err)
	}
	log.InfoContextf(ctx, "finished downloading %d files from CAS without local cache, took %s", len(toDownload), time.Since(start))

	if len(dups) > 0 {
		start = time.Now()
		if err := copyFiles(ctx, dups, toDownload); err != nil {
			// A copy can fill the disk as well as a fetch can.
			cache.HandleOutOfSpace(d.Cache, err)
			removeLeftOverFiles(outputs)
			if ctx.Err() == context.DeadlineExceeded {
				return context.DeadlineExceeded
			}
			return fmt.Errorf("failed to copy duplicated files: %w", err)
		}
		log.InfoContextf(ctx, "finished copying/hard-linking %d duplicated files, took %s", len(dups), time.Since(start))
	}

	d.updateDownloadStats(outputs, toDownload, dups)

	return nil
}

// bypassesCache reports whether a blob is too large for the local cache. See
// DownloadJob.CacheMaxBlobSize.
func (d *DownloadJob) bypassesCache(dg digest.Digest) bool {
	return d.CacheMaxBlobSize > 0 && dg.Size > d.CacheMaxBlobSize
}

func (d *DownloadJob) downloadWithLocalCache(ctx context.Context, c cache.Cache, outputs []*client.TreeOutput) error {
	// Files whose blob is over the size limit are neither looked up in the
	// cache nor added to it; they join the cache misses in the download.
	cacheable := make([]*client.TreeOutput, 0, len(outputs))
	var bypassed []*client.TreeOutput
	var bypassedSize int64
	bypassedBlobs := make(map[digest.Digest]bool)
	for _, output := range outputs {
		if d.bypassesCache(output.Digest) {
			bypassed = append(bypassed, output)
			if !bypassedBlobs[output.Digest] {
				bypassedBlobs[output.Digest] = true
				bypassedSize += output.Digest.Size
			}
		} else {
			cacheable = append(cacheable, output)
		}
	}
	if len(bypassed) > 0 {
		log.InfoContextf(ctx, "%d files (%d blobs, %v) are larger than the cache blob size limit of %v; downloading them without the local cache", len(bypassed), len(bypassedBlobs), units.Size(bypassedSize), units.Size(d.CacheMaxBlobSize))
	}
	d.DownloadStats.CacheBypassedFiles = len(bypassedBlobs)
	d.DownloadStats.CacheBypassedBytes = bypassedSize

	var missed []*client.TreeOutput
	// Pull is skipped when there is nothing to look up, because the default
	// cache with -cache-lock holds a host-wide lock for it.
	if len(cacheable) > 0 {
		start := time.Now()
		var cached []*client.TreeOutput
		var err error
		cached, missed, err = c.Pull(ctx, cacheable)
		if err != nil {
			if ctx.Err() == context.DeadlineExceeded {
				return context.DeadlineExceeded
			}
			return fmt.Errorf("failed to pull files from cache: %w", err)
		}
		log.InfoContextf(ctx, "finished pulling %d files from cache, took %s", len(cached), time.Since(start))
	}
	missed = append(missed, bypassed...)

	if len(missed) <= 0 {
		log.InfoContextf(ctx, "All files in cache. Skip downloading files.")
		d.updateDownloadStats(outputs, nil, nil)
		return nil
	}

	toDownload, dups := convertTreeOutputListToMap(missed)

	var sumSize int64
	for _, output := range toDownload {
		sumSize += output.Digest.Size
	}
	log.InfoContextf(ctx, "start downloading %d files, estimated size %v", len(toDownload), units.Size(sumSize))

	var cancel context.CancelFunc = func() {}
	if d.MinDownloadMbps > 0 { // only set timeout if minDownloadMbps is positive.
		timeout := calculateAndLogTimeout(ctx, d.DownloadTimeout, d.MinDownloadMbps, sumSize)
		// Use a child context with the speed-based timeout. Go's context.WithTimeout ensures
		// that the child's deadline is no later than the parent's deadline (the fixed timeout),
		// so the shorter of the two will be used.
		ctx, cancel = context.WithTimeout(ctx, timeout)
	}
	defer cancel()

	start := time.Now()
	if err := d.downloadFilesWithAbsolutePath(ctx, toDownload); err != nil {
		// On a full disk this starts a trim. The failure is local, and the
		// disk would be just as full for CAS remote.
		d.remoteFailed = !cache.HandleOutOfSpace(c, err)
		removeLeftOverFiles(outputs)
		if ctx.Err() == context.DeadlineExceeded {
			return context.DeadlineExceeded
		}
		return fmt.Errorf("failed to download files: %w", err)
	}
	log.InfoContextf(ctx, "finished downloading %d files from CAS, took %s", len(toDownload), time.Since(start))

	d.updateDownloadStats(outputs, toDownload, dups)

	// Push downloaded files to local cache, except those over the size limit.
	toPush := toDownload
	if len(bypassed) > 0 {
		toPush = make(map[digest.Digest]*client.TreeOutput, len(toDownload))
		for dg, output := range toDownload {
			if !d.bypassesCache(dg) {
				toPush[dg] = output
			}
		}
	}
	start = time.Now()
	if len(toPush) == 0 {
		// As with Pull, this spares the default cache's host-wide lock.
		log.InfoContextf(ctx, "No downloaded files to push to local cache: all of them bypass it.")
	} else if err := c.Push(ctx, toPush); err != nil {
		// A cache write failure is not a download failure. Every file the
		// caller asked for is already on disk, complete, and carrying the
		// mode the SDK gave it; all that has been lost is the copy that
		// would have saved a fetch next time. Deleting the tree and failing,
		// which is what this did before, escalated a local and self-healing
		// condition -- a full disk, a cache directory someone made read-only,
		// an evictor that could not keep up -- into a failed test run, and
		// did so on precisely the hosts least able to afford one.
		//
		// A partially ingested cache is fine and needs no unwinding: it is
		// content-addressed, so every blob that did land is independently
		// valid and the rest are ordinary misses.
		//
		// A context error is the exception. There the job itself is over, the
		// tree is not going to be used by anyone, and the usual cleanup and
		// failure are still what the caller expects.
		if ctxErr := ctx.Err(); ctxErr != nil {
			removeLeftOverFiles(outputs)
			if ctxErr == context.DeadlineExceeded {
				return context.DeadlineExceeded
			}
			return fmt.Errorf("failed to push files to cache: %w", err)
		}
		d.addNote(NoteCacheWriteFailed, "Failed to cache %d downloaded files, so they will be fetched again next time: %v", len(toPush), err)
	} else {
		log.InfoContextf(ctx, "finished pushing %d files to local cache, took %s", len(toPush), time.Since(start))
	}

	if len(dups) > 0 {
		// Copy duplicates files to the target location
		start = time.Now()
		if err := copyFiles(ctx, dups, toDownload); err != nil {
			// A copy can fill the disk as well as a fetch can.
			cache.HandleOutOfSpace(c, err)
			removeLeftOverFiles(outputs)
			if ctx.Err() == context.DeadlineExceeded {
				return context.DeadlineExceeded
			}
			return fmt.Errorf("failed to copy duplicated files: %w", err)
		}
		log.InfoContextf(ctx, "finished copying/hard-linking %d duplicated files, took %s", len(dups), time.Since(start))
	}

	return nil
}

// DoDownload downloads a root directory from RBE CAS with the given digest.
// It follows the workflow:
//   - Retrieve the directory tree structure through RBE CAS API
//   - Claim the chunk data paths, if the tree has chunk data
//   - Create all directories
//   - Check with local cache and hard-link cached files to target locations
//   - Download uncached files from remote CAS
//   - Push the uncached files to local cache
//     (blobs larger than CacheMaxBlobSize skip both cache steps)
//   - Copy duplicates files to target locations
//   - Restore chunked files and apply copy filters
//   - Move every file into place
//   - Dump downloadStats
//
// Files and symlinks are written under temporary names and only renamed to
// their paths in the tree once everything else has succeeded. If the
// download fails or is cancelled, what it wrote is removed, and files that
// were in Dir before are left untouched. See staging.
//
// A file already at a path the download writes is replaced, and a note
// records that it was, unless DisableOverwrite is set, in which case the
// download fails instead.
func (d *DownloadJob) DoDownload(ctx context.Context) error {
	d.DownloadStats = &Stats{CASProxy: d.CASProxyStatus}
	// Notes seeded from the caller were logged where they were written, so
	// they go straight into the stats rather than through addNote.
	for _, note := range d.Notes {
		d.DownloadStats.appendNote(note)
	}
	d.remoteFailed = false
	if d.DownloadTimeout > 0 {
		var cancel context.CancelFunc
		// Apply the fixed download timeout as a parent context.
		ctx, cancel = context.WithTimeout(ctx, d.DownloadTimeout)
		defer cancel()
		log.InfoContextf(ctx, "Applying fixed download timeout: %v", d.DownloadTimeout)
	}

	start := time.Now()
	err := d.doDownloadInternal(ctx)
	d.DownloadStats.E2ETimeMS = time.Since(start).Milliseconds()

	// We check the context state before the library error. Once the download
	// has committed (err == nil), a cancellation or timeout during
	// post-commit cleanup does not undo it.
	if errors.Is(ctx.Err(), context.Canceled) {
		// Cancelled by the caller, as on a signal, rather than timed out.
		if err != nil {
			d.DownloadStats.DownloadError = fmt.Sprintf("CANCELLED: %v", context.Cause(ctx))
			err = fmt.Errorf("download cancelled: %w", context.Cause(ctx))
		}
	} else if err != nil && ctx.Err() != nil {
		d.DownloadStats.DownloadError = fmt.Sprintf("TIMED_OUT: download-timeout=%v", d.DownloadTimeout)
		err = context.DeadlineExceeded
	} else if errors.Is(err, context.DeadlineExceeded) {
		d.DownloadStats.DownloadError = fmt.Sprintf("TIMED_OUT: min-download-mbps=%v", d.MinDownloadMbps)
	} else if err != nil {
		// Context is still healthy, so this is a genuine library or network failure.
		d.DownloadStats.DownloadError = err.Error()
		// Fallback: check gRPC status code if the library returned a remote timeout.
		if status.Code(err) == codes.DeadlineExceeded {
			d.DownloadStats.DownloadError = fmt.Sprintf("TIMED_OUT: %v", err)
			err = context.DeadlineExceeded
		}
	}

	if d.DumpJSON != "" {
		if dumpErr := dumpStats(d.DumpJSON, d.DownloadStats); dumpErr != nil {
			log.ErrorContextf(ctx, "failed to dump stats to file: %v", dumpErr)
		}
	}
	return err
}

func (d *DownloadJob) doDownloadInternal(ctx context.Context) error {
	c := d.Client

	copyPatterns, err := compileCopyFilters(d.CopyFilters)
	if err != nil {
		return err
	}

	start := time.Now()
	rootDigest, err := digest.NewFromString(d.Digest)
	if err != nil {
		return fmt.Errorf("failed to parse root digest %s: %v", rootDigest, err)
	}

	rootDir := &repb.Directory{}
	if _, err := c.ReadProto(ctx, rootDigest, rootDir); err != nil {
		d.remoteFailed = true
		return fmt.Errorf("failed to read root directory proto: %v", err)
	}

	dirs, err := c.GetDirectoryTree(ctx, rootDigest.ToProto())
	if err != nil {
		d.remoteFailed = true
		return fmt.Errorf("failed to get directory tree from RBE: %v", err)
	}
	log.InfoContextf(ctx, "Finished GetDirectoryTree")

	t := &repb.Tree{
		Root:     rootDir,
		Children: dirs,
	}

	flattenTreeOutputs, err := c.FlattenTree(t, d.Dir)
	if err != nil {
		return fmt.Errorf("failed to flatten tree: %v", err)
	}
	log.InfoContextf(ctx, "Finished FlattenTree")

	// filteredIndex is the chunks index of the files of a chunked artifact
	// that the filters matched, written in place of the original.
	var filteredIndex []byte
	if len(d.IncludeFilters) > 0 || len(d.ExcludeFilters) > 0 {
		f, err := compilePathFilter(d.IncludeFilters, d.ExcludeFilters)
		if err != nil {
			return fmt.Errorf("failed to filter files/directories: %v", err)
		}
		if index := d.chunksIndexOutput(flattenTreeOutputs); index != nil && !d.LegacyChunkedFilters {
			flattenTreeOutputs, filteredIndex, err = d.filterChunkedFiles(ctx, flattenTreeOutputs, index, f)
			if err != nil {
				return fmt.Errorf("failed to filter the files of the chunked artifact: %w", err)
			}
		} else {
			flattenTreeOutputs = d.filterFiles(flattenTreeOutputs, f)
		}
	}

	outputs := make([]*client.TreeOutput, 0, len(flattenTreeOutputs))
	for _, output := range flattenTreeOutputs {
		outputs = append(outputs, output)
	}
	sort.Slice(outputs, func(i, j int) bool {
		return outputs[i].Path < outputs[j].Path
	})
	dirRetrieveTime := time.Since(start)
	log.InfoContextf(ctx, "finished retriving directory tree from RBE, took %s", dirRetrieveTime)
	d.DownloadStats.DirRetrieveTimeMS = dirRetrieveTime.Milliseconds()

	// Write everything under temporary names, and put it in place only once
	// all of it has succeeded, so a failed or cancelled attempt leaves Dir as
	// it found it.
	s, err := newStaging(d.Dir)
	if err != nil {
		return err
	}
	s.disableOverwrite = d.DisableOverwrite
	committed := false
	defer func() {
		if !committed {
			s.abort()
		}
	}()
	hasChunkData := s.stage(outputs)
	if d.DisableOverwrite {
		// Fail before fetching anything. Files restored from chunk data are
		// not known yet; commit checks those.
		if err := s.checkNoneExist(); err != nil {
			return err
		}
	}
	// A filtered index whose files are all empty needs no chunks, but is
	// still chunk data to claim and restore from.
	if hasChunkData || filteredIndex != nil {
		if err := s.claimChunkData(); err != nil {
			return err
		}
	}
	if filteredIndex != nil {
		indexPath := filepath.Join(d.Dir, chunkerutil.ChunksDirName, chunkerutil.ChunksIndexFileName)
		if err := writeChunksIndex(indexPath, filteredIndex, 0o644); err != nil {
			cache.HandleOutOfSpace(d.Cache, err)
			return fmt.Errorf("failed to write the filtered chunks index: %w", err)
		}
	}
	// The tree's own files, before restored files are added.
	treeFiles := s.files

	start = time.Now()
	outputs, err = prepareSymLinksAndDirs(s, outputs)
	if err != nil {
		return err
	}
	dirPrepareTime := time.Since(start)
	log.InfoContextf(ctx, "finished preparing directories, took %s", dirPrepareTime)
	d.DownloadStats.DirPrepareTimeMS = dirPrepareTime.Milliseconds()

	start = time.Now()
	if d.Cache == nil {
		if err := d.downloadWithoutLocalCache(ctx, outputs); err != nil {
			return err
		}
	} else {
		err = d.downloadWithLocalCache(ctx, d.Cache, outputs)
		if lc, ok := d.Cache.(interface{ LockWaitTimeMS() int64 }); ok {
			d.DownloadStats.CacheLockWaitTimeMS = lc.LockWaitTimeMS()
		}
		if r, ok := d.Cache.(cache.CorruptBlobReporter); ok {
			d.DownloadStats.CorruptBlobsQuarantined = r.CorruptBlobsQuarantined()
		}
		if r, ok := d.Cache.(cache.ModeCopyReporter); ok {
			m := r.ModeCopies()
			d.DownloadStats.ExecMismatchCopies = m.ExecMismatchCopies
			d.DownloadStats.ExecMismatchBytes = m.ExecMismatchBytes
			d.DownloadStats.PermDriftHits = m.PermDriftHits
			d.DownloadStats.UnreadableRepairs = m.UnreadableRepairs
		}
		d.Cache.Close()
		if err != nil {
			return err
		}
	}

	if s.chunksClaimed {
		if err := d.moveChunksIndexFileIfNeeded(); err != nil {
			// Optional, so it does not fail the download, but a run that could not
			// place its chunks index is not quite the run that was asked for.
			d.addNote(NoteChunksIndexMoveFailed, "Failed to move the chunks index file: %v", err)
		}
	}

	fileDownloadTime := time.Since(start)
	log.InfoContextf(ctx, "finished downloading files, took %s", fileDownloadTime)
	d.DownloadStats.FileDownloadTimeMS = fileDownloadTime.Milliseconds()

	if d.ChunksOnly {
		log.InfoContextf(ctx, "Skipping restoring chunked files since chunks-only is true.")
		d.DownloadStats.ChunkRestoreTimeMS = 0
	} else {
		// For a chunked artifact, -copy-filters applies to the files restored
		// from it; otherwise, to the files of the tree. Restoring is decided
		// from this download's tree rather than from Dir, which it has
		// checked holds no chunk data of an earlier run.
		copyCandidates := treeFiles
		if s.chunksClaimed {
			// Restoring does not watch ctx, and can take a while.
			if err := ctx.Err(); err != nil {
				return err
			}
			start = time.Now()
			madeDirs := make(map[string]bool)
			restored, err := restoreFilesTo(d.Dir, d.Dir, func(final string) string {
				// Create the parent here, so that a failed attempt removes
				// it; RestoreFilesTo would otherwise create it untracked. If
				// this fails, so does the restore, with the reason. Each
				// directory is only recorded once it was made, so a failure
				// is retried for the next file in it.
				if dir := filepath.Dir(final); !madeDirs[dir] && s.mkdirAll(dir) == nil {
					madeDirs[dir] = true
				}
				return s.tmpName(final)
			}, restoredFileMode, d.VerifyRestoredChunks)
			if err != nil {
				// On a full disk this starts a trim. The cache is closed by
				// now, which does not stop it from doing that.
				cache.HandleOutOfSpace(d.Cache, err)
				d.evictCorruptChunk(err, outputs)
				return err
			}
			copyCandidates = make([]stagedFile, 0, len(restored))
			for _, r := range restored {
				s.add(r.TmpPath, r.Path)
				copyCandidates = append(copyCandidates, stagedFile{tmp: r.TmpPath, final: r.Path})
			}
			chunkRestoreTime := time.Since(start)
			log.InfoContextf(ctx, "finished restoring %d chunked files, took %s", len(restored), chunkRestoreTime)
			d.DownloadStats.ChunkRestoreTimeMS = chunkRestoreTime.Milliseconds()
		}

		if err := d.applyCopyFilters(ctx, copyPatterns, copyCandidates); err != nil {
			// Each private copy takes new space. The cache is closed by
			// now, which does not stop the hook from starting a trim.
			cache.HandleOutOfSpace(d.Cache, err)
			return err
		}
		// The chunk data has served its purpose. Take it out of Dir before
		// committing, so that failing to leaves Dir untouched.
		cleanupStart := time.Now()
		if d.ChunkTrashDir != "" && s.chunksClaimed {
			// What earlier runs left in the trash, before this one adds to it.
			count, oldest, err := ChunkTrashBacklog(d.ChunkTrashDir)
			if err != nil {
				log.WarningContextf(ctx, "Could not measure the chunk trash backlog in %s: %v", d.ChunkTrashDir, err)
			} else {
				d.DownloadStats.ChunkTrashBacklog = count
				d.DownloadStats.ChunkTrashOldestAgeS = int64(oldest.Seconds())
				if count > 0 {
					log.InfoContextf(ctx, "%d entries left in %s by earlier runs, the oldest %s old", count, d.ChunkTrashDir, oldest.Truncate(time.Second))
				}
			}
		}
		if err := s.discardChunkData(d.ChunkTrashDir); err != nil {
			return err
		}
		d.DownloadStats.ChunkCleanupTimeMS = time.Since(cleanupStart).Milliseconds()
	}

	// The local steps above do not all watch ctx, so a cancelled attempt can
	// get this far. It must not change Dir. Once commit has started, it runs
	// to the end, which is quick.
	if err := ctx.Err(); err != nil {
		return err
	}
	commitStart := time.Now()
	err = s.commit()
	d.DownloadStats.CommitTimeMS = time.Since(commitStart).Milliseconds()
	// Noted even if commit failed part way: what it replaced is gone.
	d.noteReplaced(s.replaced)
	if err != nil {
		return err
	}
	committed = true
	if s.trashed != "" {
		cleanupStart := time.Now()
		d.removeChunkTrash(s.trashed)
		d.DownloadStats.ChunkCleanupTimeMS += time.Since(cleanupStart).Milliseconds()
	}
	return nil
}

// removeChunkTrash removes trashed, the chunk data this download moved into
// ChunkTrashDir: in the background through StartChunkTrashRemoval if it can,
// and otherwise now. The download has committed by then, so a failure is only
// logged; whatever is left is removed by the next background removal.
func (d *DownloadJob) removeChunkTrash(trashed string) {
	if d.StartChunkTrashRemoval != nil {
		err := d.StartChunkTrashRemoval(d.ChunkTrashDir)
		if err == nil {
			log.Infof("Removing the chunk data moved to %s in the background", trashed)
			return
		}
		log.Warningf("Failed to start removing the chunk data moved to %s in the background; removing it now: %v", trashed, err)
	}
	if err := removeAllTrashEntry(trashed); err != nil {
		log.Warningf("Failed to remove the chunk data moved to %s: %v", trashed, err)
	}
}

// restoreFilesTo is chunkerutil.RestoreFilesTo. It is a variable so that tests
// can make the restore fail as a full disk would.
var restoreFilesTo = chunkerutil.RestoreFilesTo

// writeChunksIndex is how a filtered download writes the chunks index of the
// files it restores. It is a variable so that tests can make it fail as a
// full disk would.
var writeChunksIndex = os.WriteFile

// restoredFileMode is the mode of a file restored from a chunked artifact
// whose chunks index gives it the mode m: the canonical mode of every other
// file this package downloads, by the same executable bit.
func restoredFileMode(m os.FileMode) os.FileMode {
	return cache.FileMode(cache.IsExecutableMode(m))
}

// evictCorruptChunk looks at err, from restoring files from the chunk data in
// outputs, for a chunk whose bytes did not match its SHA-256. If there is
// one, it counts it in the stats and removes it from the local cache, so that
// the next run fetches it again instead of failing on the same bytes. The
// download fails either way.
//
// The chunk is still in Dir at this point, as a hard link to the cached blob
// or a copy of it, which is what lets the cache tell whether its blob is the
// corrupt one. The cache is closed by now; EvictCorruptBlob does not need it
// open.
func (d *DownloadJob) evictCorruptChunk(err error, outputs []*client.TreeOutput) {
	var mismatch *chunker.ChunkMismatchError
	if !errors.As(err, &mismatch) {
		return
	}
	d.DownloadStats.CorruptChunks++
	if d.Cache == nil {
		return
	}
	i := slices.IndexFunc(outputs, func(o *client.TreeOutput) bool { return o.Path == mismatch.Path })
	if i < 0 {
		log.Errorf("Corrupt chunk %s is not a file of the tree; not removing it from the local cache", mismatch.Path)
		return
	}
	dg := outputs[i].Digest
	if dg.Hash != mismatch.Want {
		// The artifact itself is inconsistent: a fresh copy of the blob
		// would fail the same way, so evicting it would gain nothing.
		log.Errorf("Corrupt chunk %s has digest %s, which does not match its name; not removing it from the local cache", mismatch.Path, dg)
		return
	}
	evictor, ok := d.Cache.(cache.CorruptBlobEvictor)
	if !ok {
		log.Errorf("Corrupt chunk %s cannot be removed from a local cache of type %T; later downloads may fail on it too", mismatch.Path, d.Cache)
		return
	}
	removed, evictErr := evictor.EvictCorruptBlob(dg, mismatch.Path)
	switch {
	case evictErr != nil:
		log.Errorf("Failed to remove the blob %s of corrupt chunk %s from the local cache; later downloads may fail on it too: %v", dg, mismatch.Path, evictErr)
	case removed:
		log.Warningf("Removed the blob %s of corrupt chunk %s from the local cache, so the next download fetches it again", dg, mismatch.Path)
	default:
		log.Warningf("Left the blob %s of corrupt chunk %s in the local cache: it is intact, or no longer there", dg, mismatch.Path)
	}
}

// maxReplacedExamples is how many replaced paths noteReplaced names.
const maxReplacedExamples = 3

// noteReplaced records a note, if any files were replaced, with how many and
// a few of their paths relative to Dir.
func (d *DownloadJob) noteReplaced(replaced []string) {
	if len(replaced) == 0 {
		return
	}
	examples := make([]string, 0, maxReplacedExamples)
	for _, p := range replaced[:min(len(replaced), maxReplacedExamples)] {
		if rel, err := filepath.Rel(d.Dir, p); err == nil {
			p = rel
		}
		examples = append(examples, p)
	}
	d.addNote(NoteExistingFilesReplaced, "Replaced %d existing files in %s, such as %s; -disable-overwrite would have failed this run", len(replaced), d.Dir, strings.Join(examples, ", "))
}

// Moves the index file to its primary location if not already there. Needed for very old builds.
func (d *DownloadJob) moveChunksIndexFileIfNeeded() error {
	chunkDir := filepath.Join(d.Dir, chunkerutil.ChunksDirName)
	if _, err := os.Stat(chunkDir); err != nil {
		return nil // skip if chunkDir does not exist.
	}
	primaryIndexFile := filepath.Join(chunkDir, chunkerutil.ChunksIndexFileName)
	if _, err := os.Stat(primaryIndexFile); err == nil {
		return nil // skip if primaryIndexFile already exists.
	}
	secondaryIndexFile := filepath.Join(d.Dir, chunkerutil.ChunksIndexFileName)
	if _, err := os.Stat(secondaryIndexFile); err != nil {
		return fmt.Errorf("no chunks index file found")
	}
	if err := os.Rename(secondaryIndexFile, primaryIndexFile); err != nil {
		return fmt.Errorf("failed to move chunks index file: %v", err)
	}

	d.addNote(NoteLegacyChunksIndexMoved, "Chunks index file moved from %s to %s.", secondaryIndexFile, primaryIndexFile)

	return nil
}

// TransferredSize returns the bytes that had to come over the network, whether
// casproxy served them or not.
func (d *DownloadJob) TransferredSize() int64 {
	if d.DownloadStats == nil {
		return 0
	}
	return d.DownloadStats.SizeProxyHot + d.DownloadStats.SizeProxyCold + d.DownloadStats.SizeCold
}

// WANSize returns the bytes that had to be fetched from CAS remote, either by
// this client or by casproxy on its behalf. It is an upper bound: see Stats.
func (d *DownloadJob) WANSize() int64 {
	if d.DownloadStats == nil {
		return 0
	}
	return d.DownloadStats.SizeProxyCold + d.DownloadStats.SizeCold
}

// TotalSize returns the sum of all file sizes in the tree.
func (d *DownloadJob) TotalSize() int64 {
	if d.DownloadStats == nil {
		return 0
	}
	s := d.DownloadStats
	return s.SizeHot + s.SizeDedup + s.SizeProxyHot + s.SizeProxyCold + s.SizeCold
}

// ProxyHotSize returns the bytes casproxy served out of its own disk cache.
func (d *DownloadJob) ProxyHotSize() int64 {
	if d.DownloadStats == nil {
		return 0
	}
	return d.DownloadStats.SizeProxyHot
}

// HotSize returns the bytes served by the worker's local directory cache.
func (d *DownloadJob) HotSize() int64 {
	if d.DownloadStats == nil {
		return 0
	}
	return d.DownloadStats.SizeHot
}
