// Package chunkerutil provides utility functions for chunking files.
package chunkerutil

import (
	"cmp"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"slices"
	"sync"
	"sync/atomic"
	"time"

	log "github.com/golang/glog"
	"github.com/google/device-infra/src/devtools/rbe/common/chunker"
)

const (
	// ChunksDirName is the name of the dir for chunk files.
	ChunksDirName = "_chunks"
	// ChunksIndexFileName is the name of the chunks index file.
	ChunksIndexFileName = "_chunks_index.json"
	// snippetSize is the size of the snippet to log when logging file snippets.
	snippetSize = 1024
)

// ChunksIndex is the index of all chunks for a file.
// A chunks index file contains a list of chunks index entries, one for each file for the upload.
type ChunksIndex struct {
	// Relative to target dir
	Path    string              `json:"path"`
	ModTime time.Time           `json:"mod_time"`
	Mode    os.FileMode         `json:"mode"`
	Chunks  []chunker.ChunkInfo `json:"chunks"`
}

// ChunkFile chunks the file and returns ChunksIndex for restoration.
func ChunkFile(srcPath string, dstPath, chunksDir string, avgChunkSize int) (ChunksIndex, error) {
	chunks, err := chunker.ChunkFile(srcPath, chunksDir, avgChunkSize)
	if err != nil {
		return ChunksIndex{}, fmt.Errorf("failed to chunk the file %s: %v", srcPath, err)
	}
	info, err := os.Stat(srcPath)
	if err != nil {
		return ChunksIndex{}, err
	}
	return ChunksIndex{Path: dstPath, ModTime: info.ModTime(), Mode: info.Mode(), Chunks: chunks}, nil
}

// CreateIndexFile creates the index file for the collection of ChunksIndex and chunks.
func CreateIndexFile(inDir string, chunksIndex []ChunksIndex) error {
	outputContent, err := json.MarshalIndent(chunksIndex, "", "  ")
	if err != nil {
		return fmt.Errorf("failed to marshall chunk index: %v", err)
	}

	indexPath := filepath.Join(inDir, ChunksIndexFileName)
	if err = os.WriteFile(indexPath, outputContent, 0644); err != nil {
		return fmt.Errorf("failed to write chunk index file: %v", err)
	}

	linkedPath := filepath.Join(inDir, ChunksDirName, ChunksIndexFileName)
	if err := os.Link(indexPath, linkedPath); err != nil {
		// Creating a backup index file is redundant, so we don't fail the upload if this fails.
		log.Errorf("failed to hardlink chunk index file: %v", err)
	}

	hash := sha256.Sum256(outputContent)
	log.Infof("hash of index file: %s", hex.EncodeToString(hash[:]))

	return nil
}

func logFileSnippets(filepath string, content []byte) {
	if len(content) == 0 {
		log.Warningf("File %s is empty.", filepath)
		return
	}

	log.Infof("File %s size: %d bytes", filepath, len(content))

	if len(content) <= 2*snippetSize {
		log.Infof("File content snippet:\n%s", string(content))
		return
	}
	log.Infof("File content snippet (first %d bytes):\n%s", snippetSize, string(content[:snippetSize]))
	log.Infof("File content snippet (last %d bytes):\n%s", snippetSize, string(content[len(content)-snippetSize:]))
}

// chtimes and chmod are indirections over os.Chtimes and os.Chmod so that
// tests can make them fail, which they never do on a file the restore has
// just created.
var (
	chtimes = os.Chtimes
	chmod   = os.Chmod
)

// RestoreFiles restores files to dstDir with chunks index file and chunks file in srcDir.
// Each file gets the mode and mtime in its index entry, and so is a private
// copy, except for entries of legacy indexes that have no mtime, which are
// restored with chunker.RestoreFile. Chunks are not verified against their
// SHA-256; see RestoreFilesTo.
func RestoreFiles(srcDir string, dstDir string, keepChunks bool) error {
	chunksIndexEntries, found, err := readChunksIndex(srcDir)
	if err != nil || !found {
		return err
	}

	if _, err := restoreEntries(srcDir, dstDir, chunksIndexEntries, restoreOptions{}); err != nil {
		return err
	}

	if keepChunks {
		log.Infof("Skipping deletion of chunk files and index file since keep-chunks is true.")
		return nil
	}

	err = DeleteChunkFilesAndIndex(srcDir)
	log.Infof("restored %d chunked files", len(chunksIndexEntries))
	return err
}

// Restored is a file restored by RestoreFilesTo.
type Restored struct {
	// TmpPath is where the file was restored, as named by tmpName.
	TmpPath string
	// Path is where the file belongs: dstDir joined with its path in the
	// chunks index.
	Path string
}

// RestoreFilesTo restores the files in the chunks index in srcDir without
// putting them in place. Each file is restored to tmpName(path), where path is
// its final path under dstDir, and the (temporary, final) pairs are returned
// for the caller to rename into place.
//
// A restored file has the mode mode(m), where m is the mode in its index
// entry, but not the mtime in the entry, which is ignored: a copy has the time
// it was written, and a hard link the time its chunk has, which a cache may
// change whenever the chunk is used. Setting the mtime would take a private
// copy of every file, a single chunk included, for a time that callers do not
// get for files that are not chunked either. mode must not be nil.
//
// A file made of a single chunk is hard linked to the chunk, rather than
// copied, if verify is not set and the chunk file has the same owner
// executable bit, the one CAS trees carry, as mode(m). It then shares the
// chunk's inode, which may be shared with a cache, and must be treated as
// read-only; see chunker.RestoreFile. Its permission bits are the chunk's,
// which differ from mode(m) only if the chunk's did. Every other file is a
// private copy.
//
// tmpName must return a path, in an existing directory or one that can be
// created, that is not otherwise in use, since a failed call removes the
// files it restored. Unlike RestoreFiles, RestoreFilesTo does not delete the
// chunks or the index. It returns nothing if srcDir has no chunks index.
//
// Every path in the index must be local, as defined by filepath.IsLocal, or
// nothing is restored. If several entries have the same path, only the last
// is restored and returned.
//
// With verify, every file is copied, and each chunk is checked against its
// SHA-256 as it is copied, and a chunk that does not match fails the call with
// a *chunker.ChunkMismatchError; see chunker.RestoreFile. Without it, chunks
// are copied unread by the kernel where it can.
func RestoreFilesTo(srcDir, dstDir string, tmpName func(path string) string, mode func(os.FileMode) os.FileMode, verify bool) ([]Restored, error) {
	if mode == nil {
		return nil, errors.New("RestoreFilesTo needs a mode function")
	}
	chunksIndexEntries, found, err := readChunksIndex(srcDir)
	if err != nil || !found {
		return nil, err
	}

	restored, err := restoreEntries(srcDir, dstDir, chunksIndexEntries, restoreOptions{tmpName: tmpName, mode: mode, verify: verify})
	if err != nil {
		for _, r := range restored {
			if rmErr := os.Remove(r.TmpPath); rmErr != nil && !errors.Is(rmErr, os.ErrNotExist) {
				log.Warningf("failed to remove %s after a failed restore: %v", r.TmpPath, rmErr)
			}
		}
		return nil, err
	}
	log.Infof("restored %d chunked files", len(restored))
	return restored, nil
}

// readChunksIndex reads the chunks index in dir. found is false, with no
// error, if dir has none.
func readChunksIndex(dir string) (entries []ChunksIndex, found bool, err error) {
	indexPath, err := FindChunksIndex(dir)
	if err != nil {
		log.Infof("no chunk index file found, skip restoring chunked files")
		return nil, false, nil
	}

	index, err := os.ReadFile(indexPath)
	if err != nil {
		return nil, false, fmt.Errorf("can't read chunk index file: %v", err)
	}

	hash := sha256.Sum256(index)
	log.Infof("hash of index file: %s", hex.EncodeToString(hash[:]))

	if err := json.Unmarshal(index, &entries); err != nil {
		logFileSnippets(indexPath, index)
		return nil, false, fmt.Errorf("can't unmarshal chunk index file: %v", err)
	}
	return entries, true, nil
}

// maxRestoreConcurrency caps the number of files restoreEntries restores in
// parallel. File restoration is dominated by per-file metadata syscalls
// (open, link, chmod, close) rather than copy_file_range bandwidth, so
// moderate concurrency overlaps syscall latency without exhausting file
// descriptors.
const maxRestoreConcurrency = 16

// restoreConcurrency returns the number of files restoreEntries restores in
// parallel. It is a variable so that tests can force concurrency on machines
// with a single CPU.
var restoreConcurrency = func() int {
	return max(1, min(runtime.NumCPU(), maxRestoreConcurrency))
}

// restoreOptions says how restoreEntries restores files.
type restoreOptions struct {
	// tmpName, if set, names the private path a file is restored to from its
	// final path under dstDir. Otherwise files are restored to their final
	// paths.
	tmpName func(string) string
	// mode, if set, gives the mode of a restored file from the mode in its
	// index entry, and the mtime in the entry is ignored, as RestoreFilesTo
	// describes. Otherwise each file gets the mode and mtime in its entry, as
	// RestoreFiles describes.
	mode func(os.FileMode) os.FileMode
	// verify checks every chunk that is copied against its SHA-256.
	verify bool
}

// restoreEntries restores each of chunksIndexEntries to opts.tmpName(path), or
// to path if opts.tmpName is nil, where path is its final path under dstDir.
// It returns the files restored so far, including when it fails.
//
// If several entries restore to the same path, only the last is restored, as
// it was the one left in place when entries were restored one at a time.
func restoreEntries(srcDir, dstDir string, chunksIndexEntries []ChunksIndex, opts restoreOptions) ([]Restored, error) {
	// Check every path before restoring anything, so a bad index leaves no
	// files behind. A path that is absolute or climbs out with ".." would
	// otherwise be written outside dstDir.
	for _, chunksIndex := range chunksIndexEntries {
		if !filepath.IsLocal(chunksIndex.Path) {
			return nil, fmt.Errorf("chunk index entry path %q is not a local path", chunksIndex.Path)
		}
	}

	// Find the last entry for each final path. Entries restored in parallel
	// to the same path would race on it.
	last := make(map[string]int, len(chunksIndexEntries))
	for i, chunksIndex := range chunksIndexEntries {
		last[filepath.Join(dstDir, chunksIndex.Path)] = i
	}
	if dups := len(chunksIndexEntries) - len(last); dups > 0 {
		log.Warningf("chunk index has %d entries for paths that a later entry also restores; restoring only the last entry for each path", dups)
	}

	// Resolve target paths sequentially on the caller's goroutine so tmpName
	// callbacks (such as casdownloader's staging directory tracker) do not
	// need to synchronize concurrent calls.
	targets := make([]Restored, len(chunksIndexEntries))
	order := make([]int, 0, len(last))
	for i, chunksIndex := range chunksIndexEntries {
		finalPath := filepath.Join(dstDir, chunksIndex.Path)
		if last[finalPath] != i {
			continue
		}
		dstPath := finalPath
		if opts.tmpName != nil {
			dstPath = opts.tmpName(finalPath)
		}
		targets[i] = Restored{TmpPath: dstPath, Path: finalPath}
		order = append(order, i)
	}
	// Start multi-chunk files first so a large image does not begin last and
	// become a tail straggler.
	slices.SortStableFunc(order, func(a, b int) int {
		return cmp.Compare(len(chunksIndexEntries[b].Chunks), len(chunksIndexEntries[a].Chunks))
	})

	chunksDir := filepath.Join(srcDir, ChunksDirName)
	restoredMask := make([]bool, len(chunksIndexEntries))

	// Every mode and time set below lands on a private copy. A hard link to
	// the chunk would share its inode with the chunk, which casdownloader
	// links into its shared cache, so a chmod or chtimes would rewrite the
	// cached blob's mode for every user, or backdate its mtime so that the
	// evictor drops it early.
	restoreCopy := chunker.RestoreFileCopy
	if opts.tmpName != nil {
		// tmpName names a path nobody else reads, so the file may be written
		// there directly rather than through another temporary file and
		// rename.
		restoreCopy = chunker.RestorePrivateFileCopy
	}

	restoreOne := func(i int) error {
		chunksIndex := chunksIndexEntries[i]
		dstPath := targets[i].TmpPath
		if opts.mode == nil && chunksIndex.ModTime.IsZero() { // for backward compatibility
			// Nothing is applied to the restored file afterwards, so it may
			// share an inode with its chunk.
			if err := chunker.RestoreFile(dstPath, chunksDir, chunksIndex.Chunks, opts.verify); err != nil {
				return err
			}
			restoredMask[i] = true
			return nil
		}

		if opts.mode == nil {
			if err := restoreCopy(dstPath, chunksDir, chunksIndex.Chunks, opts.verify); err != nil {
				return err
			}
			restoredMask[i] = true
			// Set the times while the file is still writable: once a
			// read-only mode is applied, utimensat can fail on some
			// filesystems, e.g. NFS.
			if err := chtimes(dstPath, chunksIndex.ModTime, chunksIndex.ModTime); err != nil {
				return fmt.Errorf("failed to set times of restored file %s: %w", dstPath, err)
			}
			if err := chmod(dstPath, chunksIndex.Mode); err != nil {
				return fmt.Errorf("failed to set mode of restored file %s: %w", dstPath, err)
			}
			return nil
		}

		mode := opts.mode(chunksIndex.Mode)
		if !opts.verify && len(chunksIndex.Chunks) == 1 && linkChunk(dstPath, chunksDir, chunksIndex.Chunks[0], mode) {
			restoredMask[i] = true
			return nil
		}
		if err := restoreCopy(dstPath, chunksDir, chunksIndex.Chunks, opts.verify); err != nil {
			return err
		}
		restoredMask[i] = true
		if mode != chunker.RestoredFileMode {
			if err := chmod(dstPath, mode); err != nil {
				return fmt.Errorf("failed to set mode of restored file %s: %w", dstPath, err)
			}
		}
		return nil
	}

	workers := min(restoreConcurrency(), len(order))
	var (
		wg       sync.WaitGroup
		mu       sync.Mutex
		firstErr error
		nextIdx  atomic.Int64
	)
	nextIdx.Store(-1)

	for range workers {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for {
				k := int(nextIdx.Add(1))
				if k >= len(order) {
					return
				}
				mu.Lock()
				failed := firstErr != nil
				mu.Unlock()
				if failed {
					return
				}
				if err := restoreOne(order[k]); err != nil {
					mu.Lock()
					if firstErr == nil {
						firstErr = err
					}
					mu.Unlock()
					return
				}
			}
		}()
	}
	wg.Wait()

	restored := make([]Restored, 0, len(order))
	for i, ok := range restoredMask {
		if ok {
			restored = append(restored, targets[i])
		}
	}
	return restored, firstErr
}

// linkChunk makes path a hard link to chunk, a file's only chunk, and reports
// whether it did. It does not link a chunk whose owner executable bit differs
// from mode's, which would need a chmod that must not touch the chunk's inode,
// a chunk file that is not a regular file, such as a symlink, which link(2)
// would link rather than follow, or one that cannot be linked, for example
// because it already has as many links as the filesystem allows; the caller
// copies it instead.
func linkChunk(path, chunksDir string, chunk chunker.ChunkInfo, mode os.FileMode) bool {
	// chunk.SHA256 is not checked to be a SHA-256 in hex before it is joined
	// to chunksDir. casuploader names each chunk by its SHA-256 when it writes
	// the index, and the index is restored as it was uploaded, as are the
	// chunk files named by it, so checking the name would only cost time.
	info, err := os.Lstat(filepath.Join(chunksDir, chunk.SHA256))
	if err != nil || !info.Mode().IsRegular() || info.Mode()&0o100 != mode&0o100 {
		// A chunk that is missing fails the copy, with the reason.
		return false
	}
	return chunker.LinkChunk(path, chunksDir, chunk) == nil
}

// FindChunksIndex returns the path of ChunksIndex file in the dir.
func FindChunksIndex(dir string) (string, error) {
	indexPath := filepath.Join(dir, ChunksDirName, ChunksIndexFileName)
	if _, err := os.Stat(indexPath); err != nil {
		indexPath = filepath.Join(dir, ChunksIndexFileName)
		if _, err := os.Stat(indexPath); os.IsNotExist(err) {
			return "", fmt.Errorf("chunk index file not found in %s", dir)
		}
	}
	return indexPath, nil
}

// DeleteChunkFilesAndIndex deletes chunk files dir and the chunk index file.
func DeleteChunkFilesAndIndex(dir string) error {
	// Delete chunk index file and chunks dir
	if err := os.Remove(filepath.Join(dir, ChunksIndexFileName)); err != nil {
		if !errors.Is(err, os.ErrNotExist) {
			return fmt.Errorf("error deleting chunk index file: %v", err)
		}
	}
	if err := os.RemoveAll(filepath.Join(dir, ChunksDirName)); err != nil {
		return fmt.Errorf("error deleting chunks dir: %v", err)
	}

	return nil
}
