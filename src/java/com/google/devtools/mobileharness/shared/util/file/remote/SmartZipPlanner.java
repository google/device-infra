/*
 * Copyright 2022 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.devtools.mobileharness.shared.util.file.remote;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Strings.nullToEmpty;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparingLong;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Ascii;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.FileChannel;
import java.nio.file.FileSystemLoopException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.Deflater;
import javax.annotation.Nullable;

/**
 * Inspects a directory before store-only zipping to decide whether fast deflate ({@code -1}) with
 * {@code zip -n} suffix exclusions can shrink large compressible outputs within the zip timeout
 * without spending CPU on already-compressed payloads.
 */
final class SmartZipPlanner {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final long DEFAULT_MIN_PROBE_GROUP_BYTES = 1L << 20; // 1 MiB
  private static final long DEFAULT_MIN_COMPRESSIBLE_BYTES = 10L << 20; // 10 MiB
  private static final long DEFAULT_MAX_INCOMPRESSIBLE_DEFLATE_BYTES = 100L << 20; // 100 MiB
  private static final int DEFAULT_MAX_PROBED_FILES = 256;
  private static final int DEFAULT_MAX_PROBES_PER_SUFFIX = 8;
  private static final int DEFAULT_PROBE_SAMPLE_BYTES = 8192;
  private static final int DEFAULT_MAX_COMPRESSIBLE_RATIO_PERCENT = 70;
  private static final int DEFAULT_MAX_VISITED_FILES = 50_000;
  private static final int DEFAULT_MAX_NO_COMPRESS_SUFFIXES = 128;

  // Conservative zip -1 throughput on a loaded lab host, budgeted against half of zipTimeout so
  // switching from -0 to -1 leaves 50% headroom before the fixed command deadline while still
  // qualifying ~15 GiB text directories under the default 10-minute timeout.
  private static final long DEFAULT_CONSERVATIVE_DEFLATE_BYTES_PER_SEC = 60L << 20; // 60 MiB/s
  private static final long STORE_TO_DEFLATE_SPEED_RATIO = 5L;
  private static final double MAX_TIMEOUT_BUDGET_FRACTION = 0.5;
  // Matches CommandExecutor's default command timeout when the caller omits zipTimeout.
  private static final Duration DEFAULT_ZIP_TIMEOUT = Duration.ofMinutes(5);
  // Allow unexcluded incompressible bytes up to 20% of remaining compressible bytes above the base
  // cap so a moderate extensionless blob does not block shrinking multi-GiB logs.
  private static final long SCALED_INCOMPRESSIBLE_CAP_DIVISOR = 5L;

  private static final int MIN_SAMPLE_FILE_BYTES = 64;
  private static final int MAX_WALK_DEPTH = 64;
  private static final int MAX_SUFFIX_LENGTH = 32;

  private static final ImmutableSet<String> KNOWN_INCOMPRESSIBLE_SUFFIXES =
      ImmutableSet.of(
          ".zip", ".gz", ".gzip", ".tgz", ".bz2", ".xz", ".zst", ".lz4", ".7z", ".rar", ".apk",
          ".apex", ".aab", ".jar", ".aar", ".par", ".mp4", ".mkv", ".webm", ".mov", ".avi", ".m4v",
          ".3gp", ".mp3", ".aac", ".ogg", ".opus", ".flac", ".m4a", ".jpg", ".jpeg", ".png",
          ".webp", ".heic", ".heif", ".gif", ".avif", ".pdf", ".woff", ".woff2");

  static final SmartZipPlanner DEFAULT =
      new SmartZipPlanner(
          DEFAULT_MIN_PROBE_GROUP_BYTES,
          DEFAULT_MIN_COMPRESSIBLE_BYTES,
          DEFAULT_MAX_INCOMPRESSIBLE_DEFLATE_BYTES,
          DEFAULT_MAX_PROBED_FILES,
          DEFAULT_MAX_PROBES_PER_SUFFIX,
          DEFAULT_PROBE_SAMPLE_BYTES,
          DEFAULT_MAX_COMPRESSIBLE_RATIO_PERCENT,
          DEFAULT_MAX_VISITED_FILES,
          DEFAULT_MAX_NO_COMPRESS_SUFFIXES,
          DEFAULT_CONSERVATIVE_DEFLATE_BYTES_PER_SEC);

  /** Planned zip flags for a directory. */
  record ZipPlan(boolean storeOnly, ImmutableSet<String> noCompressSuffixes) {
    static final ZipPlan STORE_ONLY = new ZipPlan(true, ImmutableSet.of());

    static ZipPlan compressExcluding(ImmutableSet<String> noCompressSuffixes) {
      return new ZipPlan(false, noCompressSuffixes);
    }
  }

  private record FileEntry(Path path, long size) {}

  private record SuffixStats(String suffix, long compressibleBytes, long incompressibleBytes) {}

  private record ProbeResult(
      Map<String, Long> compressibleBySuffix,
      Map<String, Long> incompressibleBySuffix,
      long extensionlessCompressibleBytes,
      long extensionlessIncompressibleBytes,
      long unprobedBucketBytes,
      int probesUsed) {}

  private static final class SuffixBucket {
    @Nullable final String suffix;
    long totalBytes;
    final List<FileEntry> topFiles = new ArrayList<>();

    SuffixBucket(@Nullable String suffix) {
      this.suffix = suffix;
    }

    void add(Path path, long size, int maxSamples) {
      totalBytes += size;
      if (size < MIN_SAMPLE_FILE_BYTES || maxSamples <= 0) {
        return;
      }
      if (topFiles.size() < maxSamples) {
        topFiles.add(new FileEntry(path, size));
        return;
      }
      int minIndex = 0;
      long minSize = topFiles.get(0).size();
      for (int i = 1; i < topFiles.size(); i++) {
        long candidateSize = topFiles.get(i).size();
        if (candidateSize < minSize) {
          minSize = candidateSize;
          minIndex = i;
        }
      }
      if (size > minSize) {
        topFiles.set(minIndex, new FileEntry(path, size));
      }
    }
  }

  private final class DirectoryCollector extends SimpleFileVisitor<Path> {
    private final Path rootDir;
    final Map<String, Long> knownIncompressibleBySuffix = new HashMap<>();
    final Map<String, SuffixBucket> unknownBuckets = new HashMap<>();
    final SuffixBucket extensionlessBucket = new SuffixBucket(/* suffix= */ null);
    int visitedFiles;
    boolean hitVisitedCap;
    boolean hitDepthCap;
    boolean walkFailed;

    DirectoryCollector(Path rootDir) {
      this.rootDir = rootDir;
    }

    @Override
    public FileVisitResult preVisitDirectory(Path subDir, BasicFileAttributes attrs) {
      if (Thread.currentThread().isInterrupted()) {
        return FileVisitResult.TERMINATE;
      }
      return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
      if (Thread.currentThread().isInterrupted()) {
        return FileVisitResult.TERMINATE;
      }
      // Files.walkFileTree passes directories at MAX_WALK_DEPTH to visitFile without recursing;
      // fall back to store-only rather than silently omitting their subtree from the plan.
      if (attrs.isDirectory()) {
        hitDepthCap = true;
        return FileVisitResult.TERMINATE;
      }
      // Skip FIFOs, sockets, and special files so probing cannot block.
      if (!attrs.isRegularFile()) {
        return FileVisitResult.CONTINUE;
      }
      if (++visitedFiles > maxVisitedFiles) {
        hitVisitedCap = true;
        return FileVisitResult.TERMINATE;
      }
      long size = attrs.size();
      Path fileNamePath = file.getFileName();
      String suffix = fileNamePath == null ? null : extractSuffix(fileNamePath.toString());
      if (suffix != null && KNOWN_INCOMPRESSIBLE_SUFFIXES.contains(Ascii.toLowerCase(suffix))) {
        // Preserve exact case because Info-ZIP -n matching is case-sensitive on Unix.
        knownIncompressibleBySuffix.merge(suffix, size, Long::sum);
      } else if (suffix != null) {
        unknownBuckets
            .computeIfAbsent(suffix, SuffixBucket::new)
            .add(file, size, maxProbesPerSuffix);
      } else {
        extensionlessBucket.add(file, size, maxProbesPerSuffix);
      }
      return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFileFailed(Path file, IOException exc) {
      if (exc instanceof FileSystemLoopException || exc instanceof NoSuchFileException) {
        logger.atFine().withCause(exc).log(
            "Skipping unreachable entry %s while planning smart zip for %s", file, rootDir);
        return FileVisitResult.CONTINUE;
      }
      logger.atWarning().withCause(exc).log(
          "Failed to inspect %s while planning smart zip for %s; falling back to store-only.",
          file, rootDir);
      walkFailed = true;
      return FileVisitResult.TERMINATE;
    }
  }

  private final long minProbeGroupBytes;
  private final long minCompressibleBytes;
  private final long maxIncompressibleDeflateBytes;
  private final int maxProbedFiles;
  private final int maxProbesPerSuffix;
  private final int probeSampleBytes;
  private final int maxCompressibleRatioPercent;
  private final int maxVisitedFiles;
  private final int maxNoCompressSuffixes;
  private final long conservativeDeflateBytesPerSec;

  @VisibleForTesting
  SmartZipPlanner(
      long minProbeGroupBytes,
      long minCompressibleBytes,
      long maxIncompressibleDeflateBytes,
      int maxProbedFiles,
      int maxProbesPerSuffix,
      int probeSampleBytes,
      int maxCompressibleRatioPercent,
      int maxVisitedFiles,
      int maxNoCompressSuffixes,
      long conservativeDeflateBytesPerSec) {
    checkArgument(minProbeGroupBytes >= 0, "minProbeGroupBytes must be non-negative");
    checkArgument(minCompressibleBytes > 0, "minCompressibleBytes must be positive");
    checkArgument(
        maxIncompressibleDeflateBytes > 0, "maxIncompressibleDeflateBytes must be positive");
    checkArgument(maxProbedFiles > 0, "maxProbedFiles must be positive");
    checkArgument(maxProbesPerSuffix > 0, "maxProbesPerSuffix must be positive");
    checkArgument(
        probeSampleBytes >= MIN_SAMPLE_FILE_BYTES,
        "probeSampleBytes must be at least %s",
        MIN_SAMPLE_FILE_BYTES);
    checkArgument(
        maxCompressibleRatioPercent > 0 && maxCompressibleRatioPercent <= 100,
        "maxCompressibleRatioPercent must be in (0, 100]");
    checkArgument(maxVisitedFiles > 0, "maxVisitedFiles must be positive");
    checkArgument(maxNoCompressSuffixes > 0, "maxNoCompressSuffixes must be positive");
    checkArgument(
        conservativeDeflateBytesPerSec > 0, "conservativeDeflateBytesPerSec must be positive");
    this.minProbeGroupBytes = minProbeGroupBytes;
    this.minCompressibleBytes = minCompressibleBytes;
    this.maxIncompressibleDeflateBytes = maxIncompressibleDeflateBytes;
    this.maxProbedFiles = maxProbedFiles;
    this.maxProbesPerSuffix = maxProbesPerSuffix;
    this.probeSampleBytes = probeSampleBytes;
    this.maxCompressibleRatioPercent = maxCompressibleRatioPercent;
    this.maxVisitedFiles = maxVisitedFiles;
    this.maxNoCompressSuffixes = maxNoCompressSuffixes;
    this.conservativeDeflateBytesPerSec = conservativeDeflateBytesPerSec;
  }

  static ZipPlan plan(Path dir, Optional<Duration> zipTimeout) throws InterruptedException {
    return DEFAULT.planDirectory(dir, zipTimeout);
  }

  @VisibleForTesting
  ZipPlan planDirectory(Path dir) throws InterruptedException {
    return planDirectory(dir, Optional.empty());
  }

  ZipPlan planDirectory(Path dir, Optional<Duration> zipTimeout) throws InterruptedException {
    if (Thread.interrupted()) {
      throw new InterruptedException("Interrupted before planning smart zip for " + dir);
    }

    DirectoryCollector walk = walkDirectory(dir);
    if (walk == null) {
      return ZipPlan.STORE_ONLY;
    }

    ProbeResult probe = probeBuckets(dir, walk);
    return buildPlan(dir, walk.visitedFiles, probe, zipTimeout);
  }

  @Nullable
  private DirectoryCollector walkDirectory(Path dir) throws InterruptedException {
    DirectoryCollector collector = new DirectoryCollector(dir);
    try {
      Files.walkFileTree(dir, EnumSet.of(FileVisitOption.FOLLOW_LINKS), MAX_WALK_DEPTH, collector);
    } catch (IOException | InvalidPathException e) {
      logger.atWarning().withCause(e).log(
          "Failed to walk %s for smart zip planning; falling back to store-only.", dir);
      return null;
    }
    if (Thread.interrupted()) {
      throw new InterruptedException("Interrupted while walking " + dir + " for smart zip");
    }
    if (collector.hitVisitedCap) {
      logger.atInfo().log(
          "Smart zip staying store-only for %s: visited files exceeded cap %d.",
          dir, maxVisitedFiles);
      return null;
    }
    if (collector.hitDepthCap) {
      logger.atInfo().log(
          "Smart zip staying store-only for %s: directory depth exceeded cap %d.",
          dir, MAX_WALK_DEPTH);
      return null;
    }
    if (collector.walkFailed) {
      return null;
    }
    return collector;
  }

  private ProbeResult probeBuckets(Path dir, DirectoryCollector walk) throws InterruptedException {
    Map<String, Long> compressibleBySuffix = new HashMap<>();
    Map<String, Long> incompressibleBySuffix = new HashMap<>(walk.knownIncompressibleBySuffix);

    List<SuffixBucket> probeOrder = new ArrayList<>(walk.unknownBuckets.size() + 1);
    probeOrder.addAll(walk.unknownBuckets.values());
    if (walk.extensionlessBucket.totalBytes > 0) {
      probeOrder.add(walk.extensionlessBucket);
    }
    // Probe the largest byte-volume buckets first so probe limits always cover dominant payloads.
    probeOrder.sort(
        comparingLong((SuffixBucket bucket) -> bucket.totalBytes)
            .reversed()
            .thenComparing(bucket -> nullToEmpty(bucket.suffix)));

    long extensionlessCompressibleBytes = 0L;
    long extensionlessIncompressibleBytes = 0L;
    long unprobedBucketBytes = 0L;
    int probesUsed = 0;

    byte[] readBuffer = new byte[probeSampleBytes];
    byte[] deflateBuffer = new byte[probeSampleBytes + 1024];
    Deflater deflater = new Deflater(Deflater.BEST_SPEED, /* nowrap= */ true);
    try {
      for (SuffixBucket bucket : probeOrder) {
        if (bucket.totalBytes < minProbeGroupBytes || probesUsed >= maxProbedFiles) {
          unprobedBucketBytes += bucket.totalBytes;
          continue;
        }
        bucket.topFiles.sort(
            comparingLong(FileEntry::size).reversed().thenComparing(FileEntry::path));

        long probedCompressibleBytes = 0L;
        long probedIncompressibleBytes = 0L;
        int probedInBucket = 0;
        for (FileEntry entry : bucket.topFiles) {
          if (probesUsed >= maxProbedFiles) {
            break;
          }
          if (Thread.interrupted()) {
            throw new InterruptedException("Interrupted while probing files in " + dir);
          }
          probesUsed++;
          probedInBucket++;
          if (isFileCompressible(entry.path(), entry.size(), deflater, readBuffer, deflateBuffer)) {
            probedCompressibleBytes += entry.size();
          } else {
            probedIncompressibleBytes += entry.size();
          }
        }

        if (probedInBucket == 0) {
          unprobedBucketBytes += bucket.totalBytes;
          continue;
        }
        long probedTotalBytes = probedCompressibleBytes + probedIncompressibleBytes;
        long unprobedInBucket = Math.max(0L, bucket.totalBytes - probedTotalBytes);
        long unprobedCompressible =
            unprobedInBucket == 0L || probedTotalBytes == 0L
                ? 0L
                : Math.round(
                    (double) unprobedInBucket * probedCompressibleBytes / probedTotalBytes);
        long bucketCompressibleBytes = probedCompressibleBytes + unprobedCompressible;
        long bucketIncompressibleBytes =
            probedIncompressibleBytes + (unprobedInBucket - unprobedCompressible);

        if (bucket.suffix == null) {
          extensionlessCompressibleBytes += bucketCompressibleBytes;
          extensionlessIncompressibleBytes += bucketIncompressibleBytes;
        } else {
          if (bucketCompressibleBytes > 0) {
            compressibleBySuffix.merge(bucket.suffix, bucketCompressibleBytes, Long::sum);
          }
          if (bucketIncompressibleBytes > 0) {
            incompressibleBySuffix.merge(bucket.suffix, bucketIncompressibleBytes, Long::sum);
          }
        }
      }
    } finally {
      deflater.end();
    }

    if (Thread.interrupted()) {
      throw new InterruptedException("Interrupted while probing files in " + dir);
    }
    return new ProbeResult(
        compressibleBySuffix,
        incompressibleBySuffix,
        extensionlessCompressibleBytes,
        extensionlessIncompressibleBytes,
        unprobedBucketBytes,
        probesUsed);
  }

  private ZipPlan buildPlan(
      Path dir, int visitedFiles, ProbeResult probe, Optional<Duration> zipTimeout) {
    Set<String> allSuffixes = new HashSet<>(probe.compressibleBySuffix().keySet());
    allSuffixes.addAll(probe.incompressibleBySuffix().keySet());

    List<SuffixStats> excludeCandidates = new ArrayList<>();
    long remainingCompressibleBytes = probe.extensionlessCompressibleBytes();
    long unexcludedIncompressibleBytes =
        probe.extensionlessIncompressibleBytes() + probe.unprobedBucketBytes();

    for (String suffix : allSuffixes) {
      long comp = probe.compressibleBySuffix().getOrDefault(suffix, 0L);
      long incomp = probe.incompressibleBySuffix().getOrDefault(suffix, 0L);
      if (incomp > 0 && (incomp >= comp || incomp >= scaledIncompressibleCap(comp))) {
        excludeCandidates.add(new SuffixStats(suffix, comp, incomp));
      } else {
        remainingCompressibleBytes += comp;
        unexcludedIncompressibleBytes += incomp;
      }
    }

    excludeCandidates.sort(
        comparingLong(SuffixStats::incompressibleBytes)
            .reversed()
            .thenComparing(SuffixStats::suffix));

    int excludedCount = Math.min(excludeCandidates.size(), maxNoCompressSuffixes);
    long excludedStoredBytes = 0L;
    for (int i = 0; i < excludedCount; i++) {
      SuffixStats excluded = excludeCandidates.get(i);
      excludedStoredBytes += excluded.compressibleBytes() + excluded.incompressibleBytes();
    }
    for (int i = excludedCount; i < excludeCandidates.size(); i++) {
      SuffixStats overflow = excludeCandidates.get(i);
      remainingCompressibleBytes += overflow.compressibleBytes();
      unexcludedIncompressibleBytes += overflow.incompressibleBytes();
    }

    if (remainingCompressibleBytes < minCompressibleBytes) {
      logger.atInfo().log(
          "Smart zip staying store-only for %s: compressible_bytes=%d < min=%d"
              + " (excluded_stored_bytes=%d, unexcluded_incompressible_bytes=%d, visited=%d,"
              + " probes=%d).",
          dir,
          remainingCompressibleBytes,
          minCompressibleBytes,
          excludedStoredBytes,
          unexcludedIncompressibleBytes,
          visitedFiles,
          probe.probesUsed());
      return ZipPlan.STORE_ONLY;
    }

    long effectiveIncompressibleCap = scaledIncompressibleCap(remainingCompressibleBytes);
    if (unexcludedIncompressibleBytes >= effectiveIncompressibleCap) {
      logger.atInfo().log(
          "Smart zip staying store-only for %s: unexcluded_incompressible_bytes=%d >= cap=%d"
              + " (compressible_bytes=%d, excluded_stored_bytes=%d, visited=%d, probes=%d).",
          dir,
          unexcludedIncompressibleBytes,
          effectiveIncompressibleCap,
          remainingCompressibleBytes,
          excludedStoredBytes,
          visitedFiles,
          probe.probesUsed());
      return ZipPlan.STORE_ONLY;
    }

    long totalDeflatedBytes = remainingCompressibleBytes + unexcludedIncompressibleBytes;
    if (!fitsZipTimeout(totalDeflatedBytes, excludedStoredBytes, zipTimeout)) {
      logger.atInfo().log(
          "Smart zip staying store-only for %s: deflated_bytes=%d and stored_bytes=%d exceed"
              + " conservative budget for timeout=%s (visited=%d, probes=%d).",
          dir,
          totalDeflatedBytes,
          excludedStoredBytes,
          zipTimeout.orElse(DEFAULT_ZIP_TIMEOUT),
          visitedFiles,
          probe.probesUsed());
      return ZipPlan.STORE_ONLY;
    }

    ImmutableSet<String> noCompressSuffixes =
        excludeCandidates.subList(0, excludedCount).stream()
            .map(SuffixStats::suffix)
            .sorted()
            .collect(toImmutableSet());
    logger.atInfo().log(
        "Smart zip switching %s to deflate (-1): compressible_bytes=%d,"
            + " unexcluded_incompressible_bytes=%d, excluded_stored_bytes=%d,"
            + " no_compress_suffixes=%s, visited=%d, probes=%d.",
        dir,
        remainingCompressibleBytes,
        unexcludedIncompressibleBytes,
        excludedStoredBytes,
        noCompressSuffixes,
        visitedFiles,
        probe.probesUsed());
    return ZipPlan.compressExcluding(noCompressSuffixes);
  }

  private long scaledIncompressibleCap(long compressibleBytes) {
    return Math.max(
        maxIncompressibleDeflateBytes, compressibleBytes / SCALED_INCOMPRESSIBLE_CAP_DIVISOR);
  }

  private boolean fitsZipTimeout(
      long deflatedBytes, long storedBytes, Optional<Duration> zipTimeout) {
    long timeoutSeconds = zipTimeout.orElse(DEFAULT_ZIP_TIMEOUT).toSeconds();
    if (timeoutSeconds <= 0L) {
      return false;
    }
    double budgetSeconds = timeoutSeconds * MAX_TIMEOUT_BUDGET_FRACTION;
    double estimatedSeconds =
        (double) deflatedBytes / conservativeDeflateBytesPerSec
            + (double) storedBytes
                / (conservativeDeflateBytesPerSec * STORE_TO_DEFLATE_SPEED_RATIO);
    return estimatedSeconds <= budgetSeconds;
  }

  private boolean isFileCompressible(
      Path file, long size, Deflater deflater, byte[] readBuffer, byte[] deflateBuffer)
      throws InterruptedException {
    if (size < MIN_SAMPLE_FILE_BYTES) {
      return false;
    }
    try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
      long[] offsets;
      if (size >= (long) probeSampleBytes * 3L) {
        long lastOffset = size - probeSampleBytes;
        offsets = new long[] {0L, lastOffset / 2L, lastOffset};
      } else {
        offsets = new long[] {0L};
      }
      int totalSamples = 0;
      int compressibleSamples = 0;
      for (long offset : offsets) {
        int bytesRead = readFullyAt(channel, offset, readBuffer, probeSampleBytes);
        if (bytesRead < MIN_SAMPLE_FILE_BYTES) {
          continue;
        }
        totalSamples++;
        if (isChunkCompressible(deflater, readBuffer, bytesRead, deflateBuffer)) {
          compressibleSamples++;
        }
      }
      return totalSamples > 0 && compressibleSamples * 2 > totalSamples;
    } catch (IOException e) {
      if (Thread.interrupted() || e instanceof ClosedByInterruptException) {
        InterruptedException interrupted =
            new InterruptedException("Interrupted while probing " + file);
        interrupted.initCause(e);
        throw interrupted;
      }
      logger.atFine().withCause(e).log(
          "Failed to probe compressibility of %s; treating as incompressible.", file);
      return false;
    }
  }

  private boolean isChunkCompressible(
      Deflater deflater, byte[] input, int length, byte[] deflateBuffer) {
    deflater.reset();
    deflater.setInput(input, 0, length);
    deflater.finish();
    long maxCompressedScaled = (long) length * maxCompressibleRatioPercent;
    long compressedBytes = 0L;
    while (!deflater.finished()) {
      int written = deflater.deflate(deflateBuffer);
      if (written == 0) {
        break;
      }
      compressedBytes += written;
      if (compressedBytes * 100L >= maxCompressedScaled) {
        return false;
      }
    }
    return compressedBytes * 100L < maxCompressedScaled;
  }

  private static int readFullyAt(FileChannel channel, long offset, byte[] dest, int maxBytes)
      throws IOException {
    ByteBuffer buf = ByteBuffer.wrap(dest, 0, maxBytes);
    long pos = offset;
    while (buf.hasRemaining()) {
      int read = channel.read(buf, pos);
      if (read < 0) {
        break;
      }
      pos += read;
    }
    return buf.position();
  }

  @Nullable
  private static String extractSuffix(String fileName) {
    int dotIndex = fileName.lastIndexOf('.');
    if (dotIndex <= 0 || dotIndex == fileName.length() - 1) {
      return null;
    }
    String suffix = fileName.substring(dotIndex);
    // Info-ZIP -n splits on both ':' and ';'; reject them and NUL so -n cannot widen matches.
    if (suffix.length() > MAX_SUFFIX_LENGTH
        || suffix.indexOf(':') >= 0
        || suffix.indexOf(';') >= 0
        || suffix.indexOf('\0') >= 0) {
      return null;
    }
    return suffix;
  }
}
