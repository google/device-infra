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

package com.google.devtools.mobileharness.api.model.job.out;

import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.lang.Math.max;
import static java.lang.Math.min;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MINUTES;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSortedMap;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.common.metrics.stability.converter.ErrorModelConverter;
import com.google.devtools.common.metrics.stability.model.MetadataProvider;
import com.google.devtools.common.metrics.stability.model.proto.ErrorIdProto;
import com.google.devtools.common.metrics.stability.model.proto.ExceptionProto.ExceptionDetail;
import com.google.devtools.common.metrics.stability.model.proto.ExceptionProto.ExceptionSummary;
import com.google.devtools.common.metrics.stability.model.proto.ExceptionProto.FlattenedExceptionDetail;
import com.google.devtools.mobileharness.api.model.proto.Diagnostic;
import com.google.devtools.mobileharness.api.model.proto.Diagnostic.Finding.Severity;
import com.google.devtools.mobileharness.shared.util.base.StrUtil;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import javax.annotation.concurrent.GuardedBy;

/**
 * A finding is a piece of information about an execution that is considered noteworthy.
 *
 * <p>Its error and metadata are shortened if they are too large, see {@link Findings}.
 *
 * <p>TODO: This class doesn't integrate with {@code TouchableTiming}. We should either integrate
 * with it or remove TouchableTiming(preferred).
 */
public final class Finding implements MetadataProvider {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /**
   * Size over which an error is shortened. It leaves ordinary errors alone: a failed command whose
   * output is repeated by four wrapping exceptions takes about 45 KiB.
   */
  private static final int MAX_EXCEPTION_DETAIL_WITHOUT_METADATA_BYTES = 64 * 1024;

  /** Maximum size of the message, the stack frames, and each stack trace of a shortened error. */
  private static final int MAX_EXCEPTION_DETAIL_PART_BYTES = 8 * 1024;

  /** Maximum number of causes of a shortened error. Real errors have fewer. */
  private static final int MAX_CAUSE_COUNT = 50;

  /**
   * Maximum total size of the messages of all causes, and of their metadata. Shared equally by the
   * causes, so that a long cause chain keeps its error IDs while a shortened error stays below
   * {@link #MAX_EXCEPTION_DETAIL_WITHOUT_METADATA_BYTES}.
   */
  private static final int MAX_CAUSES_PART_BYTES = 10 * 1024;

  private static final int MAX_METADATA_ENTRIES = 32;
  private static final int MAX_METADATA_BYTES = 24 * 1024;

  /** Smaller than {@link #MAX_METADATA_BYTES} so that one huge value leaves room for others. */
  private static final int MAX_METADATA_VALUE_BYTES = 16 * 1024;

  private static final String TRUNCATION_MARK = "... [truncated] ...";

  private final ConcurrentMap<String, String> metadata = new ConcurrentHashMap<>();

  /**
   * Total size of the keys and values in {@link #metadata}, at most {@link #MAX_METADATA_BYTES}.
   */
  @GuardedBy("this")
  private long metadataBytes;

  private final FlattenedExceptionDetail exceptionDetailWithoutMetadata;
  private final Severity severity;

  @VisibleForTesting
  Finding(Severity severity, FlattenedExceptionDetail exceptionDetail) {
    this.severity = severity;
    if (exceptionDetail.getSummary().getMetadataCount() > 0) {
      FlattenedExceptionDetail.Builder exceptionDetailBuilder = exceptionDetail.toBuilder();
      exceptionDetailBuilder.getSummaryBuilder().clearMetadata();
      exceptionDetailWithoutMetadata = limitSize(exceptionDetailBuilder.build());

      // If duplicate keys exist, the last one wins.
      for (ExceptionSummary.MetadataEntry entry : exceptionDetail.getSummary().getMetadataList()) {
        addMetadata(entry.getKey(), entry.getValue());
      }
    } else {
      exceptionDetailWithoutMetadata = limitSize(exceptionDetail);
    }
  }

  @VisibleForTesting
  Finding(Severity severity, ExceptionDetail exceptionDetail) {
    this(severity, ErrorModelConverter.toFlattenedExceptionDetail(exceptionDetail));
  }

  @VisibleForTesting
  Finding(Diagnostic.Finding findingProto) {
    this(findingProto.getSeverity(), findingProto.getDetail());
  }

  public FlattenedExceptionDetail getDetail() {
    if (metadata.isEmpty()) {
      return exceptionDetailWithoutMetadata;
    }
    FlattenedExceptionDetail.Builder exceptionDetailBuilder =
        exceptionDetailWithoutMetadata.toBuilder();
    ExceptionSummary.Builder summaryBuilder = exceptionDetailBuilder.getSummaryBuilder();
    // Sorts by key so that the resulting proto is deterministic, since equals()/hashCode() compare
    // the proto and repeated fields are order-sensitive.
    ImmutableSortedMap.copyOf(metadata)
        .forEach((key, value) ->
            summaryBuilder.addMetadata(
                ExceptionSummary.MetadataEntry.newBuilder().setKey(key).setValue(value)));
    return exceptionDetailBuilder.build();
  }

  public Severity getSeverity() {
    return severity;
  }

  /** Returns the error ID without building the whole {@link #getDetail()}. */
  ErrorIdProto.ErrorId getErrorId() {
    return exceptionDetailWithoutMetadata.getSummary().getErrorId();
  }

  /**
   * {@inheritDoc}
   *
   * <p>To limit the size of the finding, the middle of a long value is cut out, and the entry is
   * dropped if the finding already has too much metadata.
   */
  @Override
  public synchronized void addMetadata(String key, String value) {
    checkNotNull(key, "key");
    checkNotNull(value, "value");
    long keyBytes = StrUtil.utf8Length(key);
    String oldValue = metadata.get(key);
    long otherEntriesBytes =
        metadataBytes - (oldValue == null ? 0 : keyBytes + StrUtil.utf8Length(oldValue));
    long remainingBytes = MAX_METADATA_BYTES - otherEntriesBytes - keyBytes;
    String shortenedValue = shorten(value, min(remainingBytes, MAX_METADATA_VALUE_BYTES));
    long shortenedValueBytes = StrUtil.utf8Length(shortenedValue);
    boolean tooManyEntries = metadata.size() >= MAX_METADATA_ENTRIES && oldValue == null;
    // If little room is left, not even the truncation mark fits.
    if (tooManyEntries || shortenedValueBytes > remainingBytes) {
      logger.atWarning().atMostEvery(1, MINUTES).log(
          "Dropped metadata of finding %s: at most %d entries and %d bytes are kept",
          getErrorId().getName(), MAX_METADATA_ENTRIES, MAX_METADATA_BYTES);
      return;
    }
    metadata.put(key, shortenedValue);
    metadataBytes = otherEntriesBytes + keyBytes + shortenedValueBytes;
  }

  @Override
  public ImmutableMap<String, String> getMetadata() {
    return ImmutableMap.copyOf(metadata);
  }

  @Override
  public Optional<String> getMetadata(String key) {
    return Optional.ofNullable(metadata.get(key));
  }

  public Diagnostic.Finding toProto() {
    return Diagnostic.Finding.newBuilder().setSeverity(severity).setDetail(getDetail()).build();
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof Finding that)) {
      return false;
    }
    return toProto().equals(that.toProto());
  }

  @Override
  public int hashCode() {
    return toProto().hashCode();
  }

  @Override
  public String toString() {
    return toProto().toString();
  }

  /**
   * Shortens the error if it is over {@link #MAX_EXCEPTION_DETAIL_WITHOUT_METADATA_BYTES}. Up to
   * {@link #MAX_CAUSE_COUNT} causes are kept, because readers classify an error by their IDs.
   */
  private static FlattenedExceptionDetail limitSize(
      FlattenedExceptionDetail exceptionDetailWithoutMetadata) {
    if (exceptionDetailWithoutMetadata.getSerializedSize()
        <= MAX_EXCEPTION_DETAIL_WITHOUT_METADATA_BYTES) {
      return exceptionDetailWithoutMetadata;
    }
    int causeCount = min(exceptionDetailWithoutMetadata.getCauseCount(), MAX_CAUSE_COUNT);
    FlattenedExceptionDetail.Builder result =
        exceptionDetailWithoutMetadata.toBuilder()
            .setSummary(
                shorten(
                    exceptionDetailWithoutMetadata.getSummary(), MAX_EXCEPTION_DETAIL_PART_BYTES))
            .clearCause()
            .addAllCause(
                exceptionDetailWithoutMetadata.getCauseList().stream()
                    .limit(MAX_CAUSE_COUNT)
                    .map(cause -> shorten(cause, MAX_CAUSES_PART_BYTES / causeCount))
                    .collect(toImmutableList()));
    // Setting an unset stack trace, even to an empty text, would mark it as present.
    if (exceptionDetailWithoutMetadata.hasCompleteStackTrace()) {
      result.setCompleteStackTrace(
          shorten(
              exceptionDetailWithoutMetadata.getCompleteStackTrace(),
              MAX_EXCEPTION_DETAIL_PART_BYTES));
    }
    if (exceptionDetailWithoutMetadata.hasErrorNameStackTrace()) {
      result.setErrorNameStackTrace(
          shorten(
              exceptionDetailWithoutMetadata.getErrorNameStackTrace(),
              MAX_EXCEPTION_DETAIL_PART_BYTES));
    }
    if (exceptionDetailWithoutMetadata.hasErrorCodeStackTrace()) {
      result.setErrorCodeStackTrace(
          shorten(
              exceptionDetailWithoutMetadata.getErrorCodeStackTrace(),
              MAX_EXCEPTION_DETAIL_PART_BYTES));
    }
    return result.build();
  }

  private static ExceptionSummary shorten(ExceptionSummary summary, int maxPartBytes) {
    ExceptionSummary.Builder result = summary.toBuilder().clearMessage();
    if (result.build().getSerializedSize() > maxPartBytes) {
      // Leaves the error ID and the class, which readers need most.
      result.clearStackTrace().clearMetadata();
    }
    return result.setMessage(shorten(summary.getMessage(), maxPartBytes)).build();
  }

  /**
   * Cuts out the middle of a text that is over the given size in UTF-8. The end is kept because a
   * stack trace ends with the root cause.
   */
  private static String shorten(String text, long maxBytes) {
    if (StrUtil.utf8Length(text, /* cap= */ maxBytes + 1) <= maxBytes) {
      return text;
    }
    byte[] bytes = text.getBytes(UTF_8);
    int headEnd = (int) max(0, maxBytes - TRUNCATION_MARK.length()) / 2;
    int tailStart = bytes.length - headEnd;
    // Don't cut inside a character: all bytes of a character but the first start with the bits 10.
    while (headEnd > 0 && (bytes[headEnd] & 0xC0) == 0x80) {
      headEnd--;
    }
    while (tailStart < bytes.length && (bytes[tailStart] & 0xC0) == 0x80) {
      tailStart++;
    }
    return new String(bytes, 0, headEnd, UTF_8)
        + TRUNCATION_MARK
        + new String(bytes, tailStart, bytes.length - tailStart, UTF_8);
  }
}
