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

package com.google.devtools.mobileharness.platform.android.xts.runtime;

import static com.google.common.truth.Truth.assertThat;

import com.google.devtools.mobileharness.platform.android.xts.runtime.XtsTradefedTestModuleResults.ModuleInfo;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public class XtsTradefedTestModuleResultsMonitorTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  // Mock class to mimic Tradefed's MultiMap.
  public static class MockMultiMap<K, V> {
    private final Map<K, List<V>> map = new HashMap<>();

    public void put(K key, V value) {
      map.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
    }

    public List<V> get(K key) {
      return map.get(key);
    }
  }

  // Mock class to mimic Tradefed's IInvocationContext.
  public static class MockInvocationContext {
    private final MockMultiMap<String, String> attributes = new MockMultiMap<>();
    private final String invocationId;

    public MockInvocationContext(String invocationId) {
      this.invocationId = invocationId;
    }

    public String getInvocationId() {
      return invocationId;
    }

    public void addAttribute(String key, String value) {
      attributes.put(key, value);
    }

    public MockMultiMap<String, String> getAttributes() {
      return attributes;
    }
  }

  @Before
  public void setUp() throws Exception {
    XtsTradefedTestModuleResultsMonitor monitor = XtsTradefedTestModuleResultsMonitor.getInstance();
    Field runningInvocationsField =
        XtsTradefedTestModuleResultsMonitor.class.getDeclaredField("runningInvocations");
    runningInvocationsField.setAccessible(true);
    ((Map<?, ?>) runningInvocationsField.get(monitor)).clear();

    Field previousModuleResultsField =
        XtsTradefedTestModuleResultsMonitor.class.getDeclaredField("previousModuleResults");
    previousModuleResultsField.setAccessible(true);
    previousModuleResultsField.set(monitor, null);
  }

  // Mock class to mimic an invocation context that uses a standard Map.
  public static class MapInvocationContext {
    private final Map<String, List<String>> attributes = new HashMap<>();
    private final String invocationId;

    public MapInvocationContext(String invocationId) {
      this.invocationId = invocationId;
    }

    public String getInvocationId() {
      return invocationId;
    }

    public void addAttribute(String key, String value) {
      attributes.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
    }

    public Map<String, List<String>> getAttributes() {
      return attributes;
    }
  }

  @Test
  public void getAttribute_withTradefedMultiMapContext_getsAttributes() throws Exception {
    MockInvocationContext context = new MockInvocationContext("inv-1");
    context.addAttribute("module-id", "test-module-id");

    Method getAttributeMethod =
        XtsTradefedTestModuleResultsMonitor.class.getDeclaredMethod(
            "getAttribute", Object.class, String.class);
    getAttributeMethod.setAccessible(true);

    String moduleId =
        (String)
            getAttributeMethod.invoke(
                XtsTradefedTestModuleResultsMonitor.getInstance(), context, "module-id");

    assertThat(moduleId).isEqualTo("test-module-id");
  }

  @Test
  public void getAttribute_withMapContext_getsAttributes() throws Exception {
    MapInvocationContext context = new MapInvocationContext("inv-2");
    context.addAttribute("module-id", "map-module-id");

    Method getAttributeMethod =
        XtsTradefedTestModuleResultsMonitor.class.getDeclaredMethod(
            "getAttribute", Object.class, String.class);
    getAttributeMethod.setAccessible(true);

    String moduleId =
        (String)
            getAttributeMethod.invoke(
                XtsTradefedTestModuleResultsMonitor.getInstance(), context, "module-id");

    assertThat(moduleId).isEqualTo("map-module-id");
  }

  @Test
  public void getAttribute_noAttributes_returnsEmpty() throws Exception {
    MockInvocationContext context = new MockInvocationContext("inv-3");

    Method getAttributeMethod =
        XtsTradefedTestModuleResultsMonitor.class.getDeclaredMethod(
            "getAttribute", Object.class, String.class);
    getAttributeMethod.setAccessible(true);

    String moduleId =
        (String)
            getAttributeMethod.invoke(
                XtsTradefedTestModuleResultsMonitor.getInstance(), context, "module-id");

    assertThat(moduleId).isEmpty();
  }

  @Test
  public void getInvocationId_returnsInvocationId() {
    MockInvocationContext context = new MockInvocationContext("inv-123");
    assertThat(XtsTradefedTestModuleResultsMonitor.getInvocationId(context)).isEqualTo("inv-123");
  }

  @Test
  public void getInvocationId_nullContext_returnsEmptyString() {
    assertThat(XtsTradefedTestModuleResultsMonitor.getInvocationId(null)).isEmpty();
  }

  @Test
  public void getInvocationId_nullId_returnsHashCode() {
    MockInvocationContext context = new MockInvocationContext(null);
    assertThat(XtsTradefedTestModuleResultsMonitor.getInvocationId(context))
        .isEqualTo(String.valueOf(System.identityHashCode(context)));
  }

  @Test
  public void monitor_tracksModuleProgress() throws Exception {
    XtsTradefedTestModuleResultsMonitor monitor = XtsTradefedTestModuleResultsMonitor.getInstance();

    MockInvocationContext context = new MockInvocationContext("inv-1");
    context.addAttribute("module-id", "test-module-id");

    monitor.onModuleStart(context, "inv-1");
    monitor.onTestRunStarted("inv-1", "run-1", 2);
    monitor.onTestEvent("inv-1", "testStarted", "test-1");
    monitor.onTestEvent("inv-1", "testEnded", "test-1");
    monitor.onTestEvent("inv-1", "testStarted", "test-2");
    monitor.onTestEvent("inv-1", "testFailed", "test-2");

    // Force an update
    java.lang.reflect.Method doUpdateMethod =
        XtsTradefedTestModuleResultsMonitor.class.getDeclaredMethod("doUpdate", Path.class);
    doUpdateMethod.setAccessible(true);

    Path resultsFile = tempFolder.newFile("results.txt").toPath();
    doUpdateMethod.invoke(monitor, resultsFile);

    String content = Files.readString(resultsFile);
    XtsTradefedTestModuleResults results = XtsTradefedTestModuleResults.decodeFromString(content);

    assertThat(results.runningModules()).containsKey("test-module-id");
    ModuleInfo module = results.runningModules().get("test-module-id");
    assertThat(module.id()).isEqualTo("test-module-id");
    assertThat(module.isRunning()).isTrue();
    assertThat(module.testsExpected()).isEqualTo(2);
    assertThat(module.testsCompleted()).isEqualTo(1);
    assertThat(module.testsFailed()).isEqualTo(1);
    assertThat(module.testsPassed()).isEqualTo(0);

    monitor.onTestRunEnded("inv-1", Duration.ofMillis(12345L));
    monitor.onModuleEnd("inv-1");
    doUpdateMethod.invoke(monitor, resultsFile);

    content = Files.readString(resultsFile);
    results = XtsTradefedTestModuleResults.decodeFromString(content);
    module = results.runningModules().get("test-module-id");
    assertThat(module.isRunning()).isFalse();
    assertThat(module.duration()).isEqualTo(Duration.ofMillis(12345L));
  }

  @Test
  public void monitor_mergesResultsFromMultipleInvocations() throws Exception {
    XtsTradefedTestModuleResultsMonitor monitor = XtsTradefedTestModuleResultsMonitor.getInstance();

    // Invocation 1: 1 pass, 1 expected
    MockInvocationContext context1 = new MockInvocationContext("inv-1");
    context1.addAttribute("module-id", "test-module-id");
    monitor.onModuleStart(context1, "inv-1");
    monitor.onTestRunStarted("inv-1", "run-1", 1);
    monitor.onTestEvent("inv-1", "testStarted", "test-1");
    monitor.onTestEvent("inv-1", "testEnded", "test-1");
    monitor.onTestRunEnded("inv-1", Duration.ofSeconds(2));
    monitor.onModuleEnd("inv-1");

    // Invocation 2: 1 fail, 2 expected (total)
    MockInvocationContext context2 = new MockInvocationContext("inv-2");
    context2.addAttribute("module-id", "test-module-id");
    monitor.onModuleStart(context2, "inv-2");
    monitor.onTestRunStarted("inv-2", "run-1", 1);
    monitor.onTestEvent("inv-2", "testStarted", "test-2");
    monitor.onTestEvent("inv-2", "testFailed", "test-2");
    // test-2 not ended yet in this invocation
    monitor.onTestRunEnded("inv-2", Duration.ofSeconds(3));
    monitor.onModuleEnd("inv-2");

    // Force an update
    Method doUpdateMethod =
        XtsTradefedTestModuleResultsMonitor.class.getDeclaredMethod("doUpdate", Path.class);
    doUpdateMethod.setAccessible(true);

    Path resultsFile = tempFolder.newFile("results_merged.txt").toPath();
    doUpdateMethod.invoke(monitor, resultsFile);

    String content = Files.readString(resultsFile);
    XtsTradefedTestModuleResults results = XtsTradefedTestModuleResults.decodeFromString(content);

    // Should only contain 1 module-id entry (the merged one)
    assertThat(results.runningModules()).hasSize(1);
    assertThat(results.runningModules()).containsKey("test-module-id");

    ModuleInfo mergedModule = results.runningModules().get("test-module-id");
    assertThat(mergedModule.id()).isEqualTo("test-module-id");
    assertThat(mergedModule.isRunning()).isFalse();
    assertThat(mergedModule.testsExpected()).isEqualTo(2);
    assertThat(mergedModule.testsCompleted()).isEqualTo(1); // Only test-1 ended
    assertThat(mergedModule.testsFailed()).isEqualTo(1); // test-2 failed
    assertThat(mergedModule.testsPassed()).isEqualTo(1); // test-1 passed
    assertThat(mergedModule.duration()).isEqualTo(Duration.ofSeconds(5)); // 2s + 3s
  }

  @Test
  public void monitor_ignoresBypassedModuleWithoutTestRunStarted() throws Exception {
    XtsTradefedTestModuleResultsMonitor monitor = XtsTradefedTestModuleResultsMonitor.getInstance();
    Path resultsFile = tempFolder.getRoot().toPath().resolve("results_bypassed.txt");

    // Bypassed module: testModuleStarted -> testModuleEnded with no testRunStarted.
    MockInvocationContext bypassedContext = new MockInvocationContext("inv-1");
    bypassedContext.addAttribute("module-id", "arm64-v8a CtsCarHostTestCases");
    monitor.onModuleStart(bypassedContext, "inv-1");
    monitor.onModuleEnd("inv-1");

    invokeDoUpdate(monitor, resultsFile);
    assertThat(Files.exists(resultsFile)).isFalse();

    // Normal module with a real test run.
    MockInvocationContext normalContext = new MockInvocationContext("inv-1");
    normalContext.addAttribute("module-id", "arm64-v8a CtsUsbTests");
    monitor.onModuleStart(normalContext, "inv-1");
    monitor.onTestRunStarted("inv-1", "arm64-v8a CtsUsbTests", 1);
    monitor.onTestEvent("inv-1", "testStarted", "test-1");
    monitor.onTestEvent("inv-1", "testEnded", "test-1");
    monitor.onTestRunEnded("inv-1", Duration.ofSeconds(2));
    monitor.onModuleEnd("inv-1");

    invokeDoUpdate(monitor, resultsFile);

    XtsTradefedTestModuleResults results =
        XtsTradefedTestModuleResults.decodeFromString(Files.readString(resultsFile));
    assertThat(results.runningModules().keySet()).containsExactly("arm64-v8a CtsUsbTests");
    ModuleInfo normalModule = results.runningModules().get("arm64-v8a CtsUsbTests");
    assertThat(normalModule.isRunning()).isFalse();
    assertThat(normalModule.testsExpected()).isEqualTo(1);
    assertThat(normalModule.testsPassed()).isEqualTo(1);
    assertThat(normalModule.duration()).isEqualTo(Duration.ofSeconds(2));
  }

  @Test
  public void monitor_doesNotReportRunningModuleBeforeTestRunStarted() throws Exception {
    XtsTradefedTestModuleResultsMonitor monitor = XtsTradefedTestModuleResultsMonitor.getInstance();
    Path resultsFile = tempFolder.getRoot().toPath().resolve("results_before_run.txt");

    // Invocation 1 starts a module that has not yet called testRunStarted (e.g., evaluating
    // ModuleController or preflight check).
    MockInvocationContext pendingContext = new MockInvocationContext("inv-1");
    pendingContext.addAttribute("module-id", "arm64-v8a CtsPendingModule");
    monitor.onModuleStart(pendingContext, "inv-1");

    invokeDoUpdate(monitor, resultsFile);
    assertThat(Files.exists(resultsFile)).isFalse();

    // Invocation 2 starts a real module and calls testRunStarted.
    MockInvocationContext runningContext = new MockInvocationContext("inv-2");
    runningContext.addAttribute("module-id", "arm64-v8a CtsRunningModule");
    monitor.onModuleStart(runningContext, "inv-2");
    monitor.onTestRunStarted("inv-2", "arm64-v8a CtsRunningModule", 3);

    invokeDoUpdate(monitor, resultsFile);

    XtsTradefedTestModuleResults results =
        XtsTradefedTestModuleResults.decodeFromString(Files.readString(resultsFile));
    assertThat(results.runningModules().keySet()).containsExactly("arm64-v8a CtsRunningModule");
    assertThat(results.runningModules().get("arm64-v8a CtsRunningModule").isRunning()).isTrue();
    assertThat(results.runningModules().get("arm64-v8a CtsRunningModule").testsExpected())
        .isEqualTo(3);

    // Pending module ends without starting a test run and stays omitted.
    monitor.onModuleEnd("inv-1");
    invokeDoUpdate(monitor, resultsFile);

    results = XtsTradefedTestModuleResults.decodeFromString(Files.readString(resultsFile));
    assertThat(results.runningModules().keySet()).containsExactly("arm64-v8a CtsRunningModule");
  }

  @Test
  public void monitor_tracksZeroTestModuleWithTestRunStarted() throws Exception {
    XtsTradefedTestModuleResultsMonitor monitor = XtsTradefedTestModuleResultsMonitor.getInstance();
    Path resultsFile = tempFolder.getRoot().toPath().resolve("results_zero_tests.txt");

    MockInvocationContext emptyRunContext = new MockInvocationContext("inv-1");
    emptyRunContext.addAttribute("module-id", "arm64-v8a CtsEmptyTestCases");
    monitor.onModuleStart(emptyRunContext, "inv-1");
    monitor.onTestRunStarted("inv-1", "arm64-v8a CtsEmptyTestCases", 0);

    invokeDoUpdate(monitor, resultsFile);

    XtsTradefedTestModuleResults results =
        XtsTradefedTestModuleResults.decodeFromString(Files.readString(resultsFile));
    assertThat(results.runningModules().keySet()).containsExactly("arm64-v8a CtsEmptyTestCases");
    ModuleInfo module = results.runningModules().get("arm64-v8a CtsEmptyTestCases");
    assertThat(module.isRunning()).isTrue();
    assertThat(module.testsExpected()).isEqualTo(0);

    monitor.onTestRunEnded("inv-1", Duration.ofMillis(100L));
    monitor.onModuleEnd("inv-1");

    invokeDoUpdate(monitor, resultsFile);

    results = XtsTradefedTestModuleResults.decodeFromString(Files.readString(resultsFile));
    assertThat(results.runningModules().keySet()).containsExactly("arm64-v8a CtsEmptyTestCases");
    module = results.runningModules().get("arm64-v8a CtsEmptyTestCases");
    assertThat(module.isRunning()).isFalse();
    assertThat(module.testsExpected()).isEqualTo(0);
    assertThat(module.testsCompleted()).isEqualTo(0);
    assertThat(module.duration()).isEqualTo(Duration.ofMillis(100L));
  }

  @Test
  public void monitor_ignoresBypassedShardForSameModuleId() throws Exception {
    XtsTradefedTestModuleResultsMonitor monitor = XtsTradefedTestModuleResultsMonitor.getInstance();
    Path resultsFile = tempFolder.newFile("results_sharded_bypass.txt").toPath();

    // Invocation 1 completes the module normally.
    MockInvocationContext completedContext = new MockInvocationContext("inv-1");
    completedContext.addAttribute("module-id", "arm64-v8a CtsShardedModule");
    monitor.onModuleStart(completedContext, "inv-1");
    monitor.onTestRunStarted("inv-1", "arm64-v8a CtsShardedModule", 2);
    monitor.onTestEvent("inv-1", "testStarted", "test-1");
    monitor.onTestEvent("inv-1", "testEnded", "test-1");
    monitor.onTestEvent("inv-1", "testStarted", "test-2");
    monitor.onTestEvent("inv-1", "testEnded", "test-2");
    monitor.onTestRunEnded("inv-1", Duration.ofSeconds(4));
    monitor.onModuleEnd("inv-1");

    // Invocation 2 starts the same module but never calls testRunStarted (e.g., bypassed or
    // preflight-skipped shard). Even if doUpdate runs mid-module, it must not flip isRunning back
    // to true.
    MockInvocationContext bypassedShardContext = new MockInvocationContext("inv-2");
    bypassedShardContext.addAttribute("module-id", "arm64-v8a CtsShardedModule");
    monitor.onModuleStart(bypassedShardContext, "inv-2");

    invokeDoUpdate(monitor, resultsFile);

    XtsTradefedTestModuleResults results =
        XtsTradefedTestModuleResults.decodeFromString(Files.readString(resultsFile));
    assertThat(results.runningModules().keySet()).containsExactly("arm64-v8a CtsShardedModule");
    ModuleInfo module = results.runningModules().get("arm64-v8a CtsShardedModule");
    assertThat(module.isRunning()).isFalse();
    assertThat(module.testsExpected()).isEqualTo(2);
    assertThat(module.testsPassed()).isEqualTo(2);
    assertThat(module.duration()).isEqualTo(Duration.ofSeconds(4));

    monitor.onModuleEnd("inv-2");
    invokeDoUpdate(monitor, resultsFile);

    results = XtsTradefedTestModuleResults.decodeFromString(Files.readString(resultsFile));
    module = results.runningModules().get("arm64-v8a CtsShardedModule");
    assertThat(module.isRunning()).isFalse();
    assertThat(module.testsExpected()).isEqualTo(2);
    assertThat(module.testsPassed()).isEqualTo(2);
    assertThat(module.duration()).isEqualTo(Duration.ofSeconds(4));
  }

  @Test
  public void monitor_ignoresNullRunName() throws Exception {
    XtsTradefedTestModuleResultsMonitor monitor = XtsTradefedTestModuleResultsMonitor.getInstance();
    Path resultsFile = tempFolder.getRoot().toPath().resolve("results_null_run.txt");

    // Null runName as the only run: module stays omitted both while running and after ending.
    MockInvocationContext bypassedContext = new MockInvocationContext("inv-1");
    bypassedContext.addAttribute("module-id", "arm64-v8a CtsNullRunModule");
    monitor.onModuleStart(bypassedContext, "inv-1");
    monitor.onTestRunStarted("inv-1", null, 5);

    invokeDoUpdate(monitor, resultsFile);
    assertThat(Files.exists(resultsFile)).isFalse();

    monitor.onModuleEnd("inv-1");

    invokeDoUpdate(monitor, resultsFile);
    assertThat(Files.exists(resultsFile)).isFalse();

    // Null runName after a real run is ignored without throwing or changing expected test count.
    MockInvocationContext mixedContext = new MockInvocationContext("inv-1");
    mixedContext.addAttribute("module-id", "arm64-v8a CtsMixedNullRunModule");
    monitor.onModuleStart(mixedContext, "inv-1");
    monitor.onTestRunStarted("inv-1", "arm64-v8a CtsMixedNullRunModule", 1);
    monitor.onTestEvent("inv-1", "testStarted", "test-1");
    monitor.onTestEvent("inv-1", "testEnded", "test-1");
    monitor.onTestRunEnded("inv-1", Duration.ofMillis(200L));
    monitor.onTestRunStarted("inv-1", null, 2);
    monitor.onModuleEnd("inv-1");

    invokeDoUpdate(monitor, resultsFile);

    XtsTradefedTestModuleResults results =
        XtsTradefedTestModuleResults.decodeFromString(Files.readString(resultsFile));
    assertThat(results.runningModules().keySet())
        .containsExactly("arm64-v8a CtsMixedNullRunModule");
    ModuleInfo module = results.runningModules().get("arm64-v8a CtsMixedNullRunModule");
    assertThat(module.isRunning()).isFalse();
    assertThat(module.testsExpected()).isEqualTo(1);
    assertThat(module.testsCompleted()).isEqualTo(1);
    assertThat(module.testsPassed()).isEqualTo(1);
    assertThat(module.duration()).isEqualTo(Duration.ofMillis(200L));
  }

  private static void invokeDoUpdate(XtsTradefedTestModuleResultsMonitor monitor, Path resultsFile)
      throws Exception {
    Method doUpdateMethod =
        XtsTradefedTestModuleResultsMonitor.class.getDeclaredMethod("doUpdate", Path.class);
    doUpdateMethod.setAccessible(true);
    doUpdateMethod.invoke(monitor, resultsFile);
  }
}
