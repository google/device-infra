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

package com.google.devtools.mobileharness.platform.android.instrumentation;

import com.google.common.base.Strings;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.shared.util.base.StrUtil;
import com.google.wireless.qa.mobileharness.shared.api.spec.AndroidInstrumentationDriverSpec;
import com.google.wireless.qa.mobileharness.shared.model.job.in.Params;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import javax.annotation.Nullable;

/**
 * Parses, merges, and serializes Android instrumentation runner options stored in {@link
 * AndroidInstrumentationDriverSpec#PARAM_OPTIONS} (or sequential {@code options_0..N}) job params.
 */
public final class AndroidInstrumentationOptionsProcessor {

  /**
   * Sentinel entry in the list returned by {@link #getOptionMaps} representing a skipped sequential
   * iteration ({@link AndroidInstrumentationDriverSpec#SKIPPED_OPTION_STR}). Callers check for
   * skipped entries by reference identity ({@code optionMap == SKIPPED_OPTION_MAP}).
   */
  public static final ImmutableMap<String, String> SKIPPED_OPTION_MAP = ImmutableMap.of();

  /**
   * Resolves instrumentation option maps from {@code jobParams}, checking singleton {@code options}
   * before sequential {@code options_0..N}. The returned list always contains at least one entry;
   * non-skipped entries are mutable maps, while skipped sequential entries are {@link
   * #SKIPPED_OPTION_MAP}.
   */
  public static List<Map<String, String>> getOptionMaps(Params jobParams) {
    List<Map<String, String>> optionMaps = new ArrayList<>();
    ImmutableMap<String, String> singletonOptions =
        parseOptions(jobParams.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS));
    if (!singletonOptions.isEmpty()) {
      optionMaps.add(new HashMap<>(singletonOptions));
      return optionMaps;
    }

    for (int i = 0; ; i++) {
      String paramKey = AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_" + i;
      String paramValue = jobParams.get(paramKey);
      if (paramValue == null) {
        break;
      }
      if (paramValue.equals(AndroidInstrumentationDriverSpec.SKIPPED_OPTION_STR)) {
        optionMaps.add(SKIPPED_OPTION_MAP);
        continue;
      }
      ImmutableMap<String, String> sequentialOptions = parseOptions(paramValue);
      if (sequentialOptions.isEmpty()) {
        break;
      }
      optionMaps.add(new HashMap<>(sequentialOptions));
    }
    if (optionMaps.isEmpty()) {
      optionMaps.add(new HashMap<>());
    }
    return optionMaps;
  }

  /**
   * Parses a comma-separated {@code key=value} instrumentation options string, unescaping {@link
   * AndroidInstrumentationDriverSpec#COMMA_ESCAPED} back to {@code ","}.
   */
  public static ImmutableMap<String, String> parseOptions(@Nullable String rawOptions) {
    if (Strings.isNullOrEmpty(rawOptions)) {
      return ImmutableMap.of();
    }
    String normalized =
        rawOptions.replace(
            AndroidInstrumentationDriverSpec.COMMA_ESCAPED,
            AndroidInstrumentationDriverSpec.COMMA_ENCODED);
    Map<String, String> parsed = StrUtil.toMap(normalized, /* allowDelimiterInValue= */ true);
    ImmutableMap.Builder<String, String> decoded =
        ImmutableMap.builderWithExpectedSize(parsed.size());
    for (Map.Entry<String, String> entry : parsed.entrySet()) {
      decoded.put(
          entry.getKey(),
          entry.getValue().replace(AndroidInstrumentationDriverSpec.COMMA_ENCODED, ","));
    }
    return decoded.buildOrThrow();
  }

  /**
   * Serializes instrumentation options to a comma-separated {@code key=value} string, escaping
   * commas inside values with {@link AndroidInstrumentationDriverSpec#COMMA_ESCAPED}.
   */
  public static String serializeOptions(Map<String, String> options) {
    StringJoiner joiner = new StringJoiner(",");
    for (Map.Entry<String, String> entry : options.entrySet()) {
      joiner.add(
          entry.getKey()
              + "="
              + entry.getValue().replace(",", AndroidInstrumentationDriverSpec.COMMA_ESCAPED));
    }
    return joiner.toString();
  }

  /**
   * Merges {@code extraOptions} into {@code jobParams} while preserving the singleton {@code
   * options} vs. sequential {@code options_0..N} precedence used by {@link #getOptionMaps}.
   *
   * <p>Entries in {@code extraOptions} with null or empty keys or values are ignored. For keys
   * already present with a non-empty value, keys in {@code appendableKeys} are concatenated with
   * {@code ","} and all other keys retain their existing value.
   */
  public static void mergeOptions(
      Params jobParams, Map<String, String> extraOptions, Set<String> appendableKeys) {
    ImmutableMap.Builder<String, String> filteredExtraBuilder = ImmutableMap.builder();
    for (Map.Entry<String, String> entry : extraOptions.entrySet()) {
      if (!Strings.isNullOrEmpty(entry.getKey()) && !Strings.isNullOrEmpty(entry.getValue())) {
        filteredExtraBuilder.put(entry);
      }
    }
    ImmutableMap<String, String> filteredExtra = filteredExtraBuilder.buildOrThrow();
    if (filteredExtra.isEmpty()) {
      return;
    }

    ImmutableMap<String, String> existingSingletonOptions =
        parseOptions(jobParams.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS));
    if (!existingSingletonOptions.isEmpty()) {
      jobParams.add(
          AndroidInstrumentationDriverSpec.PARAM_OPTIONS,
          mergeOptionMap(existingSingletonOptions, filteredExtra, appendableKeys));
      return;
    }

    boolean updatedSequentialOptions = false;
    for (int i = 0; ; i++) {
      String paramKey = AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_" + i;
      String existingSequential = jobParams.get(paramKey);
      if (existingSequential == null) {
        break;
      }
      if (existingSequential.equals(AndroidInstrumentationDriverSpec.SKIPPED_OPTION_STR)) {
        updatedSequentialOptions = true;
        continue;
      }
      ImmutableMap<String, String> parsedSequential = parseOptions(existingSequential);
      if (parsedSequential.isEmpty()) {
        break;
      }
      updatedSequentialOptions = true;
      jobParams.add(paramKey, mergeOptionMap(parsedSequential, filteredExtra, appendableKeys));
    }
    // Write to singleton "options" only when neither "options" nor sequential "options_0..N" was
    // set; getOptionMaps ignores "options_0..N" whenever singleton "options" is non-empty.
    if (!updatedSequentialOptions) {
      jobParams.add(
          AndroidInstrumentationDriverSpec.PARAM_OPTIONS, serializeOptions(filteredExtra));
    }
  }

  private static String mergeOptionMap(
      ImmutableMap<String, String> existing,
      ImmutableMap<String, String> extraOptions,
      Set<String> appendableKeys) {
    Map<String, String> merged = new LinkedHashMap<>(existing);
    for (Map.Entry<String, String> entry : extraOptions.entrySet()) {
      String key = entry.getKey();
      String value = entry.getValue();
      String existingValue = merged.get(key);
      if (Strings.isNullOrEmpty(existingValue)) {
        merged.put(key, value);
      } else if (appendableKeys.contains(key)) {
        merged.put(key, existingValue + "," + value);
      }
    }
    return serializeOptions(merged);
  }

  private AndroidInstrumentationOptionsProcessor() {}
}
