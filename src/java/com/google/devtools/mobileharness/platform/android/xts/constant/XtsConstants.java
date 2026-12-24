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

package com.google.devtools.mobileharness.platform.android.xts.constant;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import java.util.regex.Pattern;

/** Constants for xTS tests. */
public class XtsConstants {

  /**
   * List of Tradefed exception keywords indicating that an invocation failed early before or during
   * module execution (e.g. device unavailable, runtime error, target setup failure).
   */
  public static final ImmutableList<String> FATAL_TRADEFED_ERROR_KEYWORDS =
      ImmutableList.of(
          // Subclasses of DeviceNotAvailableException (checked HarnessException):
          "DeviceNotAvailableException",
          "DeviceUnresponsiveException",
          "DeviceDisconnectedException",
          // Other checked HarnessException subclasses:
          "TargetSetupError",
          "BuildError",
          "ConfigurationException",
          // Subclasses of unchecked HarnessRuntimeException:
          "DeviceRuntimeException",
          "NoDeviceException",
          "FatalHostError",
          "HarnessRuntimeException");

  public static final String TRADEFED_TESTS_PASSED = "tradefed_tests_passed";
  public static final String TRADEFED_TESTS_FAILED = "tradefed_tests_failed";
  public static final String TRADEFED_TESTS_DONE = "tradefed_tests_done";
  public static final String TRADEFED_TESTS_TOTAL = "tradefed_tests_total";
  public static final String TRADEFED_JOBS_PASSED = "tradefed_jobs_passed";
  public static final String TRADEFED_JOBS_HAS_RESULT_FILE = "tradefed_jobs_has_result_file";

  /** Test message constants used for the monitoring of Tradefed test module results. */
  public static final String MODULE_RESULTS_TEST_MESSAGE_NAMESPACE = "mh:ats:test_module_results";

  public static final String MODULE_RESULTS_TEST_MESSAGE_TYPE = "progress_report";
  public static final String MODULE_RESULTS_TEST_MESSAGE_KEY = "test_module_results";

  public static final String TRADEFED_OUTPUT_FILE_NAME = "xts_tf_output.log";

  /** A MH test property key of TF invocation dir name. */
  public static final String TRADEFED_INVOCATION_DIR_NAME = "tf_inv_dir_name";

  public static final String TRADEFED_INVOCATION_DIR_NAME_PREFIX = "inv_";

  /**
   * A MH test property key of TF runtime info file path.
   *
   * <p>Use {@linkplain
   * com.google.devtools.mobileharness.platform.android.xts.runtime.XtsTradefedRuntimeInfoFileUtil
   * XtsTradefedRuntimeInfoFileUtil} to read its content.
   */
  public static final String TRADEFED_RUNTIME_INFO_FILE_PATH = "tf_runtime_info_file_path";

  public static final String TRADEFED_RUNTIME_INFO_FILE_NAME = "tf_runtime_info";

  /**
   * A MH test property key of TF test module results file name.
   *
   * <p>Use {@linkplain
   * com.google.devtools.mobileharness.platform.android.xts.runtime.XtsTradefedTestModuleResultsMonitor
   * XtsTradefedTestModuleResultsMonitor} to read its content.
   */
  public static final String TRADEFED_TEST_MODULE_RESULTS_FILE_NAME = "tf_test_module_results";

  public static final String INVOCATION_SUMMARY_FILE_NAME = "invocation_summary.txt";

  /** A MH job property key to indicate whether Mobly resultstore upload is enabled. */
  public static final String IS_MOBLY_RESULTSTORE_UPLOAD_ENABLED =
      "is_mobly_resultstore_upload_enabled";

  /** A MH job property key to indicate whether xTS dynamic download is enabled. */
  public static final String IS_XTS_DYNAMIC_DOWNLOAD_ENABLED = "is_xts_dynamic_download_enabled";

  /** A MH job property key to indicate whether system-vendor reuse (SVR) is enabled. */
  public static final String IS_SYSTEM_VENDOR_REUSE_ENABLED = "is_system_vendor_reuse_enabled";

  /** The CTS-SVR test plan name. */
  public static final String CTS_SVR_TEST_PLAN = "cts-svr";

  /** The Tradefed test plan name for NOOP runs. */
  public static final String NOOP_TEST_PLAN = "util/timewaster";

  /** The job type of xTS jobs. */
  public static final String XTS_JOB_NAME = "xts_job_name";

  /** The job name of dynamic download xTS job. */
  public static final String DYNAMIC_MCTS_JOB_NAME = "MCTS";

  /** The job name of static xTS job. */
  public static final String STATIC_XTS_JOB_NAME = "STATIC_XTS";

  /** The job name of xTS setup job. */
  public static final String SETUP_JOB_NAME = "SETUP";

  /** The job name of xTS teardown job. */
  public static final String TEARDOWN_JOB_NAME = "TEARDOWN";

  /**
   * MH test property key for the a tradefed test's filtered expanded module names (e.g. arm64-v8a
   * CtsBatteryHealthTestCases).
   */
  public static final String TRADEFED_FILTERED_EXPANDED_MODULES_FOR_TEST_PROPERTY_KEY =
      "tradefed_filtered_expanded_modules_for_test";

  /**
   * MH test or job property key for the dynamic download test modules (comma-separated).
   *
   * <p>Set as a test property by {@code MctsDynamicDownloadPlugin} after downloading {@code
   * mcts_test_list.txt}, and propagated as a job property onto both {@link #STATIC_XTS_JOB_NAME}
   * and {@link #DYNAMIC_MCTS_JOB_NAME} jobs by {@code XtsJobCreator} so {@code XtsRunStrategy}
   * splits test cases with the same module list used for job routing.
   */
  public static final String XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY =
      "xts_dynamic_download_test_modules";

  /**
   * MH test property key set by the dynamic MCTS setup job to indicate whether the device under
   * test has any preloaded Mainline modules ({@code "true"}/{@code "false"}). Consumers use this to
   * decide whether a dynamic MCTS test job is needed; when absent, consumers must assume {@code
   * true} (i.e. do not skip) to avoid silently dropping MCTS coverage.
   */
  public static final String XTS_DYNAMIC_DOWNLOAD_HAS_PRELOADED_MAINLINE_MODULES_PROPERTY_KEY =
      "xts_dynamic_download_has_preloaded_mainline_modules";

  public static final Pattern RESULT_ZIP_FILENAME_PATTERN =
      Pattern.compile("^\\d{4}\\.\\d{2}\\.\\d{2}_\\d{2}\\.\\d{2}\\.\\d{2}\\.\\d{3}_\\d{4}\\.zip$");

  /** A pattern that matches a test class entry in Mobly test listing. */
  public static final Pattern MOBLY_TEST_CLASS_PATTERN =
      Pattern.compile("==========> (\\w+) <==========");

  public static final String XTS_FINAL_TEST_LOG_DIR_PROPERTY_KEY = "xts_final_test_log_dir";

  /** Name of the incremental result store dir under a session result dir. */
  public static final String INCREMENTAL_STORE_DIR_NAME = "incremental";

  /**
   * Name of the invocation record file in a per-job incremental result store dir (written by AOSP
   * Tradefed's {@code IncrementalProtoResultReporter}).
   */
  public static final String INCREMENTAL_INVOCATION_FILE_NAME = "invocation.pb";

  /**
   * Name of the completion marker file in a per-job incremental result store dir (written by AOSP
   * Tradefed's {@code IncrementalProtoResultReporter}).
   */
  public static final String INCREMENTAL_COMPLETE_FILE_NAME = "complete.pb";

  /** Name of the retry baseline report file in a session incremental result store dir. */
  public static final String INCREMENTAL_BASELINE_FILE_NAME = "baseline.pb";

  /** Name of the Console session metadata file in a session incremental result store dir. */
  public static final String INCREMENTAL_SESSION_METADATA_FILE_NAME = "session_metadata.pb";

  /**
   * Name of the Console session completion marker file in a session incremental result store dir.
   */
  public static final String INCREMENTAL_SESSION_END_FILE_NAME = "session_end.pb";

  /**
   * Invocation context attribute key for the planned modules and unit counts.
   *
   * <p>Keep in sync with AOSP Tradefed's {@code
   * com.android.tradefed.testtype.suite.ITestSuite.PLANNED_MODULES}; no automated cross-repo sync
   * guard exists, so any future key rename must preserve backward-compatible read support.
   */
  public static final String PLANNED_MODULES_ATTR = "planned-modules";

  /**
   * Module invocation context attribute key for the number of completed test units.
   *
   * <p>Keep in sync with AOSP Tradefed's {@code
   * com.android.tradefed.testtype.suite.ITestSuite.MODULE_UNITS_RUN}; no automated cross-repo sync
   * guard exists, so any future key rename must preserve backward-compatible read support.
   */
  public static final String MODULE_UNITS_RUN_ATTR = "module-units-run";

  /** Lowercase xTS types declaring the Tradefed incremental result reporter. */
  public static final ImmutableSet<String> INCREMENTAL_RESULT_REPORTING_XTS_TYPES =
      ImmutableSet.of("cts");

  private XtsConstants() {}
}
