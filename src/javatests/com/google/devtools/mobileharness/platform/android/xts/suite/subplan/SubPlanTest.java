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

package com.google.devtools.mobileharness.platform.android.xts.suite.subplan;

import static com.google.common.truth.Truth.assertThat;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertThrows;

import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Multimaps;
import com.google.common.collect.SetMultimap;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Writer;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class SubPlanTest {

  private static final String ABI = "armeabi-v7a";
  private static final String MODULE_A = "ModuleA";
  private static final String MODULE_B = "ModuleB";
  private static final String MODULE_D = "ModuleD";
  private static final String NON_TF_MODULE_C = "ModuleC";
  private static final String TEST_1 = "android.test.Foo#test1";
  private static final String TEST_2 = "android.test.Foo#test2";
  private static final String TEST_3 = "android.test.Foo#test3";

  private static final String FILTER_STRING_TEMPLATE = "%s %s %s";

  private static final String XML_ATTR = "%s=\"%s\"";

  @Rule public TemporaryFolder temporaryFolder = new TemporaryFolder();

  @Test
  public void serialization() throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter(String.format(FILTER_STRING_TEMPLATE, ABI, MODULE_A, TEST_1));
    Set<String> includeFilterSet = new HashSet<>();
    includeFilterSet.add(String.format(FILTER_STRING_TEMPLATE, ABI, MODULE_A, TEST_2));
    includeFilterSet.add(String.format(FILTER_STRING_TEMPLATE, ABI, MODULE_A, TEST_3));
    subPlan.addAllIncludeFilters(includeFilterSet); // add multiple include filters simultaneously
    subPlan.addIncludeFilter(MODULE_B);
    subPlan.addExcludeFilter(MODULE_B + " " + TEST_1);
    Set<String> excludeFilterSet = new HashSet<>();
    excludeFilterSet.add(MODULE_B + " " + TEST_2);
    excludeFilterSet.add(MODULE_B + " " + TEST_3);
    subPlan.addAllExcludeFilters(excludeFilterSet);
    subPlan.addIncludeFilter(MODULE_D);
    subPlan.addIncludeFilter(MODULE_D + " " + TEST_1);
    subPlan.addExcludeFilter(MODULE_D);
    subPlan.addExcludeFilter(MODULE_D + " " + TEST_2);

    subPlan.addNonTfIncludeFilter(
        String.format(FILTER_STRING_TEMPLATE, ABI, NON_TF_MODULE_C, TEST_1));
    subPlan.addNonTfExcludeFilter(
        String.format(FILTER_STRING_TEMPLATE, ABI, NON_TF_MODULE_C, TEST_2));

    File subPlanFile = temporaryFolder.newFile("test-subPlan-serialization.txt");
    try (OutputStream subPlanOutputStream = new FileOutputStream(subPlanFile)) {
      subPlan.serialize(subPlanOutputStream, /* tfFiltersOnly= */ false);
    }
    // Parse subPlan and assert correctness
    checkSubPlan(subPlanFile, /* isSubPlanFileFromSerialization= */ true);
  }

  @Test
  public void parsing() throws Exception {
    File planFile = temporaryFolder.newFile("test-plan-parsing.txt");
    Writer writer = Files.newBufferedWriter(planFile.toPath(), UTF_8);
    try {
      Set<String> entries = new HashSet<>();
      entries.add(generateEntryXml(ABI, MODULE_A, TEST_1, true, false)); // include format 1
      entries.add(generateEntryXml(ABI, MODULE_A, TEST_2, true, false));
      entries.add(
          generateEntryXml(
              null,
              null,
              String.format(FILTER_STRING_TEMPLATE, ABI, MODULE_A, TEST_3),
              true,
              false)); // include format 2
      entries.add(generateEntryXml(null, MODULE_B, null, true, false));
      entries.add(generateEntryXml(null, null, MODULE_B + " " + TEST_1, false, false));
      entries.add(generateEntryXml(null, null, MODULE_B + " " + TEST_2, false, false));
      entries.add(generateEntryXml(null, null, MODULE_B + " " + TEST_3, false, false));
      entries.add(generateEntryXml(null, null, MODULE_D, true, false));
      entries.add(generateEntryXml(null, null, MODULE_D + " " + TEST_1, true, false));
      entries.add(generateEntryXml(null, null, MODULE_D, false, false));
      entries.add(generateEntryXml(null, null, MODULE_D + " " + TEST_2, false, false));

      entries.add(generateEntryXml(ABI, NON_TF_MODULE_C, TEST_1, true, true));
      entries.add(generateEntryXml(ABI, NON_TF_MODULE_C, TEST_2, false, true));

      String xml =
          String.format(
              """
              <?xml version="1.0" encoding="UTF-8"?>
              <SubPlan version="2.0">
              %s
              </SubPlan>\
              """,
              String.join("\n", entries));
      writer.write(xml);
      writer.flush();

      checkSubPlan(planFile, /* isSubPlanFileFromSerialization= */ false);
    } finally {
      writer.close();
    }
  }

  @Test
  public void parsing_strictInclude() throws Exception {
    File subPlanFile =
        writeSubPlanXml(
            String.format(
                """
                  <Entry strict_include="%1$s %2$s %3$s"/>
                  <Entry strict_include="%4$s" name="%2$s" abi="%1$s"/>
                  <Entry include="%5$s"/>
                  <Entry exclude="%5$s %6$s"/>
                """,
                ABI, MODULE_A, TEST_1, TEST_2, MODULE_B, TEST_3));

    SubPlan subPlan = parseSubPlan(subPlanFile);

    assertThat(Multimaps.asMap(subPlan.getStrictIncludeFiltersMultimap()))
        .containsExactly(ABI + " " + MODULE_A, ImmutableSet.of(TEST_1, TEST_2));
    assertThat(subPlan.getAllStrictIncludeFilters())
        .containsExactly(
            String.format(FILTER_STRING_TEMPLATE, ABI, MODULE_A, TEST_1),
            String.format(FILTER_STRING_TEMPLATE, ABI, MODULE_A, TEST_2));
    assertThat(Multimaps.asMap(subPlan.getIncludeFiltersMultimap()))
        .containsExactly(MODULE_B, ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE));
    assertThat(Multimaps.asMap(subPlan.getExcludeFiltersMultimap()))
        .containsExactly(MODULE_B, ImmutableSet.of(TEST_3));
  }

  @Test
  public void parsing_onlyStrictInclude_hasTfFilters() throws Exception {
    File subPlanFile =
        writeSubPlanXml(String.format("  <Entry strict_include=\"%s %s\"/>\n", MODULE_A, TEST_1));

    SubPlan subPlan = parseSubPlan(subPlanFile);

    assertThat(subPlan.hasAnyTfIncludeFilters()).isFalse();
    assertThat(subPlan.hasAnyTfStrictIncludeFilters()).isTrue();
    assertThat(subPlan.hasAnyTfFilters()).isTrue();
  }

  @Test
  public void parsing_moreThanOneFilterInEntry_throwsException() throws Exception {
    File subPlanFile =
        writeSubPlanXml(
            String.format(
                "  <Entry include=\"%s\" strict_include=\"%s %s\"/>\n",
                MODULE_A, MODULE_A, TEST_1));

    MobileHarnessException e =
        assertThrows(MobileHarnessException.class, () -> parseSubPlan(subPlanFile));

    assertThat(e)
        .hasCauseThat()
        .hasMessageThat()
        .contains("more than one of include, exclude and strict_include");
  }

  @Test
  public void parsing_strictIncludeForNonTfTest_throwsException() throws Exception {
    File subPlanFile =
        writeSubPlanXml(
            String.format("  <Entry strict_include=\"%s\" isNonTf=\"true\"/>\n", NON_TF_MODULE_C));

    MobileHarnessException e =
        assertThrows(MobileHarnessException.class, () -> parseSubPlan(subPlanFile));

    assertThat(e).hasCauseThat().hasMessageThat().contains("not supported for non-TF tests");
  }

  @Test
  public void parsing_entryWithoutFilterOrName_throwsException() throws Exception {
    File subPlanFile = writeSubPlanXml(String.format("  <Entry abi=\"%s\"/>\n", ABI));

    MobileHarnessException e =
        assertThrows(MobileHarnessException.class, () -> parseSubPlan(subPlanFile));

    assertThat(e)
        .hasCauseThat()
        .hasMessageThat()
        .contains("must have an include, exclude or strict_include filter, or a name");
  }

  @Test
  public void parsing_blankFilterWithoutName_throwsException() throws Exception {
    assertInvalidSubPlanEntry(
        "  <Entry strict_include=\"\"/>\n", "Filter attribute must not be blank");
    assertInvalidSubPlanEntry(
        "  <Entry strict_include=\"   \"/>\n", "Filter attribute must not be blank");
    assertInvalidSubPlanEntry("  <Entry include=\"\"/>\n", "Filter attribute must not be blank");
    assertInvalidSubPlanEntry("  <Entry exclude=\"  \"/>\n", "Filter attribute must not be blank");
  }

  @Test
  public void parsing_blankName_throwsException() throws Exception {
    assertInvalidSubPlanEntry("  <Entry name=\"\"/>\n", "Name attribute must not be blank");
    assertInvalidSubPlanEntry(
        "  <Entry name=\"   \" abi=\"" + ABI + "\"/>\n", "Name attribute must not be blank");
    assertInvalidSubPlanEntry(
        "  <Entry name=\"  \" strict_include=\"" + TEST_1 + "\"/>\n",
        "Name attribute must not be blank");
  }

  private void assertInvalidSubPlanEntry(String entry, String expectedMessage) throws Exception {
    File subPlanFile = writeSubPlanXml(entry);

    MobileHarnessException e =
        assertThrows(MobileHarnessException.class, () -> parseSubPlan(subPlanFile));

    assertThat(e).hasCauseThat().hasMessageThat().contains(expectedMessage);
  }

  @Test
  public void serialization_strictInclude() throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.addStrictIncludeFilter(String.format(FILTER_STRING_TEMPLATE, ABI, MODULE_A, TEST_1));
    subPlan.addAllStrictIncludeFilters(ImmutableSet.of(MODULE_B));
    subPlan.addIncludeFilter(MODULE_D);
    subPlan.addExcludeFilter(MODULE_D + " " + TEST_2);
    File subPlanFile = temporaryFolder.newFile("test-subPlan-strict-include-serialization.xml");

    try (OutputStream subPlanOutputStream = new FileOutputStream(subPlanFile)) {
      subPlan.serialize(subPlanOutputStream, /* tfFiltersOnly= */ true);
    }

    assertThat(Files.readString(subPlanFile.toPath()))
        .contains(
            String.format(
                "strict_include=\"%s\"",
                String.format(FILTER_STRING_TEMPLATE, ABI, MODULE_A, TEST_1)));
    SubPlan parsedSubPlan = parseSubPlan(subPlanFile);
    assertThat(Multimaps.asMap(parsedSubPlan.getStrictIncludeFiltersMultimap()))
        .containsExactly(
            ABI + " " + MODULE_A,
            ImmutableSet.of(TEST_1),
            MODULE_B,
            ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE));
    assertThat(Multimaps.asMap(parsedSubPlan.getIncludeFiltersMultimap()))
        .containsExactly(MODULE_D, ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE));
    assertThat(Multimaps.asMap(parsedSubPlan.getExcludeFiltersMultimap()))
        .containsExactly(MODULE_D, ImmutableSet.of(TEST_2));
  }

  @Test
  public void clearIncludeFilters_clearsStrictIncludeFilters() {
    SubPlan subPlan = new SubPlan();
    subPlan.addStrictIncludeFilter(MODULE_A);

    subPlan.clearIncludeFilters();

    assertThat(subPlan.hasAnyTfStrictIncludeFilters()).isFalse();
  }

  @Test
  public void makeTfIncludeFiltersStrict_onlyChangesTfIncludeFilters() {
    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter(MODULE_A + " " + TEST_1);
    subPlan.addStrictIncludeFilter(MODULE_B);
    subPlan.addExcludeFilter(MODULE_A + " " + TEST_2);
    subPlan.addNonTfIncludeFilter(NON_TF_MODULE_C);

    subPlan.makeTfIncludeFiltersStrict();

    assertThat(subPlan.hasAnyTfIncludeFilters()).isFalse();
    assertThat(Multimaps.asMap(subPlan.getStrictIncludeFiltersMultimap()))
        .containsExactly(
            MODULE_A,
            ImmutableSet.of(TEST_1),
            MODULE_B,
            ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE));
    assertThat(Multimaps.asMap(subPlan.getExcludeFiltersMultimap()))
        .containsExactly(MODULE_A, ImmutableSet.of(TEST_2));
    assertThat(Multimaps.asMap(subPlan.getNonTfIncludeFiltersMultimap()))
        .containsExactly(NON_TF_MODULE_C, ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE));
  }

  @Test
  public void makeTfIncludeFiltersStrict_noTfIncludeFilters_clearsTfExcludeFilters() {
    SubPlan subPlan = new SubPlan();
    subPlan.addExcludeFilter(MODULE_A + " " + TEST_2);
    subPlan.addNonTfIncludeFilter(NON_TF_MODULE_C);
    subPlan.addNonTfExcludeFilter(NON_TF_MODULE_C + " " + TEST_2);

    subPlan.makeTfIncludeFiltersStrict();

    assertThat(Multimaps.asMap(subPlan.getExcludeFiltersMultimap())).isEmpty();
    assertThat(Multimaps.asMap(subPlan.getNonTfIncludeFiltersMultimap()))
        .containsExactly(NON_TF_MODULE_C, ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE));
    assertThat(Multimaps.asMap(subPlan.getNonTfExcludeFiltersMultimap()))
        .containsExactly(NON_TF_MODULE_C, ImmutableSet.of(TEST_2));
  }

  private File writeSubPlanXml(String entries) throws IOException {
    File subPlanFile = temporaryFolder.newFile();
    Files.writeString(
        subPlanFile.toPath(),
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<SubPlan version=\"2.0\">\n"
            + entries
            + "</SubPlan>\n");
    return subPlanFile;
  }

  private static SubPlan parseSubPlan(File subPlanFile) throws Exception {
    SubPlan subPlan = new SubPlan();
    try (InputStream subPlanInputStream = new FileInputStream(subPlanFile)) {
      subPlan.parse(subPlanInputStream);
    }
    return subPlan;
  }

  private void checkSubPlan(File subPlanFile, boolean isSubPlanFileFromSerialization)
      throws Exception {
    InputStream subPlanInputStream = new FileInputStream(subPlanFile);
    SubPlan subPlan = new SubPlan();
    subPlan.parse(subPlanInputStream);

    SetMultimap<String, String> subPlanIncludeFiltersMultimap = subPlan.getIncludeFiltersMultimap();
    SetMultimap<String, String> subPlanExcludeFiltersMultimap = subPlan.getExcludeFiltersMultimap();

    assertThat(Multimaps.asMap(subPlanIncludeFiltersMultimap))
        .containsExactly(
            ABI + " " + MODULE_A,
            ImmutableSet.of(TEST_1, TEST_2, TEST_3),
            MODULE_B,
            ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE),
            MODULE_D,
            isSubPlanFileFromSerialization
                ? ImmutableSet.of(TEST_1)
                : ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE, TEST_1));
    assertThat(Multimaps.asMap(subPlanExcludeFiltersMultimap))
        .containsExactly(
            MODULE_B,
            ImmutableSet.of(TEST_1, TEST_2, TEST_3),
            MODULE_D,
            isSubPlanFileFromSerialization
                ? ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE)
                : ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE, TEST_2));

    SetMultimap<String, String> subPlanNonTfIncludeFiltersMultimap =
        subPlan.getNonTfIncludeFiltersMultimap();
    SetMultimap<String, String> subPlanNonTfExcludeFiltersMultimap =
        subPlan.getNonTfExcludeFiltersMultimap();

    assertThat(Multimaps.asMap(subPlanNonTfIncludeFiltersMultimap))
        .containsExactly(ABI + " " + NON_TF_MODULE_C, ImmutableSet.of(TEST_1));
    assertThat(Multimaps.asMap(subPlanNonTfExcludeFiltersMultimap))
        .containsExactly(ABI + " " + NON_TF_MODULE_C, ImmutableSet.of(TEST_2));
  }

  @Test
  public void getSeparateTfAndNonTfFilters_returnsSortedFlattenedFilters() {
    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter("arm64-v8a CtsFoo");
    subPlan.addIncludeFilter("arm64-v8a CtsBar TestClass#test2");
    subPlan.addIncludeFilter("arm64-v8a CtsBar TestClass#test1");
    subPlan.addExcludeFilter("arm64-v8a CtsBaz");
    subPlan.addExcludeFilter("arm64-v8a CtsBaz TestClass#ignored");
    subPlan.addExcludeFilter("arm64-v8a CtsQux TestClass#test3");
    subPlan.addNonTfIncludeFilter("MoblyModA");
    subPlan.addNonTfExcludeFilter("arm64-v8a MoblyModB TestClass#skip");

    assertThat(subPlan.getTfIncludeFilters())
        .containsExactly(
            "arm64-v8a CtsBar TestClass#test1",
            "arm64-v8a CtsBar TestClass#test2",
            "arm64-v8a CtsFoo")
        .inOrder();
    assertThat(subPlan.getTfExcludeFilters())
        .containsExactly("arm64-v8a CtsBaz", "arm64-v8a CtsQux TestClass#test3")
        .inOrder();
    assertThat(subPlan.getNonTfIncludeFilters()).containsExactly("MoblyModA");
    assertThat(subPlan.getNonTfExcludeFilters())
        .containsExactly("arm64-v8a MoblyModB TestClass#skip");
  }

  // Helper for generating Entry XML tags
  private String generateEntryXml(
      String abi, String name, String filter, boolean include, boolean isNonTf) {
    String filterType = include ? "include" : "exclude";
    Set<String> attributes = new HashSet<>();
    if (filter != null) {
      attributes.add(String.format(XML_ATTR, filterType, filter));
    }
    if (name != null) {
      attributes.add(String.format(XML_ATTR, "name", name));
    }
    if (abi != null) {
      attributes.add(String.format(XML_ATTR, "abi", abi));
    }
    if (isNonTf) {
      attributes.add(String.format(XML_ATTR, "isNonTf", String.valueOf(isNonTf)));
    }
    return String.format("  <Entry %s/>\n", String.join(" ", attributes));
  }
}
