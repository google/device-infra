package download

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"sort"
	"strings"
	"syscall"
	"testing"
	"time"

	"github.com/bazelbuild/remote-apis-sdks/go/pkg/digest"
	"github.com/bazelbuild/remote-apis-sdks/go/pkg/fakes"
	repb "github.com/bazelbuild/remote-apis/build/bazel/remote/execution/v2"
	"github.com/google/device-infra/src/devtools/rbe/common/chunker"
	"github.com/google/device-infra/src/devtools/rbe/common/chunkerutil"
	"google.golang.org/protobuf/proto"
)

// chunkedFile is a file of a chunked artifact, made of chunks in order.
type chunkedFile struct {
	path   string
	chunks [][]byte
}

func chunkSHA(data []byte) string {
	sum := sha256.Sum256(data)
	return hex.EncodeToString(sum[:])
}

// chunkedTree returns the tree, keyed by slash-separated path, that
// casuploader -chunk uploads for files: each distinct chunk under _chunks,
// named by its SHA-256, and the chunks index at indexPath.
func chunkedTree(t *testing.T, indexPath string, files ...chunkedFile) map[string][]byte {
	t.Helper()
	tree := make(map[string][]byte)
	var index []chunkerutil.ChunksIndex
	for _, f := range files {
		entry := chunkerutil.ChunksIndex{
			Path:    f.path,
			ModTime: time.Date(2020, 1, 2, 3, 4, 5, 0, time.UTC),
			Mode:    0o644,
			Chunks:  []chunker.ChunkInfo{},
		}
		var offset int64
		for _, c := range f.chunks {
			sha := chunkSHA(c)
			tree["_chunks/"+sha] = c
			entry.Chunks = append(entry.Chunks, chunker.ChunkInfo{SHA256: sha, Offset: offset})
			offset += int64(len(c))
		}
		index = append(index, entry)
	}
	data, err := json.Marshal(index)
	if err != nil {
		t.Fatal(err)
	}
	tree[indexPath] = data
	return tree
}

const primaryIndex = "_chunks/_chunks_index.json"

// listFiles returns the slash-separated paths of the regular files under dir.
func listFiles(t *testing.T, dir string) []string {
	t.Helper()
	var files []string
	err := filepath.WalkDir(dir, func(path string, d os.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if d.Type().IsRegular() {
			rel, err := filepath.Rel(dir, path)
			if err != nil {
				return err
			}
			files = append(files, filepath.ToSlash(rel))
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	sort.Strings(files)
	return files
}

// cachedChunks returns the SHA-256s of the blobs in c, which a cold download
// pushes everything it fetched into.
func cachedChunks(t *testing.T, c *hardlinkCache) []string {
	t.Helper()
	return listFiles(t, c.dir)
}

func checkContent(t *testing.T, path string, chunks ...[]byte) {
	t.Helper()
	got, err := os.ReadFile(path)
	if err != nil {
		t.Errorf("%v", err)
		return
	}
	if want := bytes.Join(chunks, nil); !bytes.Equal(got, want) {
		t.Errorf("%s is %q, want %q", path, got, want)
	}
}

func sortedSHAs(chunks ...[]byte) []string {
	var shas []string
	for _, c := range chunks {
		shas = append(shas, chunkSHA(c))
	}
	sort.Strings(shas)
	return slices.Compact(shas)
}

// Filters select the files of a chunked artifact, as listed in its chunks
// index, and only the chunks of the files that match are downloaded.
func TestDoDownload_ChunkedFilters(t *testing.T) {
	x1, x2, y, z := []byte("x1"), []byte("x2"), []byte("y"), []byte("z")
	files := []chunkedFile{
		{path: "a/x.img", chunks: [][]byte{x1, x2}},
		{path: "a/y.txt", chunks: [][]byte{y}},
		{path: "b/z.img", chunks: [][]byte{z}},
	}
	for _, tc := range []struct {
		name       string
		include    []string
		exclude    []string
		wantFiles  []string
		wantChunks []string
	}{
		{
			name:       "include",
			include:    []string{`^a/`},
			wantFiles:  []string{"a/x.img", "a/y.txt"},
			wantChunks: sortedSHAs(x1, x2, y),
		},
		{
			name:       "exclude",
			exclude:    []string{`\.img$`},
			wantFiles:  []string{"a/y.txt"},
			wantChunks: sortedSHAs(y),
		},
		{
			name:       "include and exclude",
			include:    []string{`\.img$`},
			exclude:    []string{`^b/`},
			wantFiles:  []string{"a/x.img"},
			wantChunks: sortedSHAs(x1, x2),
		},
		{
			// A filter on the chunk data's paths, which used to be what
			// filters matched, no longer selects anything.
			name:    "chunk data paths",
			include: []string{`^_chunks/`},
		},
	} {
		t.Run(tc.name, func(t *testing.T) {
			c := &hardlinkCache{dir: t.TempDir()}
			job := newCopyFiltersJob(t, c, chunkedTree(t, primaryIndex, files...))
			job.IncludeFilters = tc.include
			job.ExcludeFilters = tc.exclude

			if err := job.DoDownload(context.Background()); err != nil {
				t.Fatalf("DoDownload failed: %v", err)
			}
			if got := listFiles(t, job.Dir); !slices.Equal(got, tc.wantFiles) {
				t.Errorf("Dir holds %q, want %q", got, tc.wantFiles)
			}
			if got := cachedChunks(t, c); !slices.Equal(got, tc.wantChunks) {
				t.Errorf("downloaded chunks %q, want %q", got, tc.wantChunks)
			}
			for _, f := range files {
				if slices.Contains(tc.wantFiles, f.path) {
					checkContent(t, filepath.Join(job.Dir, f.path), f.chunks...)
				}
			}
		})
	}
}

// A chunk shared by a file that matches and one that does not is downloaded
// once, for the file that matches.
func TestDoDownload_ChunkedFilters_SharedChunk(t *testing.T) {
	shared, x, z := []byte("shared"), []byte("x"), []byte("z")
	c := &hardlinkCache{dir: t.TempDir()}
	job := newCopyFiltersJob(t, c, chunkedTree(t, primaryIndex,
		chunkedFile{path: "x.img", chunks: [][]byte{shared, x}},
		chunkedFile{path: "z.img", chunks: [][]byte{shared, z}},
	))
	job.IncludeFilters = []string{`^x\.img$`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got, want := listFiles(t, job.Dir), []string{"x.img"}; !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
	checkContent(t, filepath.Join(job.Dir, "x.img"), shared, x)
	if got, want := cachedChunks(t, c), sortedSHAs(shared, x); !slices.Equal(got, want) {
		t.Errorf("downloaded chunks %q, want %q", got, want)
	}
}

// An empty file has no chunks, but is still restored when it is the only
// file that matches.
func TestDoDownload_ChunkedFilters_OnlyEmptyFiles(t *testing.T) {
	job := newCopyFiltersJob(t, &hardlinkCache{dir: t.TempDir()}, chunkedTree(t, primaryIndex,
		chunkedFile{path: "empty.txt"},
		chunkedFile{path: "x.img", chunks: [][]byte{[]byte("x")}},
	))
	job.IncludeFilters = []string{`\.txt$`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got, want := listFiles(t, job.Dir), []string{"empty.txt"}; !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
	checkContent(t, filepath.Join(job.Dir, "empty.txt"))
}

// The legacy chunks index at the root, which very old builds have instead of
// _chunks/_chunks_index.json, is filtered too, and noted as it is when it is
// moved without filters.
func TestDoDownload_ChunkedFilters_LegacyIndex(t *testing.T) {
	x, z := []byte("x"), []byte("z")
	c := &hardlinkCache{dir: t.TempDir()}
	job := newCopyFiltersJob(t, c, chunkedTree(t, chunkerutil.ChunksIndexFileName,
		chunkedFile{path: "x.img", chunks: [][]byte{x}},
		chunkedFile{path: "z.img", chunks: [][]byte{z}},
	))
	job.ExcludeFilters = []string{`^z`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got, want := listFiles(t, job.Dir), []string{"x.img"}; !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
	if got, want := cachedChunks(t, c), sortedSHAs(x); !slices.Equal(got, want) {
		t.Errorf("downloaded chunks %q, want %q", got, want)
	}
	if !slices.Contains(job.Stats().NoteReasons, NoteLegacyChunksIndexMoved) {
		t.Errorf("did not note %s; notes: %q", NoteLegacyChunksIndexMoved, job.Stats().Notes)
	}
}

// casuploader writes the chunks index both in _chunks and at the root. The
// index in _chunks is used, and neither copy ends up in Dir.
func TestDoDownload_ChunkedFilters_BothIndexes(t *testing.T) {
	x, z := []byte("x"), []byte("z")
	tree := chunkedTree(t, primaryIndex,
		chunkedFile{path: "x.img", chunks: [][]byte{x}},
		chunkedFile{path: "z.img", chunks: [][]byte{z}},
	)
	tree[chunkerutil.ChunksIndexFileName] = tree[primaryIndex]
	c := &hardlinkCache{dir: t.TempDir()}
	job := newCopyFiltersJob(t, c, tree)
	job.IncludeFilters = []string{`^x`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got, want := listFiles(t, job.Dir), []string{"x.img"}; !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
	if got, want := cachedChunks(t, c), sortedSHAs(x); !slices.Equal(got, want) {
		t.Errorf("downloaded chunks %q, want %q", got, want)
	}
	if slices.Contains(job.Stats().NoteReasons, NoteLegacyChunksIndexMoved) {
		t.Errorf("noted %s with an index in _chunks; notes: %q", NoteLegacyChunksIndexMoved, job.Stats().Notes)
	}
}

// With -chunks-only, the chunk data left in Dir is consistent: the chunks
// index lists only the files that match, whose chunks are all there.
func TestDoDownload_ChunkedFilters_ChunksOnly(t *testing.T) {
	x, z := []byte("x"), []byte("z")
	job := newCopyFiltersJob(t, &hardlinkCache{dir: t.TempDir()}, chunkedTree(t, primaryIndex,
		chunkedFile{path: "x.img", chunks: [][]byte{x}},
		chunkedFile{path: "z.img", chunks: [][]byte{z}},
	))
	job.IncludeFilters = []string{`^x`}
	job.ChunksOnly = true

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	want := []string{"_chunks/" + chunkSHA(x), primaryIndex}
	sort.Strings(want)
	if got := listFiles(t, job.Dir); !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
	data, err := os.ReadFile(filepath.Join(job.Dir, primaryIndex))
	if err != nil {
		t.Fatal(err)
	}
	var index []chunkerutil.ChunksIndex
	if err := json.Unmarshal(data, &index); err != nil {
		t.Fatal(err)
	}
	if len(index) != 1 || index[0].Path != "x.img" {
		t.Errorf("chunks index lists %+v, want only x.img", index)
	}
}

// Restoring the files that match leaves nothing of the chunk data behind, and
// -copy-filters applies to them.
func TestDoDownload_ChunkedFilters_WithCopyFilters(t *testing.T) {
	vbmeta := bytes.Repeat([]byte("v"), 4096)
	c := &hardlinkCache{dir: t.TempDir()}
	job := newCopyFiltersJob(t, c, chunkedTree(t, primaryIndex,
		chunkedFile{path: "IMAGES/vbmeta.img", chunks: [][]byte{vbmeta}},
		chunkedFile{path: "IMAGES/super.img", chunks: [][]byte{[]byte("super")}},
		chunkedFile{path: "other/a.txt", chunks: [][]byte{[]byte("a")}},
	))
	job.IncludeFilters = []string{`^IMAGES/`}
	job.CopyFilters = []string{`^IMAGES/vbmeta.*\.img$`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got, want := listFiles(t, job.Dir), []string{"IMAGES/super.img", "IMAGES/vbmeta.img"}; !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
	if got := nlink(t, filepath.Join(job.Dir, "IMAGES/vbmeta.img")); got != 1 {
		t.Errorf("IMAGES/vbmeta.img has %d links, want 1", got)
	}
}

// No file matching is not an error: nothing is downloaded, as for an
// artifact that is not chunked.
func TestDoDownload_ChunkedFilters_NoMatch(t *testing.T) {
	c := &hardlinkCache{dir: t.TempDir()}
	job := newCopyFiltersJob(t, c, chunkedTree(t, primaryIndex,
		chunkedFile{path: "x.img", chunks: [][]byte{[]byte("x")}},
	))
	job.IncludeFilters = []string{`^nothing$`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got := listFiles(t, job.Dir); len(got) != 0 {
		t.Errorf("Dir holds %q, want nothing", got)
	}
	if got := cachedChunks(t, c); len(got) != 0 {
		t.Errorf("downloaded chunks %q, want none", got)
	}
}

// LegacyChunkedFilters applies the filters to the paths of the chunk data,
// as casdownloader did before -filter-chunked.
func TestDoDownload_ChunkedFilters_Legacy(t *testing.T) {
	files := []chunkedFile{
		{path: "x.img", chunks: [][]byte{[]byte("x")}},
		{path: "z.img", chunks: [][]byte{[]byte("z")}},
	}
	for _, tc := range []struct {
		name      string
		include   []string
		wantFiles []string
	}{
		{name: "file paths match nothing", include: []string{`^x`}},
		{name: "chunk data paths", include: []string{`^_chunks/`}, wantFiles: []string{"x.img", "z.img"}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			job := newCopyFiltersJob(t, &hardlinkCache{dir: t.TempDir()}, chunkedTree(t, primaryIndex, files...))
			job.IncludeFilters = tc.include
			job.LegacyChunkedFilters = true

			if err := job.DoDownload(context.Background()); err != nil {
				t.Fatalf("DoDownload failed: %v", err)
			}
			if got := listFiles(t, job.Dir); !slices.Equal(got, tc.wantFiles) {
				t.Errorf("Dir holds %q, want %q", got, tc.wantFiles)
			}
		})
	}
}

// Filters on a chunked artifact that is a single compressed archive, the
// _chunked_ variant, can only keep or drop the archive. That is logged and
// noted, and the filters still apply to the archive's name.
func TestDoDownload_ChunkedFilters_Archive(t *testing.T) {
	for _, tc := range []struct {
		name      string
		path      string
		include   []string
		wantNote  bool
		wantFiles []string
	}{
		{name: "zip dropped", path: "device-tests.zip", include: []string{`^testcases/`}, wantNote: true},
		{name: "zip kept", path: "device-tests.zip", include: []string{`^device-tests\.zip$`}, wantNote: true, wantFiles: []string{"device-tests.zip"}},
		{name: "tar.gz", path: "Images.TAR.GZ", include: []string{`^x`}, wantNote: true},
		{name: "not an archive", path: "super.img", include: []string{`^x`}},
		{name: "archive in a directory", path: "testcases/data.zip", include: []string{`^x`}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			job := newCopyFiltersJob(t, &hardlinkCache{dir: t.TempDir()}, chunkedTree(t, primaryIndex,
				chunkedFile{path: tc.path, chunks: [][]byte{[]byte("archive")}},
			))
			job.IncludeFilters = tc.include

			if err := job.DoDownload(context.Background()); err != nil {
				t.Fatalf("DoDownload failed: %v", err)
			}
			if got := slices.Contains(job.Stats().NoteReasons, NoteFiltersOnArchive); got != tc.wantNote {
				t.Errorf("noted %s: %v, want %v; notes: %q", NoteFiltersOnArchive, got, tc.wantNote, job.Stats().Notes)
			}
			if tc.wantNote && !strings.Contains(job.Stats().Notes, tc.path) {
				t.Errorf("notes %q do not name the archive %s", job.Stats().Notes, tc.path)
			}
			if got := listFiles(t, job.Dir); !slices.Equal(got, tc.wantFiles) {
				t.Errorf("Dir holds %q, want %q", got, tc.wantFiles)
			}
		})
	}
}

// Several files make an index that is not a single archive, whatever the
// files are called.
func TestDoDownload_ChunkedFilters_SeveralArchivesNotNoted(t *testing.T) {
	job := newCopyFiltersJob(t, &hardlinkCache{dir: t.TempDir()}, chunkedTree(t, primaryIndex,
		chunkedFile{path: "a.zip", chunks: [][]byte{[]byte("a")}},
		chunkedFile{path: "b.zip", chunks: [][]byte{[]byte("b")}},
	))
	job.IncludeFilters = []string{`^a\.zip$`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if slices.Contains(job.Stats().NoteReasons, NoteFiltersOnArchive) {
		t.Errorf("noted %s for an index of several files; notes: %q", NoteFiltersOnArchive, job.Stats().Notes)
	}
	if got, want := listFiles(t, job.Dir), []string{"a.zip"}; !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
}

func TestDoDownload_Filters_InvalidPattern(t *testing.T) {
	job := newCopyFiltersJob(t, nil, chunkedTree(t, primaryIndex,
		chunkedFile{path: "x.img", chunks: [][]byte{[]byte("x")}},
	))
	job.IncludeFilters = []string{"("}

	if err := job.DoDownload(context.Background()); err == nil {
		t.Fatal("DoDownload succeeded with an invalid filter, want an error")
	}
}

// Filters on an artifact that is not chunked select its files, as before.
func TestDoDownload_Filters_NotChunked(t *testing.T) {
	job := newCopyFiltersJob(t, &hardlinkCache{dir: t.TempDir()}, map[string][]byte{
		"a/x.img": []byte("x"), "a/y.txt": []byte("y"), "b/z.img": []byte("z"),
	})
	job.IncludeFilters = []string{`^a/`}
	job.ExcludeFilters = []string{`\.txt$`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got, want := listFiles(t, job.Dir), []string{"a/x.img"}; !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
}

// With -chunks-only, the chunk data is the output, so even when no file
// matches, Dir holds a chunks index, of no files, for consumers to mount.
func TestDoDownload_ChunkedFilters_ChunksOnlyNoMatch(t *testing.T) {
	c := &hardlinkCache{dir: t.TempDir()}
	job := newCopyFiltersJob(t, c, chunkedTree(t, primaryIndex,
		chunkedFile{path: "x.img", chunks: [][]byte{[]byte("x")}},
	))
	job.IncludeFilters = []string{`^nothing$`}
	job.ChunksOnly = true

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got, want := listFiles(t, job.Dir), []string{primaryIndex}; !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
	data, err := os.ReadFile(filepath.Join(job.Dir, primaryIndex))
	if err != nil {
		t.Fatal(err)
	}
	if got := strings.TrimSpace(string(data)); got != "[]" {
		t.Errorf("chunks index is %q, want []", got)
	}
	if got := cachedChunks(t, c); len(got) != 0 {
		t.Errorf("downloaded chunks %q, want none", got)
	}
}

// newChunksIndexJob returns a job for a chunked artifact whose chunks index
// holds index. With upload false, the tree names the index but the fake CAS
// does not serve it.
func newChunksIndexJob(t *testing.T, index []byte, upload bool) *DownloadJob {
	t.Helper()
	server, err := fakes.NewServer(t)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(server.Stop)

	indexDigest := digest.NewFromBlob(index)
	if upload {
		server.CAS.Put(index)
	}
	chunks, err := proto.Marshal(&repb.Directory{Files: []*repb.FileNode{
		{Name: chunkerutil.ChunksIndexFileName, Digest: indexDigest.ToProto()},
	}})
	if err != nil {
		t.Fatal(err)
	}
	root, err := proto.Marshal(&repb.Directory{Directories: []*repb.DirectoryNode{
		{Name: chunkerutil.ChunksDirName, Digest: server.CAS.Put(chunks).ToProto()},
	}})
	if err != nil {
		t.Fatal(err)
	}
	rootDigest := server.CAS.Put(root)

	rbe, err := server.NewTestClient(context.Background())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { rbe.Close() })
	return &DownloadJob{
		Client:         rbe,
		Digest:         fmt.Sprintf("%s/%d", rootDigest.Hash, rootDigest.Size),
		Dir:            t.TempDir(),
		IncludeFilters: []string{`^x`},
	}
}

// Failing to read the chunks index is a remote failure, which justifies
// retrying without casproxy; an index that does not parse is not.
func TestDoDownload_ChunkedFilters_IndexFailures(t *testing.T) {
	for _, tc := range []struct {
		name             string
		index            []byte
		upload           bool
		wantRemoteFailed bool
	}{
		{name: "missing", index: []byte("[]"), upload: false, wantRemoteFailed: true},
		{name: "malformed", index: []byte("not json"), upload: true, wantRemoteFailed: false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			job := newChunksIndexJob(t, tc.index, tc.upload)

			if err := job.DoDownload(context.Background()); err == nil {
				t.Fatal("DoDownload succeeded, want an error")
			}
			if got := job.RemoteFailed(); got != tc.wantRemoteFailed {
				t.Errorf("RemoteFailed() = %v, want %v", got, tc.wantRemoteFailed)
			}
			if got := listFiles(t, job.Dir); len(got) != 0 {
				t.Errorf("Dir holds %q after a failed download, want nothing", got)
			}
		})
	}
}

// Entries of a chunked artifact's tree other than its chunk data, which
// casuploader does not write but a tree may still hold, are filtered by their
// own paths, and anything nested under _chunks, which is not a chunk, is
// left out.
func TestDoDownload_ChunkedFilters_OtherTreeEntries(t *testing.T) {
	x := []byte("x")
	tree := chunkedTree(t, primaryIndex, chunkedFile{path: "x.img", chunks: [][]byte{x}})
	tree["x.txt"] = []byte("kept")
	tree["y.txt"] = []byte("dropped")
	tree["_chunks/nested/x.bin"] = []byte("not a chunk")
	c := &hardlinkCache{dir: t.TempDir()}
	job := newCopyFiltersJob(t, c, tree)
	job.IncludeFilters = []string{`^x`, `^_chunks/`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got, want := listFiles(t, job.Dir), []string{"x.img", "x.txt"}; !slices.Equal(got, want) {
		t.Errorf("Dir holds %q, want %q", got, want)
	}
	checkContent(t, filepath.Join(job.Dir, "x.txt"), []byte("kept"))
	want := sortedSHAs(x, []byte("kept"))
	if got := cachedChunks(t, c); !slices.Equal(got, want) {
		t.Errorf("downloaded blobs %q, want %q", got, want)
	}
}

// A filtered index that cannot be written, as on a full disk, fails the
// download, tells the cache so that it can start a trim, and leaves Dir as it
// was.
func TestDoDownload_ChunkedFilters_IndexWriteFails(t *testing.T) {
	orig := writeChunksIndex
	t.Cleanup(func() { writeChunksIndex = orig })
	writeErr := &os.PathError{Op: "write", Path: primaryIndex, Err: syscall.ENOSPC}
	writeChunksIndex = func(string, []byte, os.FileMode) error { return writeErr }

	job := newCopyFiltersJob(t, &hardlinkCache{dir: t.TempDir()}, chunkedTree(t, primaryIndex,
		chunkedFile{path: "x.img", chunks: [][]byte{[]byte("x")}},
	))
	job.IncludeFilters = []string{`^x`}
	c := &outOfSpaceCache{}
	job.Cache = c

	if err := job.DoDownload(context.Background()); !errors.Is(err, syscall.ENOSPC) {
		t.Fatalf("DoDownload() = %v, want an error wrapping ENOSPC", err)
	}
	if len(c.got) != 1 || !errors.Is(c.got[0], syscall.ENOSPC) {
		t.Errorf("The cache was told of %v, want the index write's ENOSPC once", c.got)
	}
	if got := listFiles(t, job.Dir); len(got) != 0 {
		t.Errorf("Dir holds %q after a failed download, want nothing", got)
	}
	if _, err := os.Stat(filepath.Join(job.Dir, chunkerutil.ChunksDirName)); !os.IsNotExist(err) {
		t.Errorf("%s is left in Dir after a failed download: %v", chunkerutil.ChunksDirName, err)
	}
}

// With the legacy chunks index and no file matching, no index is written, so
// none is noted as moved.
func TestDoDownload_ChunkedFilters_LegacyIndexNoMatch(t *testing.T) {
	job := newCopyFiltersJob(t, &hardlinkCache{dir: t.TempDir()}, chunkedTree(t, chunkerutil.ChunksIndexFileName,
		chunkedFile{path: "x.img", chunks: [][]byte{[]byte("x")}},
	))
	job.IncludeFilters = []string{`^nothing$`}

	if err := job.DoDownload(context.Background()); err != nil {
		t.Fatalf("DoDownload failed: %v", err)
	}
	if got := listFiles(t, job.Dir); len(got) != 0 {
		t.Errorf("Dir holds %q, want nothing", got)
	}
	if slices.Contains(job.Stats().NoteReasons, NoteLegacyChunksIndexMoved) {
		t.Errorf("noted %s with no index written; notes: %q", NoteLegacyChunksIndexMoved, job.Stats().Notes)
	}
}
