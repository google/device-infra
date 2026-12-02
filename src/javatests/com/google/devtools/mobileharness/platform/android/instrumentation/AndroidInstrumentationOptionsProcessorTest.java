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

import static com.google.common.truth.Truth.assertThat;
import static com.google.devtools.mobileharness.platform.android.instrumentation.AndroidInstrumentationOptionsProcessor.SKIPPED_OPTION_MAP;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.wireless.qa.mobileharness.shared.api.spec.AndroidInstrumentationDriverSpec;
import com.google.wireless.qa.mobileharness.shared.model.job.in.Params;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class AndroidInstrumentationOptionsProcessorTest {

  @Test
  public void parseAndSerializeOptions_roundTripsEscapedCommasAndEquals() {
    ImmutableMap<String, String> original =
        ImmutableMap.of(
            "notClass", "com.example.Foo#test[a, b],com.example.Bar",
            "tests_regex", "com\\.example\\..*\\[x=1\\]",
            "size", "small");

    String serialized = AndroidInstrumentationOptionsProcessor.serializeOptions(original);

    assertThat(serialized)
        .isEqualTo(
            "notClass=com.example.Foo#test[a\\, b]\\,com.example.Bar,"
                + "tests_regex=com\\.example\\..*\\[x=1\\],"
                + "size=small");
    assertThat(AndroidInstrumentationOptionsProcessor.parseOptions(serialized))
        .containsExactlyEntriesIn(original)
        .inOrder();
  }

  @Test
  public void parseOptions_nullOrEmpty_returnsEmptyMap() {
    assertThat(AndroidInstrumentationOptionsProcessor.parseOptions(null)).isEmpty();
    assertThat(AndroidInstrumentationOptionsProcessor.parseOptions("")).isEmpty();
  }

  @Test
  public void getOptionMaps_emptyParams_returnsSingleMutableEmptyMap() {
    Params params = new Params(/* timing= */ null);

    List<Map<String, String>> optionMaps =
        AndroidInstrumentationOptionsProcessor.getOptionMaps(params);

    assertThat(optionMaps).hasSize(1);
    assertThat(optionMaps.get(0)).isEmpty();
    assertThat(optionMaps.get(0)).isNotSameInstanceAs(SKIPPED_OPTION_MAP);
    optionMaps.get(0).put("key", "val");
    assertThat(optionMaps.get(0)).containsExactly("key", "val");
  }

  @Test
  public void getOptionMaps_singletonPrecedesSequentialAndDecodesCommas() {
    Params params = new Params(/* timing= */ null);
    params.add(
        AndroidInstrumentationDriverSpec.PARAM_OPTIONS,
        "notAnnotation=com.example.A\\,com.example.B,clearPackageData=true");
    params.add(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_0", "ignored=true");

    List<Map<String, String>> optionMaps =
        AndroidInstrumentationOptionsProcessor.getOptionMaps(params);

    assertThat(optionMaps)
        .containsExactly(
            ImmutableMap.of(
                "notAnnotation", "com.example.A,com.example.B", "clearPackageData", "true"));
  }

  @Test
  public void getOptionMaps_sequentialOptions_preservesSkippedSentinelAndStopsOnEmpty() {
    Params params = new Params(/* timing= */ null);
    params.add(
        AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_0",
        "notClass=com.example.A\\,com.example.B");
    params.add(
        AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_1",
        AndroidInstrumentationDriverSpec.SKIPPED_OPTION_STR);
    params.add(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_2", "size=small");
    params.add(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_3", "");
    params.add(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_4", "unreachable=true");

    List<Map<String, String>> optionMaps =
        AndroidInstrumentationOptionsProcessor.getOptionMaps(params);

    assertThat(optionMaps).hasSize(3);
    assertThat(optionMaps.get(0)).containsExactly("notClass", "com.example.A,com.example.B");
    assertThat(optionMaps.get(1)).isSameInstanceAs(SKIPPED_OPTION_MAP);
    assertThat(optionMaps.get(2)).containsExactly("size", "small");
  }

  @Test
  public void mergeOptions_noExistingOptions_writesSingletonParam() {
    Params params = new Params(/* timing= */ null);

    AndroidInstrumentationOptionsProcessor.mergeOptions(
        params,
        ImmutableMap.of("notAnnotation", "com.example.A,com.example.B", "size", "small"),
        ImmutableSet.of("notAnnotation"));

    assertThat(params.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS))
        .isEqualTo("notAnnotation=com.example.A\\,com.example.B,size=small");
  }

  @Test
  public void mergeOptions_emptyExtraOptions_doesNotModifyParams() {
    Params params = new Params(/* timing= */ null);

    AndroidInstrumentationOptionsProcessor.mergeOptions(
        params, ImmutableMap.of(), ImmutableSet.of("notAnnotation"));

    assertThat(params.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS)).isNull();
  }

  @Test
  public void mergeOptions_emptyOrNullExtraValues_ignoredWithoutTrailingComma() {
    Map<String, String> extraOptions = new LinkedHashMap<>();
    extraOptions.put("notAnnotation", "");
    extraOptions.put("notClass", null);
    extraOptions.put("", "ignored");

    Params emptyParams = new Params(/* timing= */ null);
    AndroidInstrumentationOptionsProcessor.mergeOptions(
        emptyParams, extraOptions, ImmutableSet.of("notAnnotation", "notClass"));
    assertThat(emptyParams.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS)).isNull();

    Params existingParams = new Params(/* timing= */ null);
    existingParams.add(
        AndroidInstrumentationDriverSpec.PARAM_OPTIONS, "notAnnotation=com.example.A");
    extraOptions.put("size", "small");
    AndroidInstrumentationOptionsProcessor.mergeOptions(
        existingParams, extraOptions, ImmutableSet.of("notAnnotation", "notClass"));
    assertThat(existingParams.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS))
        .isEqualTo("notAnnotation=com.example.A,size=small");
  }

  @Test
  public void mergeOptions_existingSingleton_appendsAppendableAndKeepsNonAppendable() {
    Params params = new Params(/* timing= */ null);
    params.add(
        AndroidInstrumentationDriverSpec.PARAM_OPTIONS,
        "clearPackageData=true,"
            + "notAnnotation=com.example.A,"
            + "notClass=com.example.Foo#test[a\\, b],"
            + "size=medium");

    AndroidInstrumentationOptionsProcessor.mergeOptions(
        params,
        ImmutableMap.of(
            "notAnnotation", "com.example.B",
            "notClass", "com.example.Skip",
            "size", "small",
            "annotation", "com.example.Smoke"),
        ImmutableSet.of("notAnnotation", "notClass", "annotation"));

    assertThat(params.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS))
        .isEqualTo(
            "clearPackageData=true,"
                + "notAnnotation=com.example.A\\,com.example.B,"
                + "notClass=com.example.Foo#test[a\\, b]\\,com.example.Skip,"
                + "size=medium,"
                + "annotation=com.example.Smoke");
  }

  @Test
  public void mergeOptions_sequentialOptions_updatesEachNonSkippedAndStopsOnEmpty() {
    Params params = new Params(/* timing= */ null);
    params.add(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_0", "clearPackageData=true");
    params.add(
        AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_1",
        AndroidInstrumentationDriverSpec.SKIPPED_OPTION_STR);
    params.add(
        AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_2", "notAnnotation=com.example.A");
    params.add(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_3", "");
    params.add(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_4", "unreachable=true");

    AndroidInstrumentationOptionsProcessor.mergeOptions(
        params,
        ImmutableMap.of("notAnnotation", "com.example.B", "size", "small"),
        ImmutableSet.of("notAnnotation"));

    assertThat(params.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS)).isNull();
    assertThat(params.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_0"))
        .isEqualTo("clearPackageData=true,notAnnotation=com.example.B,size=small");
    assertThat(params.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_1"))
        .isEqualTo(AndroidInstrumentationDriverSpec.SKIPPED_OPTION_STR);
    assertThat(params.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_2"))
        .isEqualTo("notAnnotation=com.example.A\\,com.example.B,size=small");
    assertThat(params.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_3")).isEmpty();
    assertThat(params.get(AndroidInstrumentationDriverSpec.PARAM_OPTIONS + "_4"))
        .isEqualTo("unreachable=true");
  }
}
