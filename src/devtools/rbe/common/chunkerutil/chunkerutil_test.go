package chunkerutil

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"math/rand"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
	"time"

	"github.com/google/device-infra/src/devtools/rbe/common/chunker"
)

func TestFindChunksIndex(t *testing.T) {
	// Test case: Index file exists directly in the given directory.
	t.Run("IndexInDir", func(t *testing.T) {
		// Create a temporary directory for the test.
		tmpDir := t.TempDir()
		// Define the expected path for the index file.
		expectedPath := filepath.Join(tmpDir, ChunksIndexFileName)
		// Create a dummy index file at the expected location.
		if _, err := os.Create(expectedPath); err != nil {
			t.Fatalf("Failed to create dummy index file: %v", err)
		}

		// Call FindChunksIndex and check if it returns the correct path.
		gotPath, err := FindChunksIndex(tmpDir)
		if err != nil {
			t.Errorf("FindChunksIndex() returned an unexpected error: %v", err)
		}
		if gotPath != expectedPath {
			t.Errorf("FindChunksIndex() = %v, want %v", gotPath, expectedPath)
		}
	})

	// Test case: Index file exists in the _chunks subfolder.
	t.Run("IndexInChunksSubfolder", func(t *testing.T) {
		// Create a temporary directory and a _chunks subdirectory.
		tmpDir := t.TempDir()
		chunksDir := filepath.Join(tmpDir, ChunksDirName)
		if err := os.Mkdir(chunksDir, 0755); err != nil {
			t.Fatalf("Failed to create chunks dir: %v", err)
		}
		// Define the expected path for the index file inside _chunks.
		expectedPath := filepath.Join(chunksDir, ChunksIndexFileName)
		// Create a dummy index file at the expected location.
		if _, err := os.Create(expectedPath); err != nil {
			t.Fatalf("Failed to create dummy index file: %v", err)
		}

		// Call FindChunksIndex and verify the result.
		gotPath, err := FindChunksIndex(tmpDir)
		if err != nil {
			t.Errorf("FindChunksIndex() returned an unexpected error: %v", err)
		}
		if gotPath != expectedPath {
			t.Errorf("FindChunksIndex() = %v, want %v", gotPath, expectedPath)
		}
	})

	// Test case: Index file is not found in either location.
	t.Run("IndexNotFound", func(t *testing.T) {
		// Create an empty temporary directory.
		tmpDir := t.TempDir()
		// Call FindChunksIndex and expect an error.
		_, err := FindChunksIndex(tmpDir)
		if err == nil {
			t.Error("FindChunksIndex() was expected to return an error, but it did not")
		}
	})

	// Test case: Index file exists in both the directory and the _chunks subfolder.
	// The function should prioritize the one in the _chunks subfolder.
	t.Run("IndexInBothLocations", func(t *testing.T) {
		// Create a temporary directory and a _chunks subdirectory.
		tmpDir := t.TempDir()
		chunksDir := filepath.Join(tmpDir, ChunksDirName)
		if err := os.Mkdir(chunksDir, 0755); err != nil {
			t.Fatalf("Failed to create chunks dir: %v", err)
		}

		// Create a dummy index file in the root of the temp directory.
		indexPathInDir := filepath.Join(tmpDir, ChunksIndexFileName)
		if _, err := os.Create(indexPathInDir); err != nil {
			t.Fatalf("Failed to create dummy index file in dir: %v", err)
		}

		// Create another dummy index file in the _chunks subfolder.
		// This is the one we expect to be found.
		expectedPath := filepath.Join(chunksDir, ChunksIndexFileName)
		if _, err := os.Create(expectedPath); err != nil {
			t.Fatalf("Failed to create dummy index file in chunks dir: %v", err)
		}

		// Call FindChunksIndex and verify it returns the path to the file in _chunks.
		gotPath, err := FindChunksIndex(tmpDir)
		if err != nil {
			t.Errorf("FindChunksIndex() returned an unexpected error: %v", err)
		}
		if gotPath != expectedPath {
			t.Errorf("FindChunksIndex() = %v, want %v", gotPath, expectedPath)
		}
	})
}

// TestRestoreFiles_DoesNotModifyCachedChunk restores a single-chunk file whose
// chunk is hard linked into a cache, as casdownloader's chunks are. Applying
// the file's mode and mtime must not touch the cached blob.
func TestRestoreFiles_DoesNotModifyCachedChunk(t *testing.T) {
	for _, keepChunks := range []bool{false, true} {
		t.Run(fmt.Sprintf("keepChunks=%v", keepChunks), func(t *testing.T) {
			srcDir := t.TempDir()
			dstDir := t.TempDir()
			cacheDir := t.TempDir()

			const content = "single chunk content"
			h := sha256.Sum256([]byte(content))
			sha := hex.EncodeToString(h[:])
			chunksDir := filepath.Join(srcDir, ChunksDirName)
			if err := os.Mkdir(chunksDir, 0755); err != nil {
				t.Fatalf("Failed to create chunks dir: %v", err)
			}
			chunkPath := filepath.Join(chunksDir, sha)
			if err := os.WriteFile(chunkPath, []byte(content), 0644); err != nil {
				t.Fatalf("Failed to write chunk: %v", err)
			}
			blobPath := filepath.Join(cacheDir, sha)
			if err := os.Link(chunkPath, blobPath); err != nil {
				t.Fatalf("Failed to link chunk into cache: %v", err)
			}
			blobBefore, err := os.Stat(blobPath)
			if err != nil {
				t.Fatalf("Failed to stat blob: %v", err)
			}

			modTime := time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC)
			const mode = os.FileMode(0755)
			index := []ChunksIndex{{
				Path:    filepath.Join("a", "restored.bin"),
				ModTime: modTime,
				Mode:    mode,
				Chunks:  []chunker.ChunkInfo{{SHA256: sha, Offset: 0}},
			}}
			if err := CreateIndexFile(srcDir, index); err != nil {
				t.Fatalf("CreateIndexFile failed: %v", err)
			}

			if err := RestoreFiles(srcDir, dstDir, keepChunks); err != nil {
				t.Fatalf("RestoreFiles failed: %v", err)
			}

			restoredPath := filepath.Join(dstDir, "a", "restored.bin")
			got, err := os.ReadFile(restoredPath)
			if err != nil {
				t.Fatalf("Failed to read restored file: %v", err)
			}
			if string(got) != content {
				t.Errorf("Restored content = %q, want %q", got, content)
			}
			restored, err := os.Stat(restoredPath)
			if err != nil {
				t.Fatalf("Failed to stat restored file: %v", err)
			}
			if restored.Mode().Perm() != mode {
				t.Errorf("Restored mode = %#o, want %#o", restored.Mode().Perm(), mode)
			}
			if !restored.ModTime().Equal(modTime) {
				t.Errorf("Restored mtime = %v, want %v", restored.ModTime(), modTime)
			}

			blobAfter, err := os.Stat(blobPath)
			if err != nil {
				t.Fatalf("Failed to stat blob: %v", err)
			}
			if os.SameFile(restored, blobAfter) {
				t.Error("Restored file shares an inode with the cached blob, want an independent copy")
			}
			if blobAfter.Mode() != blobBefore.Mode() {
				t.Errorf("Cached blob mode = %v after restore, want it unchanged as %v", blobAfter.Mode(), blobBefore.Mode())
			}
			if !blobAfter.ModTime().Equal(blobBefore.ModTime()) {
				t.Errorf("Cached blob mtime = %v after restore, want it unchanged as %v", blobAfter.ModTime(), blobBefore.ModTime())
			}
		})
	}
}

// writeChunk writes content as a chunk file in chunksDir and returns its name.
func writeChunk(t *testing.T, chunksDir, content string) string {
	t.Helper()
	if err := os.MkdirAll(chunksDir, 0755); err != nil {
		t.Fatalf("Failed to create chunks dir: %v", err)
	}
	h := sha256.Sum256([]byte(content))
	sha := hex.EncodeToString(h[:])
	if err := os.WriteFile(filepath.Join(chunksDir, sha), []byte(content), 0644); err != nil {
		t.Fatalf("Failed to write chunk: %v", err)
	}
	return sha
}

// exists reports whether path exists.
func exists(t *testing.T, path string) bool {
	t.Helper()
	_, err := os.Stat(path)
	if err != nil && !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("Failed to stat %s: %v", path, err)
	}
	return err == nil
}

// TestChunkFileAndRestoreFiles_RoundTrip chunks files of several sizes,
// modes and mtimes the way casuploader does, writes the index, and restores
// them the way casdownloader does.
func TestChunkFileAndRestoreFiles_RoundTrip(t *testing.T) {
	files := []struct {
		path    string
		size    int
		mode    os.FileMode
		modTime time.Time
	}{
		{"empty", 0, 0644, time.Date(2019, 1, 1, 0, 0, 0, 0, time.UTC)},
		{"small.txt", 100, 0600, time.Date(2020, 2, 2, 2, 2, 2, 0, time.UTC)},
		{filepath.Join("bin", "tool"), 10000, 0755, time.Date(2021, 3, 3, 3, 3, 3, 0, time.UTC)},
		{filepath.Join("deep", "nested", "ro.dat"), 70000, 0444, time.Date(2022, 4, 4, 4, 4, 4, 0, time.UTC)},
	}
	for _, keepChunks := range []bool{false, true} {
		t.Run(fmt.Sprintf("keepChunks=%v", keepChunks), func(t *testing.T) {
			srcDir := t.TempDir()
			uploadDir := t.TempDir()
			dstDir := t.TempDir()
			chunksDir := filepath.Join(uploadDir, ChunksDirName)
			if err := os.Mkdir(chunksDir, 0755); err != nil {
				t.Fatalf("Failed to create chunks dir: %v", err)
			}

			want := make(map[string][]byte)
			var index []ChunksIndex
			for i, f := range files {
				data := make([]byte, f.size)
				rand.New(rand.NewSource(int64(i))).Read(data)
				want[f.path] = data
				src := filepath.Join(srcDir, fmt.Sprintf("src%d", i))
				if err := os.WriteFile(src, data, 0644); err != nil {
					t.Fatalf("Failed to write source: %v", err)
				}
				if err := os.Chmod(src, f.mode); err != nil {
					t.Fatalf("Failed to chmod source: %v", err)
				}
				if err := os.Chtimes(src, f.modTime, f.modTime); err != nil {
					t.Fatalf("Failed to set source times: %v", err)
				}

				entry, err := ChunkFile(src, f.path, chunksDir, 1)
				if err != nil {
					t.Fatalf("ChunkFile(%s) failed: %v", f.path, err)
				}
				if entry.Path != f.path || entry.Mode != f.mode || !entry.ModTime.Equal(f.modTime) {
					t.Errorf("ChunkFile(%s) = {Path: %q, Mode: %v, ModTime: %v}, want {%q, %v, %v}",
						f.path, entry.Path, entry.Mode, entry.ModTime, f.path, f.mode, f.modTime)
				}
				index = append(index, entry)
			}
			if err := CreateIndexFile(uploadDir, index); err != nil {
				t.Fatalf("CreateIndexFile failed: %v", err)
			}
			indexPath := filepath.Join(uploadDir, ChunksIndexFileName)
			if !exists(t, indexPath) || !exists(t, filepath.Join(chunksDir, ChunksIndexFileName)) {
				t.Fatal("CreateIndexFile did not write the index to both locations")
			}

			if err := RestoreFiles(uploadDir, dstDir, keepChunks); err != nil {
				t.Fatalf("RestoreFiles failed: %v", err)
			}

			for _, f := range files {
				restored := filepath.Join(dstDir, f.path)
				got, err := os.ReadFile(restored)
				if err != nil {
					t.Fatalf("Failed to read restored file: %v", err)
				}
				if !bytes.Equal(got, want[f.path]) {
					t.Errorf("Restored %s has %d bytes that differ from the %d byte source", f.path, len(got), len(want[f.path]))
				}
				info, err := os.Stat(restored)
				if err != nil {
					t.Fatalf("Failed to stat restored file: %v", err)
				}
				if info.Mode().Perm() != f.mode {
					t.Errorf("Restored %s mode = %#o, want %#o", f.path, info.Mode().Perm(), f.mode)
				}
				if !info.ModTime().Equal(f.modTime) {
					t.Errorf("Restored %s mtime = %v, want %v", f.path, info.ModTime(), f.modTime)
				}
			}
			if got := exists(t, chunksDir); got != keepChunks {
				t.Errorf("Chunks dir exists = %v after restore, want %v", got, keepChunks)
			}
			if got := exists(t, indexPath); got != keepChunks {
				t.Errorf("Index file exists = %v after restore, want %v", got, keepChunks)
			}
		})
	}
}

// TestRestoreFiles_LegacyIndexWithoutModTime restores index entries written
// before mod_time and mode were recorded. Nothing is applied to these files
// afterwards, so a single-chunk file is still linked to its chunk.
func TestRestoreFiles_LegacyIndexWithoutModTime(t *testing.T) {
	srcDir := t.TempDir()
	dstDir := t.TempDir()
	chunksDir := filepath.Join(srcDir, ChunksDirName)
	single := writeChunk(t, chunksDir, "single chunk")
	first := writeChunk(t, chunksDir, "first ")
	second := writeChunk(t, chunksDir, "second")
	index := []ChunksIndex{
		{Path: "single", Chunks: []chunker.ChunkInfo{{SHA256: single, Offset: 0}}},
		{Path: filepath.Join("sub", "multi"), Chunks: []chunker.ChunkInfo{{SHA256: first, Offset: 0}, {SHA256: second, Offset: 6}}},
	}
	if err := CreateIndexFile(srcDir, index); err != nil {
		t.Fatalf("CreateIndexFile failed: %v", err)
	}

	if err := RestoreFiles(srcDir, dstDir, true /* keepChunks */); err != nil {
		t.Fatalf("RestoreFiles failed: %v", err)
	}

	for path, want := range map[string]string{"single": "single chunk", filepath.Join("sub", "multi"): "first second"} {
		got, err := os.ReadFile(filepath.Join(dstDir, path))
		if err != nil {
			t.Fatalf("Failed to read restored file: %v", err)
		}
		if string(got) != want {
			t.Errorf("Restored %s = %q, want %q", path, got, want)
		}
	}
	restored, err := os.Stat(filepath.Join(dstDir, "single"))
	if err != nil {
		t.Fatalf("Failed to stat restored file: %v", err)
	}
	chunk, err := os.Stat(filepath.Join(chunksDir, single))
	if err != nil {
		t.Fatalf("Failed to stat chunk: %v", err)
	}
	if !os.SameFile(restored, chunk) {
		t.Error("Restored single-chunk file is not a link to its chunk, want a hard link")
	}
}

func TestRestoreFiles_NoIndex(t *testing.T) {
	if err := RestoreFiles(t.TempDir(), t.TempDir(), false); err != nil {
		t.Errorf("RestoreFiles without an index = %v, want nil", err)
	}
}

func TestRestoreFiles_UnreadableIndex(t *testing.T) {
	srcDir := t.TempDir()
	if err := os.Mkdir(filepath.Join(srcDir, ChunksIndexFileName), 0755); err != nil {
		t.Fatalf("Failed to create index dir: %v", err)
	}
	if err := RestoreFiles(srcDir, t.TempDir(), false); err == nil {
		t.Error("RestoreFiles with an unreadable index succeeded, want an error")
	}
}

func TestRestoreFiles_MalformedIndex(t *testing.T) {
	tests := []struct {
		name    string
		content string
	}{
		{"empty", ""},
		{"short", "{not json"},
		{"long", "[" + strings.Repeat("x", 3*snippetSize)},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			srcDir := t.TempDir()
			if err := os.WriteFile(filepath.Join(srcDir, ChunksIndexFileName), []byte(tc.content), 0644); err != nil {
				t.Fatalf("Failed to write index: %v", err)
			}
			if err := RestoreFiles(srcDir, t.TempDir(), false); err == nil {
				t.Error("RestoreFiles with a malformed index succeeded, want an error")
			}
		})
	}
}

// writeOneFileIndex writes an index for a single executable file made of one
// chunk, with a mode and mtime, in srcDir. Its chunk is not executable, so
// restoring it with either RestoreFiles or RestoreFilesTo takes a chmod.
func writeOneFileIndex(t *testing.T, srcDir string) {
	t.Helper()
	sha := writeChunk(t, filepath.Join(srcDir, ChunksDirName), "content")
	index := []ChunksIndex{{
		Path:    "restored",
		ModTime: time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC),
		Mode:    0755,
		Chunks:  []chunker.ChunkInfo{{SHA256: sha, Offset: 0}},
	}}
	if err := CreateIndexFile(srcDir, index); err != nil {
		t.Fatalf("CreateIndexFile failed: %v", err)
	}
}

// TestRestoreFiles_MissingChunk checks that a failed restore returns an error
// and keeps the chunks and index, rather than deleting them.
func TestRestoreFiles_MissingChunk(t *testing.T) {
	for _, legacy := range []bool{false, true} {
		t.Run(fmt.Sprintf("legacy=%v", legacy), func(t *testing.T) {
			srcDir := t.TempDir()
			chunksDir := filepath.Join(srcDir, ChunksDirName)
			if err := os.Mkdir(chunksDir, 0755); err != nil {
				t.Fatalf("Failed to create chunks dir: %v", err)
			}
			entry := ChunksIndex{
				Path:   "restored",
				Mode:   0644,
				Chunks: []chunker.ChunkInfo{{SHA256: strings.Repeat("0", 64), Offset: 0}},
			}
			if !legacy {
				entry.ModTime = time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC)
			}
			if err := CreateIndexFile(srcDir, []ChunksIndex{entry}); err != nil {
				t.Fatalf("CreateIndexFile failed: %v", err)
			}

			if err := RestoreFiles(srcDir, t.TempDir(), false); err == nil {
				t.Error("RestoreFiles with a missing chunk succeeded, want an error")
			}
			if !exists(t, chunksDir) || !exists(t, filepath.Join(srcDir, ChunksIndexFileName)) {
				t.Error("RestoreFiles deleted the chunks or index after failing")
			}
		})
	}
}

func TestRestoreFiles_MetadataErrors(t *testing.T) {
	errInjected := errors.New("injected")
	tests := []struct {
		name   string
		inject func()
	}{
		{"chtimes", func() {
			chtimes = func(string, time.Time, time.Time) error { return errInjected }
		}},
		{"chmod", func() {
			chmod = func(string, os.FileMode) error { return errInjected }
		}},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			origChtimes, origChmod := chtimes, chmod
			t.Cleanup(func() { chtimes, chmod = origChtimes, origChmod })
			tc.inject()

			srcDir := t.TempDir()
			writeOneFileIndex(t, srcDir)
			if err := RestoreFiles(srcDir, t.TempDir(), false); !errors.Is(err, errInjected) {
				t.Errorf("RestoreFiles = %v, want an error wrapping %v", err, errInjected)
			}
		})
	}
}

func TestChunkFile_MissingSource(t *testing.T) {
	tempDir := t.TempDir()
	if _, err := ChunkFile(filepath.Join(tempDir, "missing"), "missing", tempDir, 1); err == nil {
		t.Error("ChunkFile of a missing file succeeded, want an error")
	}
}

func TestCreateIndexFile_MissingDir(t *testing.T) {
	if err := CreateIndexFile(filepath.Join(t.TempDir(), "missing"), nil); err == nil {
		t.Error("CreateIndexFile into a missing dir succeeded, want an error")
	}
}

// TestCreateIndexFile_NoChunksDir checks that failing to write the backup
// copy of the index in the chunks dir does not fail the upload, and that the
// resulting empty index restores zero files.
func TestCreateIndexFile_NoChunksDir(t *testing.T) {
	dir := t.TempDir()
	if err := CreateIndexFile(dir, nil); err != nil {
		t.Fatalf("CreateIndexFile without a chunks dir = %v, want nil", err)
	}
	if !exists(t, filepath.Join(dir, ChunksIndexFileName)) {
		t.Error("CreateIndexFile did not write the index")
	}
	restored, err := RestoreFilesTo(dir, t.TempDir(), tmpNameFor("run1"), canonicalMode, false)
	if err != nil || len(restored) != 0 {
		t.Errorf("RestoreFilesTo on empty index = %v, %v, want [], nil", restored, err)
	}
}

func TestDeleteChunkFilesAndIndex(t *testing.T) {
	t.Run("present", func(t *testing.T) {
		dir := t.TempDir()
		writeOneFileIndex(t, dir)
		if err := DeleteChunkFilesAndIndex(dir); err != nil {
			t.Fatalf("DeleteChunkFilesAndIndex failed: %v", err)
		}
		if exists(t, filepath.Join(dir, ChunksDirName)) || exists(t, filepath.Join(dir, ChunksIndexFileName)) {
			t.Error("DeleteChunkFilesAndIndex left the chunks or index behind")
		}
	})

	t.Run("absent", func(t *testing.T) {
		if err := DeleteChunkFilesAndIndex(t.TempDir()); err != nil {
			t.Errorf("DeleteChunkFilesAndIndex with nothing to delete = %v, want nil", err)
		}
	})

	t.Run("index is a non-empty dir", func(t *testing.T) {
		dir := t.TempDir()
		indexPath := filepath.Join(dir, ChunksIndexFileName)
		if err := os.MkdirAll(filepath.Join(indexPath, "child"), 0755); err != nil {
			t.Fatalf("Failed to create index dir: %v", err)
		}
		if err := DeleteChunkFilesAndIndex(dir); err == nil {
			t.Error("DeleteChunkFilesAndIndex succeeded, want an error")
		}
	})

	t.Run("chunks dir is read-only", func(t *testing.T) {
		if os.Geteuid() == 0 {
			t.Skip("Directory permissions are not enforced for root")
		}
		dir := t.TempDir()
		chunksDir := filepath.Join(dir, ChunksDirName)
		writeChunk(t, chunksDir, "content")
		if err := os.Chmod(chunksDir, 0555); err != nil {
			t.Fatalf("Failed to make chunks dir read-only: %v", err)
		}
		t.Cleanup(func() { os.Chmod(chunksDir, 0755) })
		if err := DeleteChunkFilesAndIndex(dir); err == nil {
			t.Error("DeleteChunkFilesAndIndex succeeded, want an error")
		}
	})
}

// tmpNameFor returns a tmpName function for RestoreFilesTo that names a
// file's temporary sibling the way casdownloader is meant to.
func tmpNameFor(runID string) func(string) string {
	return func(path string) string {
		return filepath.Join(filepath.Dir(path), ".tmp."+runID+"."+filepath.Base(path))
	}
}

// canonicalMode is a mode function for RestoreFilesTo that maps modes the way
// casdownloader does, by the owner executable bit.
func canonicalMode(m os.FileMode) os.FileMode {
	if m&0o100 != 0 {
		return 0755
	}
	return 0644
}

// TestRestoreFilesTo_RestoresToTmpNames checks that RestoreFilesTo restores
// each file, with the mode given by the mode function but not the mtime in
// the index, under its temporary name, leaves the existing file at the final
// path and the chunk data alone, and returns the pairs to commit.
func TestRestoreFilesTo_RestoresToTmpNames(t *testing.T) {
	srcDir := t.TempDir()
	dstDir := t.TempDir()
	chunksDir := filepath.Join(srcDir, ChunksDirName)
	single := writeChunk(t, chunksDir, "single chunk")
	first := writeChunk(t, chunksDir, "first ")
	second := writeChunk(t, chunksDir, "second")
	legacy := writeChunk(t, chunksDir, "legacy")
	modTime := time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC)
	index := []ChunksIndex{
		{Path: "single", ModTime: modTime, Mode: 0755, Chunks: []chunker.ChunkInfo{{SHA256: single, Offset: 0}}},
		{Path: filepath.Join("sub", "multi"), ModTime: modTime, Mode: 0444, Chunks: []chunker.ChunkInfo{{SHA256: first, Offset: 0}, {SHA256: second, Offset: 6}}},
		{Path: "legacy", Chunks: []chunker.ChunkInfo{{SHA256: legacy, Offset: 0}}},
	}
	if err := CreateIndexFile(srcDir, index); err != nil {
		t.Fatalf("CreateIndexFile failed: %v", err)
	}
	const oldContent = "existing content"
	existing := filepath.Join(dstDir, "single")
	if err := os.WriteFile(existing, []byte(oldContent), 0644); err != nil {
		t.Fatalf("Failed to write existing file: %v", err)
	}

	tmpName := tmpNameFor("run1")
	restored, err := RestoreFilesTo(srcDir, dstDir, tmpName, canonicalMode, false)
	if err != nil {
		t.Fatalf("RestoreFilesTo failed: %v", err)
	}

	want := []struct {
		path    string
		content string
		mode    os.FileMode
	}{
		{"single", "single chunk", 0755},
		{filepath.Join("sub", "multi"), "first second", 0644},
		{"legacy", "legacy", 0644},
	}
	if len(restored) != len(want) {
		t.Fatalf("RestoreFilesTo returned %d files, want %d", len(restored), len(want))
	}
	for i, w := range want {
		finalPath := filepath.Join(dstDir, w.path)
		if got := restored[i]; got.Path != finalPath || got.TmpPath != tmpName(finalPath) {
			t.Errorf("RestoreFilesTo()[%d] = %+v, want {TmpPath: %s, Path: %s}", i, got, tmpName(finalPath), finalPath)
		}
		got, err := os.ReadFile(tmpName(finalPath))
		if err != nil {
			t.Fatalf("Failed to read restored file: %v", err)
		}
		if string(got) != w.content {
			t.Errorf("Restored %s = %q, want %q", w.path, got, w.content)
		}
		info, err := os.Stat(tmpName(finalPath))
		if err != nil {
			t.Fatalf("Failed to stat restored file: %v", err)
		}
		if info.Mode().Perm() != w.mode {
			t.Errorf("Restored %s mode = %#o, want %#o", w.path, info.Mode().Perm(), w.mode)
		}
		if info.ModTime().Equal(modTime) {
			t.Errorf("Restored %s mtime = %v, the index's, want it not restored", w.path, info.ModTime())
		}
	}

	if got, err := os.ReadFile(existing); err != nil || string(got) != oldContent {
		t.Errorf("Existing file = %q, %v after RestoreFilesTo, want it unchanged as %q", got, err, oldContent)
	}
	for _, path := range []string{filepath.Join("sub", "multi"), "legacy"} {
		if exists(t, filepath.Join(dstDir, path)) {
			t.Errorf("RestoreFilesTo created %s at its final path, want only its temporary name", path)
		}
	}
	if !exists(t, chunksDir) || !exists(t, filepath.Join(srcDir, ChunksIndexFileName)) {
		t.Error("RestoreFilesTo deleted the chunks or index, want them left for the caller")
	}
}

func TestRestoreFilesTo_NoIndex(t *testing.T) {
	restored, err := RestoreFilesTo(t.TempDir(), t.TempDir(), tmpNameFor("run1"), canonicalMode, false)
	if err != nil || restored != nil {
		t.Errorf("RestoreFilesTo without an index = %v, %v, want nil, nil", restored, err)
	}
}

func TestRestoreFilesTo_NilMode(t *testing.T) {
	srcDir := t.TempDir()
	dstDir := t.TempDir()
	writeOneFileIndex(t, srcDir)
	if _, err := RestoreFilesTo(srcDir, dstDir, tmpNameFor("run1"), nil, false); err == nil {
		t.Error("RestoreFilesTo with a nil mode function succeeded, want an error")
	}
	if got := listFiles(t, dstDir); len(got) != 0 {
		t.Errorf("RestoreFilesTo with a nil mode function wrote %v, want nothing", got)
	}
}

// TestRestoreFilesTo_SingleChunkLinks checks when RestoreFilesTo links a file
// to its chunk rather than copying it, with the chunk hard linked into a
// cache as casdownloader's are: only a single-chunk file, without verify, and
// whose chunk has the owner executable bit of the file's mode. A linked file
// has the chunk's permission bits; a copy has the mode function's. Neither
// gets the index's mtime, and the cached blob's mode and mtime are left
// alone either way.
func TestRestoreFilesTo_SingleChunkLinks(t *testing.T) {
	tests := []struct {
		name      string
		chunkMode os.FileMode
		indexMode os.FileMode
		multi     bool
		verify    bool
		wantLink  bool
		wantMode  os.FileMode
	}{
		{name: "regular", chunkMode: 0644, indexMode: 0644, wantLink: true, wantMode: 0644},
		{name: "executable", chunkMode: 0755, indexMode: 0755, wantLink: true, wantMode: 0755},
		{name: "read-only index mode", chunkMode: 0644, indexMode: 0444, wantLink: true, wantMode: 0644},
		{name: "drifted chunk mode", chunkMode: 0640, indexMode: 0644, wantLink: true, wantMode: 0640},
		{name: "executable from regular chunk", chunkMode: 0644, indexMode: 0755, wantMode: 0755},
		{name: "regular from executable chunk", chunkMode: 0755, indexMode: 0644, wantMode: 0644},
		{name: "verify", chunkMode: 0644, indexMode: 0644, verify: true, wantMode: 0644},
		{name: "multi-chunk", chunkMode: 0644, indexMode: 0755, multi: true, wantMode: 0755},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			srcDir := t.TempDir()
			dstDir := t.TempDir()
			cacheDir := t.TempDir()
			chunksDir := filepath.Join(srcDir, ChunksDirName)
			parts := []string{"single chunk"}
			if tc.multi {
				parts = []string{"first ", "second"}
			}
			var chunks []chunker.ChunkInfo
			var content strings.Builder
			for _, part := range parts {
				sha := writeChunk(t, chunksDir, part)
				chunkPath := filepath.Join(chunksDir, sha)
				if err := os.Chmod(chunkPath, tc.chunkMode); err != nil {
					t.Fatalf("Failed to chmod chunk: %v", err)
				}
				if err := os.Link(chunkPath, filepath.Join(cacheDir, sha)); err != nil {
					t.Fatalf("Failed to link chunk into cache: %v", err)
				}
				chunks = append(chunks, chunker.ChunkInfo{SHA256: sha, Offset: int64(content.Len())})
				content.WriteString(part)
			}
			// Backdate the cached blob, so that a restore that set its mtime,
			// to the index's or to now, would show.
			blobPath := filepath.Join(cacheDir, chunks[0].SHA256)
			blobTime := time.Date(2021, 6, 7, 8, 9, 10, 0, time.UTC)
			if err := os.Chtimes(blobPath, blobTime, blobTime); err != nil {
				t.Fatalf("Failed to set blob times: %v", err)
			}
			modTime := time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC)
			index := []ChunksIndex{{Path: filepath.Join("a", "f"), ModTime: modTime, Mode: tc.indexMode, Chunks: chunks}}
			if err := CreateIndexFile(srcDir, index); err != nil {
				t.Fatalf("CreateIndexFile failed: %v", err)
			}

			tmpName := tmpNameFor("run1")
			restored, err := RestoreFilesTo(srcDir, dstDir, tmpName, canonicalMode, tc.verify)
			if err != nil {
				t.Fatalf("RestoreFilesTo failed: %v", err)
			}
			if len(restored) != 1 {
				t.Fatalf("RestoreFilesTo returned %v, want one file", restored)
			}
			if got, err := os.ReadFile(restored[0].TmpPath); err != nil || string(got) != content.String() {
				t.Errorf("Restored content = %q, %v, want %q", got, err, content.String())
			}
			info, err := os.Stat(restored[0].TmpPath)
			if err != nil {
				t.Fatalf("Failed to stat restored file: %v", err)
			}
			blob, err := os.Stat(blobPath)
			if err != nil {
				t.Fatalf("Failed to stat blob: %v", err)
			}
			if got := os.SameFile(info, blob); got != tc.wantLink {
				t.Errorf("Restored file is a link to its chunk = %v, want %v", got, tc.wantLink)
			}
			if got := info.Mode().Perm(); got != tc.wantMode {
				t.Errorf("Restored mode = %#o, want %#o", got, tc.wantMode)
			}
			if info.ModTime().Equal(modTime) {
				t.Errorf("Restored mtime = %v, the index's, want it not restored", info.ModTime())
			}
			if got := blob.Mode().Perm(); got != tc.chunkMode {
				t.Errorf("Cached blob mode = %#o after restore, want it unchanged as %#o", got, tc.chunkMode)
			}
			if !blob.ModTime().Equal(blobTime) {
				t.Errorf("Cached blob mtime = %v after restore, want it unchanged as %v", blob.ModTime(), blobTime)
			}
		})
	}
}

func TestRestoreFilesTo_MalformedIndex(t *testing.T) {
	srcDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(srcDir, ChunksIndexFileName), []byte("{not json"), 0644); err != nil {
		t.Fatalf("Failed to write index: %v", err)
	}
	if _, err := RestoreFilesTo(srcDir, t.TempDir(), tmpNameFor("run1"), canonicalMode, false); err == nil {
		t.Error("RestoreFilesTo with a malformed index succeeded, want an error")
	}
}

// listFiles returns the paths of the files under dir, relative to dir.
func listFiles(t *testing.T, dir string) []string {
	t.Helper()
	var files []string
	err := filepath.WalkDir(dir, func(path string, d os.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if !d.IsDir() {
			rel, err := filepath.Rel(dir, path)
			if err != nil {
				return err
			}
			files = append(files, rel)
		}
		return nil
	})
	if err != nil {
		t.Fatalf("Failed to walk %s: %v", dir, err)
	}
	return files
}

// TestRestore_WhereFilesAreWritten pauses a restore part way through a
// multi-chunk file, by making its second chunk a FIFO, and checks where the
// file is being written. RestoreFiles writes to a temporary sibling, so the
// final path never holds a partial file. RestoreFilesTo writes straight to
// the private path tmpName returns, with no other temporary file.
func TestRestore_WhereFilesAreWritten(t *testing.T) {
	const first, second = "first ", "second"
	tests := []struct {
		name    string
		restore func(srcDir, dstDir string) error
		// wantPrefix starts the name of the only file in dstDir while the
		// restore is paused.
		wantPrefix string
	}{
		{
			name:       "RestoreFiles",
			restore:    func(srcDir, dstDir string) error { return RestoreFiles(srcDir, dstDir, true) },
			wantPrefix: ".f.restore.",
		},
		{
			name: "RestoreFilesTo",
			restore: func(srcDir, dstDir string) error {
				_, err := RestoreFilesTo(srcDir, dstDir, tmpNameFor("run1"), canonicalMode, false)
				return err
			},
			wantPrefix: ".tmp.run1.f",
		},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			srcDir := t.TempDir()
			dstDir := t.TempDir()
			chunksDir := filepath.Join(srcDir, ChunksDirName)
			firstSHA := writeChunk(t, chunksDir, first)
			secondSHA := writeChunk(t, chunksDir, second)
			fifo := filepath.Join(chunksDir, secondSHA)
			if err := os.Remove(fifo); err != nil {
				t.Fatalf("Failed to remove chunk: %v", err)
			}
			if err := syscall.Mkfifo(fifo, 0644); err != nil {
				t.Fatalf("Failed to make FIFO: %v", err)
			}
			index := []ChunksIndex{{
				Path:    "f",
				ModTime: time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC),
				Mode:    0644,
				Chunks:  []chunker.ChunkInfo{{SHA256: firstSHA, Offset: 0}, {SHA256: secondSHA, Offset: int64(len(first))}},
			}}
			if err := CreateIndexFile(srcDir, index); err != nil {
				t.Fatalf("CreateIndexFile failed: %v", err)
			}

			done := make(chan error, 1)
			go func() { done <- tc.restore(srcDir, dstDir) }()

			// Opening the FIFO for writing succeeds once the restore has
			// opened it for reading, after it has written the first chunk.
			var w *os.File
			for deadline := time.Now().Add(time.Minute); w == nil; {
				f, err := os.OpenFile(fifo, os.O_WRONLY|syscall.O_NONBLOCK, 0)
				switch {
				case err == nil:
					w = f
				case !errors.Is(err, syscall.ENXIO):
					t.Fatalf("Failed to open FIFO for writing: %v", err)
				case time.Now().After(deadline):
					t.Fatal("The restore did not open the FIFO chunk")
				}
				select {
				case err := <-done:
					t.Fatalf("The restore returned %v before reading the FIFO chunk", err)
				case <-time.After(time.Millisecond):
				}
			}
			t.Cleanup(func() { w.Close() })

			if got := listFiles(t, dstDir); len(got) != 1 || !strings.HasPrefix(got[0], tc.wantPrefix) {
				t.Errorf("Files in dstDir during the restore = %v, want only one named %s...", got, tc.wantPrefix)
			}

			if _, err := w.WriteString(second); err != nil {
				t.Fatalf("Failed to write FIFO: %v", err)
			}
			if err := w.Close(); err != nil {
				t.Fatalf("Failed to close FIFO: %v", err)
			}
			if err := <-done; err != nil {
				t.Fatalf("%s failed: %v", tc.name, err)
			}
		})
	}
}

// TestRestoreFilesTo_SymlinkedChunkIsNotLinked restores a single-chunk file
// whose chunk file is a symlink. link(2) would link the symlink itself, which
// would make the restored file a symlink; it must be restored as a regular
// file instead.
func TestRestoreFilesTo_SymlinkedChunkIsNotLinked(t *testing.T) {
	srcDir := t.TempDir()
	dstDir := t.TempDir()
	chunksDir := filepath.Join(srcDir, ChunksDirName)
	const content = "single chunk"
	sha := writeChunk(t, chunksDir, content)
	chunkPath := filepath.Join(chunksDir, sha)
	target := filepath.Join(t.TempDir(), "target")
	if err := os.Rename(chunkPath, target); err != nil {
		t.Fatalf("Failed to move chunk: %v", err)
	}
	if err := os.Symlink(target, chunkPath); err != nil {
		t.Fatalf("Failed to symlink chunk: %v", err)
	}
	index := []ChunksIndex{{Path: "f", ModTime: time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC), Mode: 0644, Chunks: []chunker.ChunkInfo{{SHA256: sha, Offset: 0}}}}
	if err := CreateIndexFile(srcDir, index); err != nil {
		t.Fatalf("CreateIndexFile failed: %v", err)
	}

	restored, err := RestoreFilesTo(srcDir, dstDir, tmpNameFor("run1"), canonicalMode, false)
	if err != nil {
		t.Fatalf("RestoreFilesTo failed: %v", err)
	}
	if len(restored) != 1 {
		t.Fatalf("RestoreFilesTo returned %v, want one file", restored)
	}
	info, err := os.Lstat(restored[0].TmpPath)
	if err != nil {
		t.Fatalf("Failed to lstat restored file: %v", err)
	}
	if !info.Mode().IsRegular() {
		t.Errorf("Restored file mode = %v, want a regular file", info.Mode())
	}
	if got, err := os.ReadFile(restored[0].TmpPath); err != nil || string(got) != content {
		t.Errorf("Restored content = %q, %v, want %q", got, err, content)
	}
}

// TestRestoreFilesTo_FailureRemovesRestoredFiles fails a restore part way
// and checks that the files already restored under temporary names, linked
// or copied, are removed, and that the existing file at a final path is
// untouched.
func TestRestoreFilesTo_FailureRemovesRestoredFiles(t *testing.T) {
	errInjected := errors.New("injected")
	tests := []struct {
		name string
		// missingChunk makes the last entry name a chunk that doesn't exist.
		missingChunk bool
		inject       func()
	}{
		{name: "missing chunk", missingChunk: true},
		{name: "chmod", inject: func() {
			chmod = func(path string, mode os.FileMode) error {
				if filepath.Base(path) == ".tmp.run1.last" {
					return errInjected
				}
				return os.Chmod(path, mode)
			}
		}},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			origChmod := chmod
			t.Cleanup(func() { chmod = origChmod })
			if tc.inject != nil {
				tc.inject()
			}

			srcDir := t.TempDir()
			dstDir := t.TempDir()
			chunksDir := filepath.Join(srcDir, ChunksDirName)
			a := writeChunk(t, chunksDir, "a")
			b := writeChunk(t, chunksDir, "b")
			last := writeChunk(t, chunksDir, "last")
			if tc.missingChunk {
				last = strings.Repeat("0", 64)
			}
			modTime := time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC)
			index := []ChunksIndex{
				{Path: "legacy", Chunks: []chunker.ChunkInfo{{SHA256: a, Offset: 0}}},
				{Path: filepath.Join("sub", "b"), ModTime: modTime, Mode: 0644, Chunks: []chunker.ChunkInfo{{SHA256: b, Offset: 0}}},
				// Executable, so that its chunk is copied and chmod'ed.
				{Path: "last", ModTime: modTime, Mode: 0755, Chunks: []chunker.ChunkInfo{{SHA256: last, Offset: 0}}},
			}
			if err := CreateIndexFile(srcDir, index); err != nil {
				t.Fatalf("CreateIndexFile failed: %v", err)
			}
			const oldContent = "existing content"
			if err := os.WriteFile(filepath.Join(dstDir, "last"), []byte(oldContent), 0644); err != nil {
				t.Fatalf("Failed to write existing file: %v", err)
			}

			restored, err := RestoreFilesTo(srcDir, dstDir, tmpNameFor("run1"), canonicalMode, false)
			if err == nil {
				t.Fatal("RestoreFilesTo succeeded, want an error")
			}
			if tc.inject != nil && !errors.Is(err, errInjected) {
				t.Errorf("RestoreFilesTo = %v, want an error wrapping %v", err, errInjected)
			}
			if restored != nil {
				t.Errorf("RestoreFilesTo returned %v with an error, want nil", restored)
			}
			if got := listFiles(t, dstDir); len(got) != 1 || got[0] != "last" {
				t.Errorf("Files in dstDir after failed restore = %v, want only the existing file", got)
			}
			if got, err := os.ReadFile(filepath.Join(dstDir, "last")); err != nil || string(got) != oldContent {
				t.Errorf("Existing file = %q, %v after failed restore, want it unchanged as %q", got, err, oldContent)
			}
		})
	}
}

// TestRestoreFilesTo_CleanupFailure checks that a temporary file that can't
// be removed after a failed restore doesn't mask the restore's error.
func TestRestoreFilesTo_CleanupFailure(t *testing.T) {
	if os.Geteuid() == 0 {
		t.Skip("Directory permissions are not enforced for root")
	}
	errInjected := errors.New("injected")
	// Create the dirs first: cleanups run last-in first-out, so the
	// permissions are restored before TempDir removes the dirs.
	srcDir := t.TempDir()
	dstDir := t.TempDir()
	writeOneFileIndex(t, srcDir)
	t.Cleanup(func() { os.Chmod(dstDir, 0755) })
	origChmod := chmod
	t.Cleanup(func() { chmod = origChmod })
	chmod = func(path string, mode os.FileMode) error {
		// Make the directory read-only so the cleanup can't remove the file.
		if err := os.Chmod(filepath.Dir(path), 0555); err != nil {
			t.Errorf("Failed to make %s read-only: %v", filepath.Dir(path), err)
		}
		return errInjected
	}

	if _, err := RestoreFilesTo(srcDir, dstDir, tmpNameFor("run1"), canonicalMode, false); !errors.Is(err, errInjected) {
		t.Errorf("RestoreFilesTo = %v, want an error wrapping %v", err, errInjected)
	}
}

// TestRestore_RejectsNonLocalPaths checks that an index with a path that
// would land outside dstDir restores nothing, through either entry point.
func TestRestore_RejectsNonLocalPaths(t *testing.T) {
	outsideDir := t.TempDir()
	badPaths := map[string]string{
		"parent":          filepath.Join("..", "escape"),
		"nested parent":   filepath.Join("a", "..", "..", "escape"),
		"absolute":        filepath.Join(outsideDir, "escape"),
		"empty":           "",
		"parent directly": "..",
	}
	restores := map[string]func(srcDir, dstDir string) error{
		"RestoreFiles": func(srcDir, dstDir string) error {
			return RestoreFiles(srcDir, dstDir, false)
		},
		"RestoreFilesTo": func(srcDir, dstDir string) error {
			_, err := RestoreFilesTo(srcDir, dstDir, tmpNameFor("run1"), canonicalMode, false)
			return err
		},
	}
	for restoreName, restore := range restores {
		for pathName, badPath := range badPaths {
			t.Run(restoreName+"/"+pathName, func(t *testing.T) {
				// dstDir is nested so that ".." from it stays in a dir the
				// test owns and can check.
				root := t.TempDir()
				srcDir := filepath.Join(root, "src")
				dstDir := filepath.Join(root, "dst", "out")
				if err := os.MkdirAll(dstDir, 0755); err != nil {
					t.Fatalf("Failed to create dst dir: %v", err)
				}
				sha := writeChunk(t, filepath.Join(srcDir, ChunksDirName), "content")
				modTime := time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC)
				chunks := []chunker.ChunkInfo{{SHA256: sha, Offset: 0}}
				index := []ChunksIndex{
					{Path: "good", ModTime: modTime, Mode: 0644, Chunks: chunks},
					{Path: badPath, ModTime: modTime, Mode: 0644, Chunks: chunks},
				}
				if err := CreateIndexFile(srcDir, index); err != nil {
					t.Fatalf("CreateIndexFile failed: %v", err)
				}

				if err := restore(srcDir, dstDir); err == nil {
					t.Fatalf("Restore with index path %q succeeded, want an error", badPath)
				}

				if got := listFiles(t, filepath.Join(root, "dst")); len(got) != 0 {
					t.Errorf("Restore with a bad index path wrote %v, want nothing", got)
				}
				if got := listFiles(t, outsideDir); len(got) != 0 {
					t.Errorf("Restore with a bad index path wrote %v outside dstDir, want nothing", got)
				}
				if !exists(t, filepath.Join(srcDir, ChunksIndexFileName)) {
					t.Error("Restore deleted the index after rejecting it")
				}
			})
		}
	}
}

// forceRestoreConcurrency makes restoreEntries use n workers for the rest of
// the test, whatever the number of CPUs.
func forceRestoreConcurrency(t *testing.T, n int) {
	t.Helper()
	orig := restoreConcurrency
	restoreConcurrency = func() int { return n }
	t.Cleanup(func() { restoreConcurrency = orig })
}

// TestRestoreFilesTo_ParallelOrderAndCleanup restores a batch of single-chunk
// and multi-chunk entries with several workers, checking that:
//   - tmpName is called sequentially in index order,
//   - the returned Restored slice preserves index order even though
//     multi-chunk entries are scheduled first, and
//   - a failure mid-batch removes every temporary file restored by concurrent
//     workers.
func TestRestoreFilesTo_ParallelOrderAndCleanup(t *testing.T) {
	const numFiles = 64
	modTime := time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC)
	forceRestoreConcurrency(t, 8)

	t.Run("preserves index order", func(t *testing.T) {
		srcDir := t.TempDir()
		dstDir := t.TempDir()
		chunksDir := filepath.Join(srcDir, ChunksDirName)

		var index []ChunksIndex
		var wantContents []string
		for i := range numFiles {
			relPath := filepath.Join(fmt.Sprintf("dir_%d", i%4), fmt.Sprintf("file_%02d.bin", i))
			var chunks []chunker.ChunkInfo
			var content strings.Builder
			// Give later entries more chunks so the worker scheduler reorders
			// them ahead of earlier single-chunk entries.
			numChunks := 1 + (i % 5)
			for c := range numChunks {
				part := fmt.Sprintf("file-%d-chunk-%d;", i, c)
				sha := writeChunk(t, chunksDir, part)
				chunks = append(chunks, chunker.ChunkInfo{SHA256: sha, Offset: int64(content.Len())})
				content.WriteString(part)
			}
			index = append(index, ChunksIndex{
				Path:    relPath,
				ModTime: modTime,
				Mode:    0644,
				Chunks:  chunks,
			})
			wantContents = append(wantContents, content.String())
		}
		if err := CreateIndexFile(srcDir, index); err != nil {
			t.Fatalf("CreateIndexFile failed: %v", err)
		}

		// Mutate an unsynchronized slice inside tmpName to verify that
		// RestoreFilesTo invokes tmpName sequentially on the caller goroutine
		// (checked under -race / gotsan).
		var callbackPaths []string
		baseTmp := tmpNameFor("run1")
		tmpName := func(path string) string {
			callbackPaths = append(callbackPaths, path)
			return baseTmp(path)
		}

		restored, err := RestoreFilesTo(srcDir, dstDir, tmpName, canonicalMode, false)
		if err != nil {
			t.Fatalf("RestoreFilesTo failed: %v", err)
		}
		if len(callbackPaths) != numFiles {
			t.Fatalf("tmpName called %d times, want %d", len(callbackPaths), numFiles)
		}
		if len(restored) != numFiles {
			t.Fatalf("RestoreFilesTo returned %d entries, want %d", len(restored), numFiles)
		}
		for i, entry := range index {
			wantFinal := filepath.Join(dstDir, entry.Path)
			wantTmp := baseTmp(wantFinal)
			if callbackPaths[i] != wantFinal {
				t.Errorf("callbackPaths[%d] = %q, want %q", i, callbackPaths[i], wantFinal)
			}
			if restored[i].Path != wantFinal || restored[i].TmpPath != wantTmp {
				t.Errorf("restored[%d] = %+v, want {TmpPath: %q, Path: %q}", i, restored[i], wantTmp, wantFinal)
			}
			got, err := os.ReadFile(wantTmp)
			if err != nil {
				t.Fatalf("Failed to read restored[%d] (%s): %v", i, wantTmp, err)
			}
			if string(got) != wantContents[i] {
				t.Errorf("restored[%d] content = %q, want %q", i, got, wantContents[i])
			}
		}
	})

	t.Run("cleans up all concurrent workers on failure", func(t *testing.T) {
		srcDir := t.TempDir()
		dstDir := t.TempDir()
		chunksDir := filepath.Join(srcDir, ChunksDirName)

		var index []ChunksIndex
		for i := range numFiles {
			part := fmt.Sprintf("content-%d", i)
			sha := writeChunk(t, chunksDir, part)
			if i == numFiles/2 {
				sha = strings.Repeat("0", 64) // missing chunk
			}
			index = append(index, ChunksIndex{
				Path:    filepath.Join(fmt.Sprintf("dir_%d", i%4), fmt.Sprintf("file_%02d.bin", i)),
				ModTime: modTime,
				Mode:    0644,
				Chunks:  []chunker.ChunkInfo{{SHA256: sha, Offset: 0}},
			})
		}
		if err := CreateIndexFile(srcDir, index); err != nil {
			t.Fatalf("CreateIndexFile failed: %v", err)
		}

		restored, err := RestoreFilesTo(srcDir, dstDir, tmpNameFor("run1"), canonicalMode, false)
		if err == nil {
			t.Fatal("RestoreFilesTo succeeded with a missing chunk, want an error")
		}
		if restored != nil {
			t.Errorf("RestoreFilesTo returned %v on error, want nil", restored)
		}
		if got := listFiles(t, dstDir); len(got) != 0 {
			t.Errorf("Files left in dstDir after failed parallel restore = %v, want none", got)
		}
	})
}

// TestRestore_DuplicatePathsRestoreLastEntry restores an index with several
// entries for the same path using several workers. Only the last entry for
// each path is restored, as when entries were restored one at a time, and
// RestoreFilesTo returns it once.
func TestRestore_DuplicatePathsRestoreLastEntry(t *testing.T) {
	forceRestoreConcurrency(t, 8)
	modTime := time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC)
	newIndex := func(t *testing.T, srcDir string) {
		t.Helper()
		chunksDir := filepath.Join(srcDir, ChunksDirName)
		entry := func(path, content string) ChunksIndex {
			return ChunksIndex{
				Path:    path,
				ModTime: modTime,
				Mode:    0644,
				Chunks:  []chunker.ChunkInfo{{SHA256: writeChunk(t, chunksDir, content), Offset: 0}},
			}
		}
		index := []ChunksIndex{
			entry("dup.bin", "first"),
			entry("other.bin", "other"),
			entry(filepath.Join("d", "..", "dup.bin"), "second"),
			entry("dup.bin", "last"),
		}
		if err := CreateIndexFile(srcDir, index); err != nil {
			t.Fatalf("CreateIndexFile failed: %v", err)
		}
	}
	wantContent := map[string]string{"dup.bin": "last", "other.bin": "other"}

	t.Run("RestoreFiles", func(t *testing.T) {
		srcDir := t.TempDir()
		dstDir := t.TempDir()
		newIndex(t, srcDir)
		if err := RestoreFiles(srcDir, dstDir, true); err != nil {
			t.Fatalf("RestoreFiles failed: %v", err)
		}
		for name, want := range wantContent {
			got, err := os.ReadFile(filepath.Join(dstDir, name))
			if err != nil {
				t.Fatalf("Failed to read %s: %v", name, err)
			}
			if string(got) != want {
				t.Errorf("%s content = %q, want %q", name, got, want)
			}
		}
	})

	t.Run("RestoreFilesTo", func(t *testing.T) {
		srcDir := t.TempDir()
		dstDir := t.TempDir()
		newIndex(t, srcDir)
		tmpName := tmpNameFor("run1")
		restored, err := RestoreFilesTo(srcDir, dstDir, tmpName, canonicalMode, false)
		if err != nil {
			t.Fatalf("RestoreFilesTo failed: %v", err)
		}
		var want []Restored
		for _, name := range []string{"other.bin", "dup.bin"} {
			final := filepath.Join(dstDir, name)
			want = append(want, Restored{TmpPath: tmpName(final), Path: final})
		}
		if len(restored) != len(want) {
			t.Fatalf("RestoreFilesTo returned %+v, want %+v", restored, want)
		}
		for i := range want {
			if restored[i] != want[i] {
				t.Errorf("restored[%d] = %+v, want %+v", i, restored[i], want[i])
			}
		}
		for _, r := range restored {
			got, err := os.ReadFile(r.TmpPath)
			if err != nil {
				t.Fatalf("Failed to read %s: %v", r.TmpPath, err)
			}
			if w := wantContent[filepath.Base(r.Path)]; string(got) != w {
				t.Errorf("%s content = %q, want %q", r.TmpPath, got, w)
			}
		}
	})
}

// writeCorruptChunkIndex writes, in srcDir, the chunks and index of two
// files, "good" and "sub/bad", where one of bad's two chunks no longer
// matches its name, as after a bit flip. It returns the corrupt chunk's name
// and the content bad is restored with when chunks are not verified.
func writeCorruptChunkIndex(t *testing.T, srcDir string) (corrupt, badContent string) {
	t.Helper()
	chunksDir := filepath.Join(srcDir, ChunksDirName)
	good := writeChunk(t, chunksDir, "good content")
	first := writeChunk(t, chunksDir, "first 1111 ")
	second := writeChunk(t, chunksDir, "second 1111")
	// Flip one bit in place, as a RAM or page cache error would.
	if err := os.WriteFile(filepath.Join(chunksDir, second), []byte("second 1191"), 0644); err != nil {
		t.Fatalf("Failed to corrupt chunk: %v", err)
	}
	modTime := time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC)
	index := []ChunksIndex{
		{Path: "good", ModTime: modTime, Mode: 0644, Chunks: []chunker.ChunkInfo{{SHA256: good, Offset: 0}}},
		{Path: filepath.Join("sub", "bad"), ModTime: modTime, Mode: 0644, Chunks: []chunker.ChunkInfo{{SHA256: first, Offset: 0}, {SHA256: second, Offset: 11}}},
	}
	if err := CreateIndexFile(srcDir, index); err != nil {
		t.Fatalf("CreateIndexFile failed: %v", err)
	}
	return second, "first 1111 second 1191"
}

// TestRestoreFilesTo_CorruptChunkFails restores, with verify, an index in
// which one chunk is corrupt. RestoreFilesTo must fail with the chunker's
// *ChunkMismatchError, so that casdownloader can find the chunk to evict, and
// must remove every file it restored, the intact one included.
func TestRestoreFilesTo_CorruptChunkFails(t *testing.T) {
	srcDir := t.TempDir()
	dstDir := t.TempDir()
	corrupt, _ := writeCorruptChunkIndex(t, srcDir)

	restored, err := RestoreFilesTo(srcDir, dstDir, tmpNameFor("run1"), canonicalMode, true)
	var mismatch *chunker.ChunkMismatchError
	if !errors.As(err, &mismatch) {
		t.Fatalf("RestoreFilesTo with a corrupt chunk = %v, want a *chunker.ChunkMismatchError", err)
	}
	if want := filepath.Join(srcDir, ChunksDirName, corrupt); mismatch.Path != want || mismatch.Want != corrupt {
		t.Errorf("RestoreFilesTo with a corrupt chunk reported chunk %s (want %s), want chunk %s (want %s)", mismatch.Path, mismatch.Want, want, corrupt)
	}
	if restored != nil {
		t.Errorf("RestoreFilesTo returned %v with an error, want nil", restored)
	}
	if got := listFiles(t, dstDir); len(got) != 0 {
		t.Errorf("Files in dstDir after a restore from a corrupt chunk = %v, want none", got)
	}
}

// TestRestoreFilesTo_UnverifiedRestoresCorruptChunk restores the same index
// without verify. The chunks are copied as they are, so RestoreFilesTo must
// succeed and restore the corrupt bytes, as it did before chunks could be
// verified.
func TestRestoreFilesTo_UnverifiedRestoresCorruptChunk(t *testing.T) {
	srcDir := t.TempDir()
	dstDir := t.TempDir()
	_, badContent := writeCorruptChunkIndex(t, srcDir)
	tmpName := tmpNameFor("run1")

	restored, err := RestoreFilesTo(srcDir, dstDir, tmpName, canonicalMode, false)
	if err != nil {
		t.Fatalf("RestoreFilesTo without verify with a corrupt chunk = %v, want it to copy the chunk unchecked", err)
	}
	if len(restored) != 2 {
		t.Fatalf("RestoreFilesTo without verify with a corrupt chunk restored %v, want both files", restored)
	}
	badPath := tmpName(filepath.Join(dstDir, "sub", "bad"))
	got, err := os.ReadFile(badPath)
	if err != nil {
		t.Fatalf("Failed to read restored file: %v", err)
	}
	if string(got) != badContent {
		t.Errorf("RestoreFilesTo without verify restored %s as %q, want the chunk files' bytes %q", badPath, got, badContent)
	}
}

// TestRestoreFiles_DoesNotVerifyChunks restores the same index with
// RestoreFiles, which casconverter uses and which does not verify chunks: it
// must succeed and restore the chunk files' bytes as they are.
func TestRestoreFiles_DoesNotVerifyChunks(t *testing.T) {
	srcDir := t.TempDir()
	dstDir := t.TempDir()
	_, badContent := writeCorruptChunkIndex(t, srcDir)

	if err := RestoreFiles(srcDir, dstDir, false); err != nil {
		t.Fatalf("RestoreFiles with a corrupt chunk = %v, want it to copy the chunk unchecked", err)
	}
	badPath := filepath.Join(dstDir, "sub", "bad")
	got, err := os.ReadFile(badPath)
	if err != nil {
		t.Fatalf("Failed to read restored file: %v", err)
	}
	if string(got) != badContent {
		t.Errorf("RestoreFiles restored %s as %q, want the chunk files' bytes %q", badPath, got, badContent)
	}
}
