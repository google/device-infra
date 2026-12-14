package cache

import (
	"context"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"sync/atomic"
	"time"

	log "github.com/golang/glog"
	"github.com/bazelbuild/remote-apis-sdks/go/pkg/client"
	"github.com/bazelbuild/remote-apis-sdks/go/pkg/digest"
	"github.com/google/device-infra/src/devtools/rbe/common/storage"
)

// LayoutVersionDir is the subdirectory of -cache-dir that holds the lock-free
// cache.
//
// The two cache implementations disagree about on-disk layout: LocalCache
// stores blobs flat as <cache-dir>/<hash> alongside a state.json index, while
// common/storage shards them into bucket directories (here
// <cache-dir>/v2/ab/<hash>; see lockFreeLayout) and keeps no index. Sharing
// one root would not corrupt anything, but it would be worse than that in a
// quiet way: the sharded evictor only ever walks the layout's bucket
// directories, so flat blobs left by LocalCache are never enumerated and can
// never be reclaimed. A host that switched implementations would carry its old
// cache as dead weight forever, on exactly the disks this change exists to keep
// from filling up.
//
// Keeping each layout in its own directory also makes the flag a real toggle:
// flipping it back and forth picks up a cold cache, not a corrupted one.
const LayoutVersionDir = "v2"

// lockFreeLayout is the bucket layout of the lock-free cache under
// LayoutVersionDir: 256 buckets, as <cache-dir>/v2/ab/<hash>.
//
// casdownloader's caches are small, 8k to 174k blobs per host. Over the
// 65,536 buckets casproxy uses that leaves 0-3 files per bucket, so a trim
// that samples a few dozen buckets to choose its cutoff age sees almost
// nothing; over 256 buckets it sees 30-680 files in each.
//
// The layout is part of the directory's on-disk contract: every process
// sharing a cache, downloads and trims alike, must use the same one, and a
// future change of layout needs a new LayoutVersionDir rather than a flag.
var lockFreeLayout = storage.Layout256

// newLockFreeStorage opens the lock-free cache's store under cacheDir,
// creating the directory if needed. Every opener goes through here so that
// all of them agree on lockFreeLayout.
func newLockFreeStorage(cacheDir string, opts ...storage.Option) (*storage.Storage, error) {
	root := filepath.Join(cacheDir, LayoutVersionDir)
	store, err := storage.New(root, append([]storage.Option{storage.WithLayout(lockFreeLayout)}, opts...)...)
	if err != nil {
		return nil, fmt.Errorf("failed to create lock-free cache at %s: %w", root, err)
	}
	return store, nil
}

// These are compile-time assertions rather than documentation. The caller finds
// CorruptBlobsQuarantined and the other reporters by type assertion, which
// fails silently: a signature that drifted would not break the build, it would
// just quietly stop reporting corrupt blobs.
var (
	_ Cache                = (*LockFreeCache)(nil)
	_ CorruptBlobReporter  = (*LockFreeCache)(nil)
	_ CorruptBlobEvictor   = (*LockFreeCache)(nil)
	_ ModeCopyReporter     = (*LockFreeCache)(nil)
	_ StorageStatsReporter = (*LockFreeCache)(nil)
	_ OutOfSpaceHandler    = (*LockFreeCache)(nil)
)

// LockFreeCache caches downloaded blobs using common/storage.
//
// It exists to replace the whole-cache flock that LocalCache takes around every
// Push and Pull. That lock serializes every casdownloader on a host against
// every other one, and the critical section is not small: it spans loading and
// rewriting luci's state.json index, which is O(cache entries) work performed
// once per operation. common/storage needs no such lock. Content addressing
// makes blobs immutable once published, and publication is a single atomic
// link(2) or rename(2), so readers and writers never need to exclude each other.
type LockFreeCache struct {
	store *storage.Storage
	// sharesInodes records whether a materialized destination can be the same
	// inode as the cached blob. It is false for a store built
	// WithoutHardlinks, which always copies, and that is what lets
	// applyFileMode fix a mode in place instead of re-materializing the file.
	sharesInodes bool
	// touchInterval is how stale a blob's mtime must be before a hit
	// refreshes it. It is the evictor's LazyTouchInterval after the evictor
	// has applied its default, read once because casdownloader never changes
	// its configuration mid-run.
	touchInterval time.Duration

	// What applyFileMode did about hits whose blob was not canonical. See
	// ModeCopyStats.
	execMismatchCopies, execMismatchBytes atomic.Int64
	permDriftHits, unreadableRepairs      atomic.Int64
	permUpgrades                          atomic.Int64
	// The first of each is logged with its path, so that a host reporting
	// them also says which file to look at. Later ones are only counted: a
	// drifted blob can produce one per hit.
	execMismatchLogged, permDriftLogged, unreadableLogged, permUpgradeLogged atomic.Bool

	// startEvictor starts casdownloader -trim-only in the background for
	// this cache through startTrim, and says what it did; why is for the
	// log. It is set only for a cache opened with Options.StartTrims, and
	// OnOutOfSpace calls it.
	startEvictor func(why string) trimStart
}

// NewLockFreeCache creates a LockFreeCache rooted under cacheDir.
//
// useHardlink reports whether the cache directory and the download directory
// are on the same filesystem. It is a statement of fact about the deployment
// rather than a preference: passing false when they are on different devices
// skips a link(2) per blob that is guaranteed to fail with EXDEV, and keeps the
// copy-fallback counters meaningful. Correctness does not depend on it, because
// both directions fall back to copying on their own.
//
// cfg tunes eviction. The evictor is configured but not started: casdownloader
// is a one-shot process, so a background polling loop would outlive the process
// by microseconds. Downloads never wait on, or fail because of, eviction or
// space accounting. The cache is trimmed by a separate pass, Trim, which
// casdownloader -trim-only runs, and which Open starts in the background when
// the cache needs it; see maybeStartTrim.
func NewLockFreeCache(cacheDir string, cfg storage.EvictorConfig, useHardlink bool) (*LockFreeCache, error) {
	var opts []storage.Option
	if !useHardlink {
		opts = append(opts, storage.WithoutHardlinks())
	}

	store, err := newLockFreeStorage(cacheDir, opts...)
	if err != nil {
		return nil, err
	}
	root := store.RootDir()
	if err := store.ConfigureEvictor(cfg); err != nil {
		return nil, fmt.Errorf("failed to configure evictor for %s: %w", root, err)
	}
	active, err := store.EvictorConfig()
	if err != nil {
		return nil, fmt.Errorf("failed to read evictor config for %s: %w", root, err)
	}

	return &LockFreeCache{store: store, sharesInodes: useHardlink, touchInterval: active.LazyTouchInterval}, nil
}

// Pull materializes the requested blobs from the cache into their target paths.
//
// It returns the items it satisfied and the items that were not cached. A
// cached blob whose size does not match its digest is removed and its item is
// returned as a miss; see discardCorruptHit. Files already written are removed
// if the call fails partway, so a failed Pull leaves no partial tree behind.
func (c *LockFreeCache) Pull(ctx context.Context, all []*client.TreeOutput) (cached, missed []*client.TreeOutput, err error) {
	for _, item := range all {
		hit, err := c.store.HardlinkTo(item.Digest.Hash, item.Path)
		if err != nil {
			c.removePulledFiles(cached)
			return nil, nil, fmt.Errorf("failed to materialize %s from cache: %w", item.Path, err)
		}
		if !hit {
			missed = append(missed, item)
			continue
		}

		// Record the item before inspecting it, not after. The file exists
		// on disk as of HardlinkTo above, so from here on it is something the
		// cleanup path has to remove; applyFileMode only changes how it got
		// there, not whether it is there.
		cached = append(cached, item)

		// applyFileMode needs this stat anyway, so checking the size here
		// adds no syscall to a hit.
		info, err := statPulled(item.Path)
		if err != nil {
			c.removePulledFiles(cached)
			return nil, nil, fmt.Errorf("failed to stat %s after pulling it from cache: %w", item.Path, err)
		}
		if info.Size() != item.Digest.Size {
			if err := c.discardCorruptHit(item, info, fmt.Sprintf("is %d bytes, want %d", info.Size(), item.Digest.Size)); err != nil {
				c.removePulledFiles(cached)
				return nil, nil, err
			}
			cached = cached[:len(cached)-1]
			missed = append(missed, item)
			continue
		}

		// Give the blob credit for this use, as LocalCache does by touching
		// its LRU index. This cache has no index: the evictor orders blobs by
		// mtime, and without this a blob ages from the moment it was first
		// downloaded however often it is reused, so eviction removes the
		// oldest ingest rather than the least recently used. The interval
		// keeps a hot blob from costing an inode write on every hit.
		//
		// Where the destination is a hard link, it shares the blob's inode
		// and so its mtime moves too. That mtime was never meaningful: a
		// linked destination already carries whatever mtime the blob had,
		// which is when some earlier run happened to ingest it.
		c.store.TouchIfOlderThan(item.Digest.Hash, c.touchInterval)

		discard, err := c.applyFileMode(item, info)
		if err != nil {
			c.removePulledFiles(cached)
			return nil, nil, err
		}
		if discard {
			if err := c.discardCorruptHit(item, info, fmt.Sprintf("has mode %#o, which its owner cannot read", info.Mode().Perm())); err != nil {
				c.removePulledFiles(cached)
				return nil, nil, err
			}
			cached = cached[:len(cached)-1]
			missed = append(missed, item)
		}
	}
	return cached, missed, nil
}

// discardCorruptHit turns a hit on an unusable blob into a miss. info is the
// Lstat of the materialized file, and why says what is wrong with the blob,
// for the log.
//
// The blobs it is used for are the wrong size, or unreadable to their owner
// and impossible to fix; see applyFileMode for the second.
//
// Blobs are content-addressed, so a blob of the wrong size is not the blob it
// is named after. This happens when something writes a materialized output in
// place, which on the hard link path writes the cached blob itself, or when a
// crash leaves a short file under a valid name. Nothing else would remove such
// a blob: every hit refreshes its mtime, so the evictor sees it as in use and
// keeps serving it.
//
// The blob is removed first, and always, even if the destination cannot be
// removed afterwards. The blob is shared by every consumer on the host, so
// leaving it would keep serving the bad bytes to all of them; the destination
// belongs to this run alone, and a failed Pull cleans it up anyway. Removing
// the blob needs only info, not the destination, so nothing is lost by doing
// it first. Then the destination is removed, so the caller never sees the bad
// file, and the item is reported as a miss: the caller downloads it again, and
// Push caches the good copy.
//
// Only the size is checked. That catches the in-place edits seen so far, such
// as a 4 KiB vbmeta image padded to 64 KiB, and truncation. A blob of the
// right size with the wrong content is not caught.
//
// Only a failure to remove the destination is an error. A blob that cannot be
// removed is logged and left in place: this run still downloads correct bytes,
// and later runs find the blob again and download again too.
//
// Each case is logged. That is an exception to the storage package's policy of
// counting rather than logging per-blob conditions, and it is affordable
// because the condition does not repeat: the blob is gone once it has been
// found, so the next Pull of it is an ordinary miss.
func (c *LockFreeCache) discardCorruptHit(item *client.TreeOutput, info os.FileInfo, why string) error {
	removed, err := c.store.RemoveCorruptBlob(item.Digest.Hash, item.Digest.Size, info)
	switch {
	case err != nil:
		log.Warningf("Cached blob %s pulled to %s %s; could not remove the blob from the cache: %v",
			item.Digest.Hash, item.Path, why, err)
	case removed:
		log.Warningf("Cached blob %s pulled to %s %s; removed it from the cache",
			item.Digest.Hash, item.Path, why)
	default:
		log.Warningf("Cached blob %s pulled to %s %s; another process already removed or replaced the blob",
			item.Digest.Hash, item.Path, why)
	}

	if err := removeFile(item.Path); err != nil && !os.IsNotExist(err) {
		return fmt.Errorf("failed to remove corrupt file %s pulled from cache: %w", item.Path, err)
	}
	return nil
}

// removeFile removes a corrupt file pulled from the cache. It is a variable so
// that tests can make the removal fail, which no file mode can arrange for a
// file that Pull itself has just created.
var removeFile = os.Remove

// EvictCorruptBlob removes the cached blob for dg after path, a file
// materialized from it, failed verification. See CorruptBlobEvictor.
//
// It removes the blob through the store's RemoveCorruptBlob, so the removal
// is counted in StorageStats().CorruptBlobs with the wrong-size hits Pull
// finds, and a blob another process has replaced in the meantime is left
// alone. It does not touch path, which belongs to the caller.
func (c *LockFreeCache) EvictCorruptBlob(dg digest.Digest, path string) (bool, error) {
	// The hash names the file to remove. Tree digests reach here unvalidated
	// (FlattenTree does not check them), and one such as "../../x" would name
	// a file outside the cache.
	if err := dg.Validate(); err != nil {
		return false, fmt.Errorf("refusing to evict blob with invalid digest %v: %w", dg, err)
	}
	blob, err := c.store.Open(dg.Hash)
	if errors.Is(err, os.ErrNotExist) {
		return false, nil
	}
	if err != nil {
		return false, fmt.Errorf("opening cached blob %s: %w", dg.Hash, err)
	}
	defer blob.Close()
	corrupt, info, err := cachedBlobIsCorrupt(blob, path, dg)
	if err != nil || !corrupt {
		return false, err
	}
	removed, err := c.store.RemoveCorruptBlob(dg.Hash, dg.Size, info)
	if err != nil {
		return false, fmt.Errorf("removing corrupt cached blob %s: %w", dg.Hash, err)
	}
	return removed, nil
}

// statPulled stats a file Pull has just materialized. It is a variable so that
// tests can make the stat fail, which nothing on disk can arrange for a file
// that HardlinkTo has just created.
var statPulled = os.Lstat

// CorruptBlobsQuarantined returns how many hits Pull has found to be the wrong
// size and turned into misses since the cache was created. Blobs reported
// through EvictCorruptBlob are counted too, from the time they are reported.
func (c *LockFreeCache) CorruptBlobsQuarantined() int64 {
	return c.store.Stats().CorruptBlobs
}

// StorageStats returns the counters of the underlying store.
func (c *LockFreeCache) StorageStats() storage.Stats {
	return c.store.Stats()
}

// applyFileMode makes a materialized file usable with the permission bits
// (mode & 0777) its tree node calls for. info is the Lstat of the file. It
// reports discard when the blob is unusable and could not be fixed, in which
// case the caller turns the hit into a miss.
//
// Permissions are a property of the inode, but executability in REAPI is a
// property of the tree node: the same blob can legitimately appear as
// executable in one directory and not in another, which is not a rare corner
// once you consider how many trees contain an empty file. A hard link cannot
// represent both at once. Push gives every blob the canonical permission bits
// for the executable bit it was ingested with, so the common case is an exact
// match and costs nothing beyond the stat Pull already made.
//
// Otherwise, on the hard link path, in this order:
//
//   - A blob its owner cannot read is broken for every path linked to it and
//     every future hit, so it is fixed in place first: chmod'ed to the
//     canonical permission bits for its current executable bit. It is safe
//     because it can only add owner access, never remove access anyone relies
//     on, and it is the only repair available: replacing the blob would mean
//     reading it. If the chmod fails, the blob is discarded.
//   - A blob whose executable bit matches the tree node's and whose bits are
//     a subset of the canonical ones is upgraded in place: chmod'ed to the
//     canonical mode. That is how blobs cached as 0640/0750, the canonical
//     modes before 0644/0755, reach the current modes on their next hit
//     instead of when they are evicted. Like the repair, it only adds access.
//     If the chmod fails, as it does for a blob another user owns, the blob
//     is treated as drifted.
//   - Any other blob whose executable bit matches the tree node's is linked as
//     is. Its bits only differ when a consumer chmod'ed a materialized file,
//     and through the shared inode the blob, typically to add permissions;
//     they do not change what the file is for. The drift is counted, not
//     copied or repaired.
//   - A blob whose executable bit differs gets this destination a private
//     copy with the canonical permission bits, and is itself left alone.
//     LocalCache instead chmod'ed the link it had just made, which flipped
//     the executable bit under every path already linked to the blob: last
//     writer won. That is how CAS clients packaged without the bit lost it
//     under running invocations (b/435764868).
//
// A known gap: a consumer that flips only the executable bit of a
// hard-linked blob, as chmod -x does, leaves the other canonical mode, which
// is indistinguishable from content ingested that way. Later hits wanting the
// original bit copy, and are counted as exec mismatches, until the blob is
// evicted. Paths already sharing the inode see the consumer's chmod; nothing on
// the cache side can prevent that.
//
// A store that cannot hard link is exempt from all of this. There HardlinkTo
// materialized the destination by copying, so it is already an inode nobody
// else refers to and a chmod changes nothing but this path. Taking the general
// route anyway would copy the file a second time to arrive at a file it already
// had, which on the cross-device deployment is the whole reason the first copy
// was expensive.
func (c *LockFreeCache) applyFileMode(item *client.TreeOutput, info os.FileInfo) (discard bool, err error) {
	want := fileMode(item).Perm()
	have := info.Mode().Perm()
	if have == want {
		return false, nil
	}

	if !c.sharesInodes {
		if err := os.Chmod(item.Path, want); err != nil {
			return false, fmt.Errorf("failed to set mode %#o on %s: %w", want, item.Path, err)
		}
		return false, nil
	}

	if have&0o400 == 0 {
		fixed := FileMode(IsExecutableMode(have)).Perm()
		if err := chmodBlob(item.Path, fixed); err != nil {
			log.Warningf("Cached blob %s pulled to %s has mode %#o, which its owner cannot read, and could not be fixed: %v",
				item.Digest.Hash, item.Path, have, err)
			return true, nil
		}
		c.unreadableRepairs.Add(1)
		if !c.unreadableLogged.Swap(true) {
			log.Warningf("Cached blob %s pulled to %s had mode %#o, which its owner cannot read; set it to %#o. Further repairs are counted, not logged.",
				item.Digest.Hash, item.Path, have, fixed)
		}
		if have = fixed; have == want {
			return false, nil
		}
	}

	if IsExecutableMode(have) == item.IsExecutable {
		if have&^want == 0 {
			err := chmodBlob(item.Path, want)
			if err == nil {
				c.permUpgrades.Add(1)
				if !c.permUpgradeLogged.Swap(true) {
					log.Infof("Cached blob %s pulled to %s had mode %#o; upgraded it to the canonical %#o. Further upgrades are counted, not logged.",
						item.Digest.Hash, item.Path, have, want)
				}
				return false, nil
			}
			if !c.permUpgradeLogged.Swap(true) {
				log.Infof("Could not upgrade cached blob %s pulled to %s from mode %#o to the canonical %#o; linking it as is: %v. Further failures are not logged.",
					item.Digest.Hash, item.Path, have, want, err)
			}
		}
		c.permDriftHits.Add(1)
		if !c.permDriftLogged.Swap(true) {
			log.Infof("Linked cached blob %s to %s with mode %#o, changed after it was cached; canonical is %#o. Further drifted hits are counted, not logged.",
				item.Digest.Hash, item.Path, have, want)
		}
		return false, nil
	}

	if err := replaceWithPrivateCopy(item.Path, want); err != nil {
		return false, fmt.Errorf("failed to re-materialize %s with mode %#o: %w", item.Path, want, err)
	}
	c.execMismatchCopies.Add(1)
	c.execMismatchBytes.Add(item.Digest.Size)
	if !c.execMismatchLogged.Swap(true) {
		log.Infof("Copied cached blob %s to %s because it has mode %#o, the other executability; want %#o. Further copies for this reason are counted, not logged.",
			item.Digest.Hash, item.Path, have, want)
	}
	return false, nil
}

// chmodBlob chmods a file that is a hard link to a cached blob, and so the
// blob itself. It is a variable so that tests can make it fail, which nothing
// on disk can arrange for a file its owner has just linked.
var chmodBlob = os.Chmod

// ModeCopies returns what applyFileMode has done about non-canonical blobs
// since the cache was created.
func (c *LockFreeCache) ModeCopies() ModeCopyStats {
	return ModeCopyStats{
		ExecMismatchCopies: c.execMismatchCopies.Load(),
		ExecMismatchBytes:  c.execMismatchBytes.Load(),
		PermDriftHits:      c.permDriftHits.Load(),
		UnreadableRepairs:  c.unreadableRepairs.Load(),
		PermUpgrades:       c.permUpgrades.Load(),
	}
}

// replaceWithPrivateCopy swaps path for an independent copy of itself carrying
// perm, leaving any other links to the original inode untouched.
//
// The copy is read from path rather than from the cache, which keeps the
// operation independent of whether the blob is still cached: eviction only
// unlinks the cache's directory entry, and the file in front of us holds its
// own reference to the bytes. Writing a temporary sibling and renaming it into
// place means path is never absent, and never a truncated prefix, at any point
// a concurrent reader could observe.
func replaceWithPrivateCopy(path string, perm os.FileMode) error {
	src, err := os.Open(path)
	if err != nil {
		return err
	}
	defer src.Close()

	dir, base := filepath.Dir(path), filepath.Base(path)
	tmp, err := os.CreateTemp(dir, "."+base+".mode.*")
	if err != nil {
		return err
	}
	tmpName := tmp.Name()
	defer func() {
		tmp.Close()
		os.Remove(tmpName)
	}()

	// CreateTemp forces 0600, so set the permissions we actually want. Chmod
	// on the descriptor is not filtered through the umask the way the mode
	// argument to OpenFile would be.
	if err := tmp.Chmod(perm); err != nil {
		return err
	}
	if _, err := io.Copy(tmp, src); err != nil {
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmpName, path)
}

// removePulledFiles undoes a partially completed Pull.
func (c *LockFreeCache) removePulledFiles(cached []*client.TreeOutput) {
	if len(cached) == 0 {
		return
	}
	log.Infof("Cleanup on error: remove %d files pulled from cache", len(cached))
	for _, item := range cached {
		if err := os.Remove(item.Path); err != nil && !os.IsNotExist(err) {
			log.Errorf("failed to remove file %s: %v", item.Path, err)
		}
	}
}

// Push ingests freshly downloaded files into the cache.
//
// Ingestion is by hard link where the filesystem allows it, so the bytes are
// not written twice. That makes each cached blob and its downloaded file one
// inode, which is sound here because casdownloader's outputs are read-only
// artifacts, but it is also why permissions are normalized first: once the link
// exists the mode is shared, and it is too late to set it for this file alone.
//
// If ingesting a file fails because the disk is full, Push starts a trim (see
// HandleOutOfSpace) and returns the error at once, without trying the rest.
func (c *LockFreeCache) Push(ctx context.Context, all map[digest.Digest]*client.TreeOutput) error {
	for _, item := range all {
		// Normalize before sharing. The downloaded file is still private at
		// this point, so this is the last moment at which its mode can be
		// fixed without touching anyone else's view of the blob.
		want := fileMode(item)
		if err := os.Chmod(item.Path, want); err != nil {
			return fmt.Errorf("failed to set mode %#o on %s before caching it: %w", want.Perm(), item.Path, err)
		}
		if err := ingestBlob(c.store, item.Digest.Hash, item.Path); err != nil {
			err = fmt.Errorf("failed to cache %s: %w", item.Path, err)
			HandleOutOfSpace(c, err)
			return err
		}
	}
	return nil
}

// ingestBlob is how Push ingests a file. It is a variable so that tests can
// make it fail as a full disk would, which nothing on a test's disk can
// arrange.
var ingestBlob = (*storage.Storage).HardlinkFrom

// Close reports what the cache did. There is no index to flush.
func (c *LockFreeCache) Close() error {
	m := c.ModeCopies()
	log.Infof("lock-free cache: %s; non-canonical hits: %d exec mismatch copies (%d bytes), %d perm drift linked as is, %d unreadable blobs repaired, %d upgraded to the canonical mode",
		c.store.Stats().Summary(), m.ExecMismatchCopies, m.ExecMismatchBytes, m.PermDriftHits, m.UnreadableRepairs, m.PermUpgrades)
	return nil
}
