package uploader

import (
	"archive/zip"
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"slices"
	"testing"

	"github.com/bazelbuild/remote-apis-sdks/go/pkg/fakes"
	"github.com/bazelbuild/remote-apis-sdks/go/pkg/filemetadata"
	"github.com/google/device-infra/src/devtools/rbe/casuploader/metrics"
	"github.com/google/device-infra/src/devtools/rbe/common/chunkerutil"
)

func TestDirUploaderChunkExcludeFilters(t *testing.T) {
	ctx := context.Background()
	fakeServer, err := fakes.NewServer(t)
	if err != nil {
		t.Fatalf("fakes.NewServer() failed: %v", err)
	}
	defer fakeServer.Stop()

	testClient, err := fakeServer.NewTestClient(ctx)
	if err != nil {
		t.Fatalf("NewTestClient() failed: %v", err)
	}
	defer testClient.Close()

	srcDir := t.TempDir()
	files := map[string]string{
		"system.img":             "system image payload",
		"android-info.txt":       "require board=generic\n",
		"optional_partition.img": "unused large partition payload",
		"extra.json":             `{"should": "be excluded"}`,
		"skipdir/a.bin":          "skipped dir file a",
		"skipdir/nested/b":       "skipped dir file b",
		"sub/keep.txt":           "kept nested file",
		"sub/drop.tmp":           "dropped nested file",
	}
	for rel, content := range files {
		full := filepath.Join(srcDir, rel)
		if err := os.MkdirAll(filepath.Dir(full), 0755); err != nil {
			t.Fatalf("MkdirAll(%q): %v", full, err)
		}
		if err := os.WriteFile(full, []byte(content), 0644); err != nil {
			t.Fatalf("WriteFile(%q): %v", full, err)
		}
	}

	// Include `.*\.json$` to verify that exclude filters are cleared before
	// uploading the generated chunk directory (so _chunks_index.json is kept).
	cfg := NewCommonConfig(
		ctx,
		testClient,
		[]string{`optional_partition\.img$`, `.*\.json$`, `skipdir`, `sub/.*\.tmp$`},
		"",
		true,
		16,
		&metrics.Metrics{},
	)
	du := NewDirUploader(cfg, srcDir, nil)
	rootDigest, err := du.DoUpload()
	if err != nil {
		t.Fatalf("DoUpload() failed: %v", err)
	}

	downloadDir := t.TempDir()
	if _, _, err := testClient.DownloadDirectory(ctx, rootDigest, downloadDir, filemetadata.NewNoopCache()); err != nil {
		t.Fatalf("DownloadDirectory() failed: %v", err)
	}

	gotPaths := readIndexedPaths(t, downloadDir)
	wantPaths := []string{"android-info.txt", "sub/keep.txt", "system.img"}
	if !slices.Equal(gotPaths, wantPaths) {
		t.Fatalf("indexed paths = %v, want %v", gotPaths, wantPaths)
	}

	restoreDir := t.TempDir()
	if err := chunkerutil.RestoreFiles(downloadDir, restoreDir, false); err != nil {
		t.Fatalf("RestoreFiles() failed: %v", err)
	}
	for _, rel := range wantPaths {
		got, err := os.ReadFile(filepath.Join(restoreDir, rel))
		if err != nil {
			t.Fatalf("ReadFile(%q): %v", rel, err)
		}
		if string(got) != files[rel] {
			t.Errorf("restored %q = %q, want %q", rel, got, files[rel])
		}
	}
}

func TestZipUploaderChunkExcludeFilters(t *testing.T) {
	ctx := context.Background()
	fakeServer, err := fakes.NewServer(t)
	if err != nil {
		t.Fatalf("fakes.NewServer() failed: %v", err)
	}
	defer fakeServer.Stop()

	testClient, err := fakeServer.NewTestClient(ctx)
	if err != nil {
		t.Fatalf("NewTestClient() failed: %v", err)
	}
	defer testClient.Close()

	zipPath := filepath.Join(t.TempDir(), "device-img-12345.zip")
	entries := map[string]string{
		"system.img":             "system image bytes",
		"android-info.txt":       "require board=generic\n",
		"optional_partition.img": "huge unused partition image",
	}
	createZipWithContents(t, zipPath, entries)

	cfg := NewCommonConfig(
		ctx,
		testClient,
		[]string{`optional_partition\.img$`},
		"",
		true,
		16,
		&metrics.Metrics{},
	)
	zu := NewZipUploader(cfg, zipPath)
	rootDigest, err := zu.DoUpload()
	if err != nil {
		t.Fatalf("DoUpload() failed: %v", err)
	}

	downloadDir := t.TempDir()
	if _, _, err := testClient.DownloadDirectory(ctx, rootDigest, downloadDir, filemetadata.NewNoopCache()); err != nil {
		t.Fatalf("DownloadDirectory() failed: %v", err)
	}

	gotPaths := readIndexedPaths(t, downloadDir)
	wantPaths := []string{"android-info.txt", "system.img"}
	if !slices.Equal(gotPaths, wantPaths) {
		t.Fatalf("indexed paths = %v, want %v", gotPaths, wantPaths)
	}

	restoreDir := t.TempDir()
	if err := chunkerutil.RestoreFiles(downloadDir, restoreDir, false); err != nil {
		t.Fatalf("RestoreFiles() failed: %v", err)
	}
	for _, rel := range wantPaths {
		got, err := os.ReadFile(filepath.Join(restoreDir, rel))
		if err != nil {
			t.Fatalf("ReadFile(%q): %v", rel, err)
		}
		if string(got) != entries[rel] {
			t.Errorf("restored %q = %q, want %q", rel, got, entries[rel])
		}
	}
}

func TestDirUploaderChunkInvalidExcludeFilter(t *testing.T) {
	srcDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(srcDir, "a.txt"), []byte("a"), 0644); err != nil {
		t.Fatalf("WriteFile(): %v", err)
	}

	cfg := NewCommonConfig(context.Background(), nil, []string{"[unclosed"}, "", true, 16, &metrics.Metrics{})
	du := NewDirUploader(cfg, srcDir, nil)
	if _, err := du.DoUpload(); err == nil {
		t.Fatal("DoUpload() with invalid exclude filter succeeded, want error")
	}
}

func createZipWithContents(t *testing.T, zipPath string, entries map[string]string) {
	t.Helper()
	f, err := os.Create(zipPath)
	if err != nil {
		t.Fatalf("os.Create(%q): %v", zipPath, err)
	}
	defer f.Close()

	zw := zip.NewWriter(f)
	for name, body := range entries {
		w, err := zw.Create(name)
		if err != nil {
			t.Fatalf("zw.Create(%q): %v", name, err)
		}
		if _, err := w.Write([]byte(body)); err != nil {
			t.Fatalf("Write(%q): %v", name, err)
		}
	}
	if err := zw.Close(); err != nil {
		t.Fatalf("zw.Close(): %v", err)
	}
}

func readIndexedPaths(t *testing.T, chunkedDir string) []string {
	t.Helper()
	indexPath, err := chunkerutil.FindChunksIndex(chunkedDir)
	if err != nil {
		t.Fatalf("FindChunksIndex(%q): %v", chunkedDir, err)
	}
	raw, err := os.ReadFile(indexPath)
	if err != nil {
		t.Fatalf("ReadFile(%q): %v", indexPath, err)
	}
	var entries []chunkerutil.ChunksIndex
	if err := json.Unmarshal(raw, &entries); err != nil {
		t.Fatalf("Unmarshal(%q): %v", indexPath, err)
	}
	paths := make([]string, 0, len(entries))
	for _, e := range entries {
		paths = append(paths, e.Path)
	}
	slices.Sort(paths)
	return paths
}
