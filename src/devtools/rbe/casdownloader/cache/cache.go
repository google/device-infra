// Package cache is a utility to support file caching.
package cache

import (
	"context"
	"fmt"
	"os"

	"github.com/bazelbuild/remote-apis-sdks/go/pkg/client"
	"github.com/bazelbuild/remote-apis-sdks/go/pkg/digest"
	"github.com/google/device-infra/src/devtools/rbe/common/storage"
)

// Cache supports caching files with underlying various cache solution.
type Cache interface {
	Push(context.Context, map[digest.Digest]*client.TreeOutput) error
	Pull(context.Context, []*client.TreeOutput) ([]*client.TreeOutput, []*client.TreeOutput, error)
	Close() error
}

// CorruptBlobReporter is implemented by caches that check each hit and discard
// cached blobs that no longer match their digest. It is separate from Cache,
// so that a caller finds it by type assertion and LocalCache, which does no
// such check, does not have to claim it.
type CorruptBlobReporter interface {
	// CorruptBlobsQuarantined returns how many hits this cache has found
	// corrupt and turned into misses since it was created.
	CorruptBlobsQuarantined() int64
}

// CorruptBlobEvictor is implemented by caches that can remove a blob that a
// caller found corrupt after the cache served it, such as a chunk whose bytes
// did not match its SHA-256 when casdownloader restored a file from it with
// -verify-restored-chunks.
//
// Pull does not hash what it serves, because that would read every byte of
// every hit; a caller that reads the bytes anyway can find the corruption
// then. Without this, the bad blob would stay in the cache, and every later
// run on the host would be served it and fail the same way.
type CorruptBlobEvictor interface {
	// EvictCorruptBlob removes the cached blob for dg, given that path, a
	// file materialized from it, failed verification against dg. It reports
	// whether it removed the blob.
	//
	// If path is a hard link to the cached blob, the blob is the corrupt
	// file and is removed without being read. Otherwise path is a copy, which
	// may have been corrupted on its own, so the cached blob is hashed and
	// removed only if it does not match dg either.
	EvictCorruptBlob(dg digest.Digest, path string) (removed bool, err error)
}

// cachedBlobIsCorrupt reports whether the cached blob open as blob is
// corrupt, given that path, a file materialized from it, failed verification
// against dg. blobInfo is the blob's stat, for the caller to remove it by.
//
// The blob is read only if path is not the blob itself. Reading it then is
// affordable because it happens only after a verification failure.
func cachedBlobIsCorrupt(blob *os.File, path string, dg digest.Digest) (corrupt bool, blobInfo os.FileInfo, err error) {
	blobInfo, err = blob.Stat()
	if err != nil {
		return false, nil, err
	}
	if info, err := os.Lstat(path); err == nil && os.SameFile(info, blobInfo) {
		return true, blobInfo, nil
	}
	got, err := digest.NewFromReader(blob)
	if err != nil {
		return false, blobInfo, fmt.Errorf("hashing cached blob %s: %w", dg.Hash, err)
	}
	return got != dg, blobInfo, nil
}

// ModeCopyStats counts the hits whose cached blob did not carry the canonical
// permission bits the tree node calls for, by what the cache did about it.
type ModeCopyStats struct {
	// ExecMismatchCopies are hits on a blob whose executable bit differs from
	// the tree node's, which cost a private copy of the blob: the same
	// content is used as executable in one tree and not in another, or a
	// consumer flipped the bit through a hard link.
	ExecMismatchCopies int64
	ExecMismatchBytes  int64
	// PermDriftHits are hits on a blob whose executable bit matches but whose
	// other permission bits are not canonical, which only happens when
	// something chmod'ed a materialized file and, through the shared inode,
	// the cached blob with it. They are linked as is, without a copy.
	PermDriftHits int64
	// UnreadableRepairs are hits on a blob its owner could not read, chmod'ed
	// back to the canonical mode in place before use.
	UnreadableRepairs int64
	// PermUpgrades are hits on a blob whose executable bit matches and whose
	// permission bits are a subset of the canonical ones, such as a blob
	// cached as 0640 before the canonical modes became 0644/0755, chmod'ed
	// to the canonical mode in place before use. They are not counted in
	// PermDriftHits.
	PermUpgrades int64
}

// ModeCopyReporter is implemented by caches that give a hit its own inode when
// the cached blob's mode does not match. Like CorruptBlobReporter it is found
// by type assertion, so LocalCache, which chmods the shared inode instead, does
// not have to claim it.
type ModeCopyReporter interface {
	// ModeCopies returns the mode-mismatch copies made since the cache was
	// created.
	ModeCopies() ModeCopyStats
}

// StorageStatsReporter is implemented by caches built on common/storage. It
// exposes that package's counters, chiefly copy fallbacks and corrupt blobs,
// which is how a cache shared by many processes on one disk shows whether it
// is healthy.
type StorageStatsReporter interface {
	// StorageStats returns the storage counters accumulated since the cache
	// was created.
	StorageStats() storage.Stats
}

// Cache implementations as reported by Impl. They are values of a metric
// field, so an existing value should not be renamed.
const (
	ImplNone     = "none"
	ImplLuci     = "luci"
	ImplLockFree = "lockfree"
	ImplOther    = "other"
)

// Impl names the implementation of c, or ImplNone when there is no cache.
func Impl(c Cache) string {
	switch c.(type) {
	case nil:
		return ImplNone
	case *LocalCache:
		return ImplLuci
	case *LockFreeCache:
		return ImplLockFree
	default:
		return ImplOther
	}
}

// The canonical modes of casdownloader's files, by the executable bit of their
// tree node. REAPI specifies only that bit, so these fix the rest: every file
// casdownloader materializes or caches gets exactly one of them, on every path,
// independent of the umask. Both caches share this one definition, so
// switching between them does not change what a destination looks like.
//
// They are the modes Soong gives build outputs and their zip entries, so a file
// reads the same whether it came from a CAS tree, was restored from a chunked
// artifact's index, or was extracted from the zip on a non-CAS fallback. They
// let every user on the host read the files: casdownloader's outputs are
// read-only build artifacts, and its directories are already world-readable.
//
// Until this was 0644/0755 they were 0640/0750, and caches on lab hosts still
// hold blobs with those modes. LockFreeCache upgrades such a blob in place on
// its next hit; see applyFileMode.
const (
	ExecutableMode = os.FileMode(0o755)
	RegularMode    = os.FileMode(0o644)
)

// FileMode returns the canonical mode of a file whose tree node has the given
// executable bit.
func FileMode(executable bool) os.FileMode {
	if executable {
		return ExecutableMode
	}
	return RegularMode
}

// IsExecutableMode reports whether perm marks a file executable in the sense
// CAS trees use: the REAPI SDK sets a FileNode's is_executable from the owner
// execute bit when it builds a tree (filemetadata.Compute), so that is the bit
// that has to agree. It is also the bit that matters when, as in the lab,
// every process runs as the owner.
func IsExecutableMode(perm os.FileMode) bool {
	return perm&0o100 != 0
}

func fileMode(output *client.TreeOutput) os.FileMode {
	return FileMode(output.IsExecutable)
}
