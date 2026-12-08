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

import com.google.auto.value.AutoValue;
import com.google.auto.value.extension.memoized.Memoized;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A wrapper class of GCS URI. */
@AutoValue
public abstract class GcsUri {
  private static final String GCS_PREFIX = "gs://";

  private static final Pattern GCS_FILE_PATTERN = Pattern.compile("^(?<bucket>[^/]+)/(?<path>.*)$");

  private static final Pattern GCS_BUCKET_PATTERN = Pattern.compile("^[A-Za-z0-9._-]+$");

  abstract String bucketName();

  abstract Path objectPath();

  public static GcsUri create(String bucketName, Path objectPath) {
    return new AutoValue_GcsUri(bucketName, objectPath);
  }

  /**
   * Returns whether {@code bucketName} uses allowed characters and is not {@code .} or {@code ..}.
   */
  public static boolean isValidBucketName(String bucketName) {
    return !bucketName.equals(".")
        && !bucketName.equals("..")
        && GCS_BUCKET_PATTERN.matcher(bucketName).matches();
  }

  public static GcsUri parseUri(String gcsUri) throws MobileHarnessException {
    if (gcsUri.indexOf('\0') >= 0) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR, String.format("Illegal GCS file path: %s", gcsUri));
    }
    String withoutScheme =
        gcsUri.startsWith(GCS_PREFIX) ? gcsUri.substring(GCS_PREFIX.length()) : gcsUri;
    Matcher m = GCS_FILE_PATTERN.matcher(withoutScheme);
    if (!m.matches()) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format("Invalid GCS file pattern: %s", gcsUri));
    }
    String bucket = m.group("bucket");
    if (!isValidBucketName(bucket)) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format("Illegal GCS bucket name in path: %s", gcsUri));
    }
    try {
      return GcsUri.create(bucket, Path.of(m.group("path")));
    } catch (InvalidPathException e) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format("Illegal GCS file path: %s", gcsUri),
          e);
    }
  }

  @Memoized
  @Override
  public String toString() {
    return String.format("gs://%s/%s", bucketName(), objectPath());
  }

  @Memoized
  @Override
  public abstract int hashCode();
}
