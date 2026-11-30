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

package com.google.wireless.qa.mobileharness.shared.constant;

/** Mobile Harness property name constants. */
@SuppressWarnings("InterfaceWithOnlyStatics")
public interface PropertyName {

  /** Mobile Harness job property name constants. */
  enum Job implements PropertyName {
    /** The actual user LDAP rather than run_as. */
    ACTUAL_USER,

    /** The job allocation fails after start_timeout is reached. */
    ALLOCATION_FAIL_AFTER_START_TIMEOUT,

    /** Whether to allow restricted data. */
    ALLOW_RESTRICTED_DATA,

    /** The build id. */
    BUILD_ID,

    /** The changelist number. */
    CL,

    CLIENT_HOSTNAME,

    /** Client type. Examples: moscar_native_executor, mobile_test_bin, olc. */
    CLIENT_TYPE,

    CLIENT_VERSION,

    DEVICE_PROVIDER,

    /** Execution mode (lower case of ExecModeUtil.getModeName()). */
    EXEC_MODE,

    /** Name of the job property that contains the first test allocation time in seconds. */
    FIRST_TEST_ALLOCATION_TIME_SEC,

    /**
     * True indicates that another associated job of this job has an allocation, so the start
     * timeout and diagnostic report of this job will be disabled.
     */
    HAS_ASSOCIATED_ALLOCATION,

    /** True to indicate that the job contains plugins not from verifiable sources. */
    HAS_INSECURE_PLUGIN,

    /** True to indicate that the job contains insecure MPM plugins. */
    HAS_INSECURE_MPM_PLUGIN,

    /** Whether the job is resumable. */
    IS_RESUMABLE,

    /**
     * If this is true, the job will use run_as as the impersonate user when impersonation is
     * supported.
     */
    IMPERSONATE_RUN_AS,

    /** The job access account. */
    JOB_ACCESS_ACCOUNT,

    /** The MHFE link for the job. */
    JOB_LINK_IN_MHFE,

    /** Whether the job is manually aborted. */
    MANUALLY_ABORTED,

    /** The reason of the job abort. */
    JOB_ABORT_REASON,

    /** The master spec. */
    MASTER_SPEC,

    /** The pre-run job time in milliseconds. */
    PRE_RUN_JOB_TIME_MS,

    /** The repeat runs for the job. Only present when --repeat_runs (or RETRY_LEVEL=ALL) is set. */
    REPEAT_RUNS,

    /** The run as user. */
    RUN_AS,

    /** Session id. */
    SESSION_ID,

    /** Sponge link of test. */
    SPONGE_LINK_OF_TEST,

    /** Sponge labels. */
    SPONGE_LABELS,

    // The streamz label for the job. */
    STREAMZ_LABEL,

    /** The trace id for the job. */
    TRACE_ID,

    /** Whether upload runfiles to CNS. */
    UPLOAD_RUNFILES,

    /** The root path of the uploaded runfiles. */
    UPLOAD_RUNFILES_ROOT_PATH,

    /** The root path of the uploaded genfiles. */
    UPLOAD_GENFILES_ROOT_PATH,

    /**
     * Whether the job encountered an uncaught job-level error before shutting down running tests.
     *
     * <p>Value type is boolean.
     */
    _HAS_JOB_LEVEL_ERROR,

    /** Whether it is a resumed job from a previous interrupted one */
    _IS_RESUMED_JOB,

    /** The parameters to be recorded from mobile_test macro to the job creation. */
    _PARAM_STATS,

    /** ResultStore link of test. */
    RESULT_STORE_LINK_OF_TEST,

    /** ResultStore GCP project ID of test. */
    RESULT_STORE_PROJECT_ID;

    /** Gateway service property name constants in the job level. */
    public enum Gateway implements PropertyName {
      /**
       * If multiple jobs in the same gateway session sharing the same blaze_target or same job
       * name, set this index to distinguish these jobs. This property started with prefix '_' so it
       * won't be shown in sponge.
       */
      _DUPLICATE_JOB_INDEX,
    }
  }

  /** Mobile Harness test property name constants. */
  enum Test implements PropertyName {
    /** The actual user to run the test. */
    ACTUAL_USER,

    /**
     * The deep-dive classification of allocation failure. The value is the name of the allocation
     * failure error ids.
     */
    ALLOCATION_FAILURE_CLASSIFICATION,

    /**
     * Only available in Remote Mode. This is the epoch time when a test successfully allocated a
     * device. For b/71722259.
     */
    ALLOCATION_RECEIVED_EPOCH_MS,

    /**
     * Only available in Remote Mode. This is the epoch time when a pending test is firstly reported
     * to Master. For b/71722259.
     */
    ALLOCATION_REQUESTED_EPOCH_MS,

    /**
     * Recording the duration between the test starting and the test getting allocation in
     * milliseconds.
     */
    ALLOCATION_TIME_MS,

    /**
     * Recording the duration between the test starting and the test getting allocation in seconds.
     */
    ALLOCATION_TIME_SEC,

    /** The epoch time when the video recording of the AndroidEmulatorVideoDecorator starts. */
    ANDROID_EMULATOR_VIDEO_DECORATOR_VIDEO_START_EPOCH_MS,

    /** The epoch time when the video recording of the AndroidEmulatorVideoDecorator stops. */
    ANDROID_EMULATOR_VIDEO_DECORATOR_VIDEO_STOP_EPOCH_MS,

    /** The epoch time when the video recording of the AndroidHdVideoDecorator starts. */
    ANDROID_HD_VIDEO_DECORATOR_VIDEO_START_EPOCH_MS,

    /** Android instrumentation test method repeat times. */
    ANDROID_INST_TEST_METHOD_REPEAT_TIMES,

    /** The epoch time when the Android Robo test execution ends. */
    ANDROID_ROBO_TEST_TEST_END_EPOCH_MS,

    /** The epoch time when the Android Robo test execution starts. */
    ANDROID_ROBO_TEST_TEST_START_EPOCH_MS,

    /** Whether the test runs in MH container mode. Value type is boolean. */
    CONTAINER_MODE,

    /** The epoch time when the test execution is completed and the device is released. */
    DEVICE_DONE_EPOCH_MS,

    /** The comma separated string of device ids to indicate devices order in the this test. */
    DEVICE_ID_LIST,

    /**
     * Only available in Remote Mode. This is the duration the device is occupied for this test.
     * NOTE: DO NOT depend on this property in MOSS to calculate the device usage duration because
     * in most cases MOSS data is updated before this property is set. See b/374686395 for more
     * details.
     */
    DEVICE_USAGE_DURATION_MS,

    /** The id of the device which runs the test. */
    DIMENSION_ID,

    /** The hostname of the physical DUT allocated to run the test. */
    DUT_NAME,

    /** Execution mode (lower case of ExecModeUtil.getModeName()). */
    EXEC_MODE,

    /** The test id who initiates this test. */
    FOREGOING_TEST_ID,

    /** The result (name()) of the test who initiates this retry test. */
    FOREGOING_TEST_RESULT,

    /** Boolean. True to indicate that any retries after this test will be halted. */
    HALT_RETRY,

    /** Boolean. True to indicate that the test has user specified UTP configs (e.g., plugins). */
    HAS_USER_UTP_CONFIG,

    /**
     * Present to indicate that hybrid UTP mode will be forcibly disabled for the test.
     *
     * <p>Its value should be a {@code InfraIncompatibleReason}'s lowercase name.
     */
    HYBRID_UTP_FORCIBLY_DISABLE,

    /** The current UTP mode. */
    HYBRID_UTP_MODE,

    /** Whether the test can pass in hybrid UTP mode after disabling. */
    HYBRID_UTP_PASS_AFTER_DISABLE,

    /**
     * Reasons why the test can not run in hybrid UTP mode.
     *
     * <p>Its value is a sorted concatenated string, in which each part is a formatted lowercase
     * {@code IncompatibleReason} with context and the delimiter is "{@code ;}".
     */
    HYBRID_UTP_SUMMARY_INCOMPATIBLE_REASON,

    /** The runner used to run the test. */
    IOS_RUNNER,

    /** Whether the test attempt is the final one. */
    IS_FINAL_ATTEMPT,

    /** The local path of the test gen file dir of the lab side (local) test runner. */
    LAB_TEST_GEN_FILE_DIR,

    /**
     * Present to indicate that device preRunTest and postRunTest will be forcibly disabled for the
     * {@code com.google.devtools.mobileharness.infra.controller.test.local.LocalTestFlow}.
     */
    LOCAL_TEST_DISABLE_DEVICE_PRE_RUN_POST_RUN,

    /** The epoch time when the UTP driver test execution ends. */
    MH_UTP_DRIVER_TEST_END_EPOCH_MS,

    /** The epoch time when the UTP driver test execution starts. */
    MH_UTP_DRIVER_TEST_START_EPOCH_MS,

    /**
     * The name of the test property which indicates that the current test is non-passing, but will
     * trigger a retry and get pass. Values of this test property: true or null.
     */
    NONPASSING_BEFORE_RETRY_PASS,

    /**
     * Present to indicate that preRunTest of NoOpDevice has been called.
     *
     * <p>ONLY used in {@code
     * com.google.devtools.deviceinfra.host.utrs.controller.testrunner.backend
     * .UtrsHtrApiIntegrationTest}.
     */
    NO_OP_DEVICE_PRE_RUN_TEST_CALLED,

    /**
     * Present to indicate that postRunTest of NoOpDevice has been called.
     *
     * <p>ONLY used in {@code
     * com.google.devtools.deviceinfra.host.utrs.controller.testrunner.backend
     * .UtrsHtrApiIntegrationTest}.
     */
    NO_OP_DEVICE_POST_RUN_TEST_CALLED,

    /**
     * Whether the test ended with no {@code TestEndedEvent} known to have been posted, as when the
     * process running it died. A plugin closes on {@code JobEndEvent} any per-test record for that
     * started run that has not been closed since. Value type is boolean.
     */
    NO_TEST_ENDED_EVENT,

    /** The time it takes to fetch the artifact from the Android Build. */
    OXYGEN_CF_FETCH_ARTIFACT_TIME_MS,

    /** The time it takes to launch the CVD. */
    OXYGEN_CF_LAUNCH_CVD_TIME_MS,

    /**
     * The name of the test property which indicates that one of the Oxygen devices we leased is
     * prewarmed.
     */
    OXYGEN_DEVICE_IS_PREWARMED,

    /**
     * The name of the test property which indicates the virtualization type of this Oxygen test.
     */
    OXYGEN_VIRTUALIZATION_TYPE,

    /**
     * The name of the test property which indicates whether the Oxygen device was leased
     * successfully.
     */
    OXYGEN_LEASE_SUCCESS,

    /**
     * The name of the test property which indicates that the current test is pass after a
     * non-passing attempt. Values of this test property: true or null.
     */
    PASS_AFTER_RETRY,

    /**
     * Only present in remote-mode tests. Execution time between execute() invocation and
     * postRunTest() of the remote test runner in milliseconds.
     */
    REMOTE_EXECUTION_TIME_MS,

    /**
     * Only present in remote-mode tests, delay time between start() and execute() of the test
     * runner on lab server side in milliseconds.
     */
    REMOTE_START_DELAY_MS,

    /**
     * Only present in remote-mode and container-mode tests. Time it takes to setup test engine in
     * milliseconds.
     */
    REMOTE_TEST_ENGINE_SETUP_TIME_MS,

    /**
     * Only present when --repeat_runs (or RETRY_LEVEL=ALL) is set. It should be within [0,
     * REPEAT_RUNS).
     */
    REPEAT_INDEX,

    /** Invocation ID of the ResultDB invocation. */
    RESULTDB_INVOCATION_ID,

    /** Update token of the ResultDB invocation. */
    RESULTDB_UPDATE_TOKEN,

    /** Root invocation ID of the ResultDB root invocation. */
    RESULTDB_ROOT_INVOCATION_ID,

    /** Root work unit ID of the ResultDB root invocation. */
    RESULTDB_ROOT_WORK_UNIT_ID,

    /** Update token of the ResultDB root invocation and root work unit. */
    RESULTDB_ROOT_UPDATE_TOKEN,

    /** Work unit ID of the ResultDB work unit. */
    RESULTDB_WORK_UNIT_ID,

    /** Update token of the ResultDB work unit. */
    RESULTDB_WORK_UNIT_UPDATE_TOKEN,

    /** Whether the test-level ResultDB invocation has been finalized. */
    RESULTDB_TEST_INVOCATION_FINALIZED,

    /** Whether the test-level ResultDB work unit has been finalized. */
    RESULTDB_TEST_WORK_UNIT_FINALIZED,

    /** Whether the test-level ResultDB artifacts have been uploaded. */
    RESULTDB_TEST_ARTIFACTS_UPLOADED,

    /** Whether the test-level ResultDB test results have been uploaded. */
    RESULTDB_TEST_RESULTS_UPLOADED,

    /** Whether the test is started because a forgoing container-mode test fails. */
    RETRY_AFTER_CONTAINER_FAILS,

    /** Whether the test is started because a forgoing sandbox-mode test fails. */
    RETRY_AFTER_SANDBOX_FAILS,

    /**
     * Whether the test fails with
     * AndroidErrorId.ANDROID_PKG_MNGR_UTIL_INSTALLATION_FAILED_NO_VALID_UID_ASSIGNED.
     */
    RETRY_AFTER_NO_VALID_UID_ASSIGNED,

    /**
     * Retry index. Only count valid attempts.
     *
     * <p>If the test has no retry, the RETRY_INDEX is null. Otherwise, it starts from 0. E.g., the
     * second attempt with 1 previous valid attempt is the first retry and its retry index is 1.
     */
    RETRY_INDEX,

    /**
     * The name of the test property indicates that the current test is a retry run. The property
     * value will be the brief reason.
     */
    RETRY_REASON,

    /** The ID of another new test, when the current test is retried by the new test. */
    RETRY_TEST_ID,

    /** RoboViz link of test. */
    ROBOVIZ_LINK_OF_TEST,

    /** Whether the test runs with retry test targets. */
    RUN_WITH_RETRY_TEST_TARGETS,

    /** Whether the test runs in MH sandbox mode. Value type is boolean. */
    SANDBOX_MODE,

    /** Session id of the test. Value type is string. */
    SESSION_ID,

    /** The total number of shards for test sharding. */
    SHARD_COUNT,

    /** The index of the current shard. */
    SHARD_INDEX,

    /** Delay time between start() and execute() of the test runner in milliseconds. */
    START_DELAY_MS,

    /** The MHFE link for the test. */
    TEST_LINK_IN_MHFE,

    /** Whether the test is unstarted. Value type is boolean. */
    UNSTARTED_TEST,

    /** The root path of the uploaded test gen files. */
    UPLOAD_GENFILES_ROOT_PATH,

    /**
     * The current UTP mode. Values are in:
     * //depot/google3/java/com/google/devtools/mobileharness/infra/controller/test/local/utp/common/UtpMode.java.
     */
    UTP_MODE,

    /**
     * Whether the information of the test is volatile and may be modified by other tests or the job
     * after itself ends, and the modified information also needs to be uploaded to storage service.
     * Value type is boolean, by default is false.
     */
    VOLATILE_TEST_INFO_AFTER_TEST_ENDS,

    /**
     * Count of drain timeout retry attempts in this job shown in sponge starting with '_' so sponge
     * can make it invisible http://b/169158354.
     */
    _DRAIN_TIMEOUT_RETRY_ATTEMPTS,

    /**
     * id of MH HaTS survey shown in sponge starting with '_' so sponge can make it invisible
     * http://b/169158354
     */
    _HATS_SURVEY_ID_FOR_MH,

    /**
     * trigger id of MH HaTS survey shown in sponge starting with '_' so sponge can make it
     * invisible http://b/169158354
     */
    _HATS_TRIGGER_ID_FOR_MH,

    /** If the UTRS is running in DM process. */
    _IS_RUN_IN_DM,

    /** Locator of test engine stub. */
    _TEST_ENGINE_LOCATOR;

    /**
     * Name prefix of the test property that contains the decorator run time in milliseconds.
     *
     * <p>Should fill with the decorator name.
     */
    public static final String PREFIX_DECORATOR_RUN_TIME_MS = "decorator_run_time_ms_";

    /**
     * Test property prefix of the primary device dimensions.
     *
     * <p>For example: dimension_host_name
     */
    public static final String PREFIX_DIMENSION = "dimension_";

    /** Test property prefix for MH file transfer. */
    public static final String PREFIX_FILE_TRANSFER = "mh_ft_";

    /** Test property prefix for MH flash result. */
    public static final String PREFIX_FLASH_RESULT = "flash_result_";

    /** Same as {@link #PREFIX_DIMENSION} only for tests with multiple subdevices. */
    public static final String PREFIX_SUBDEVICE_DIMENSION = "dimension_subdevice_";

    /**
     * Test property prefix for reasons why a device/driver/decorator can not run in hybrid UTP
     * mode.
     *
     * <p>The prefix should be followed with a converter name prefix.
     *
     * <p>Its value is a sorted concatenated string, in which each part is a formatted lowercase
     * {@code IncompatibleReason} without context and the delimiter is "{@code ;}".
     */
    public static final String PREFIX_HYBRID_UTP_DETAILED_INCOMPATIBLE_REASON =
        "hybrid_utp_detailed_incompatible_reason_";

    /** Whether the file resolve is skipped for one tag. */
    public static final String PREFIX_FILE_SKIP_RESOLVE = "file_skip_resolve_";

    /** Whether the file is resolved lazily for one tag. */
    public static final String PREFIX_FILE_LAZY_RESOLVE = "file_lazy_resolve_";

    /**
     * Test property prefix for client-internal state excluded from Lab Server RPC sync.
     *
     * <p>Applies only to {@code TestInfo} properties ({@code JobInfo} properties are still
     * forwarded on kick-off). Properties with this prefix are not sent to the lab server on test
     * kick-off and are ignored if returned from the lab server. Prefixed with {@code _} so Sponge
     * hides it if a test ends without client-side teardown.
     */
    public static final String PREFIX_CLIENT_INTERNAL = "_mh_client_internal_";

    /** Returns whether {@code propertyName} is a client-internal test property. */
    public static boolean isClientInternal(String propertyName) {
      return propertyName.startsWith(PREFIX_CLIENT_INTERNAL);
    }

    /** Gateway service property name constants. */
    public enum Gateway implements PropertyName {

      /** The ID of the session of Gateway. */
      GATEWAY_SESSION,

      /** The MH Gateway client. */
      GATEWAY_CLIENT_NAME,
    }

    /** Mobly test property name constants. */
    public enum MoblyTest implements PropertyName {
      /** Whether the Mobly command is successful. */
      IS_MOBLY_COMMAND_SUCCESS,
    }

    /** Moreto test property name constants. */
    public enum Moreto implements PropertyName {

      /** Driver init time in ms. */
      DRIVER_INIT_TIME_MS,

      /** Driver run time in ms. */
      DRIVER_RUN_TIME_MS,

      /** Driver end time in ms. */
      DRIVER_END_TIME_MS,

      /** The name of Moreto device location. */
      MORETO_DEVICE_LOCATION,

      /** Prefix name of Moreto user location. */
      MORETO_USER_LOCATION,

      /** Prefix name of Moreto Remote control latency in ms. */
      MORETO_LATENCY
    }

    /** AndroidInstrumentation driver property name constants. */
    public enum AndroidInstrumentation implements PropertyName {

      /** Android instrumentation install apk time in sec. */
      ANDROID_INSTRUMENTATION_INSTALL_APK_TIME_SEC,

      /** Android instrumentation install apk time in milliseconds. */
      ANDROID_INSTRUMENTATION_INSTALL_APK_TIME_MS,

      /** Android instrumentation execution time in sec. */
      ANDROID_INSTRUMENTATION_EXECUTION_TIME_SEC,

      /** Android instrumentation execution time in milliseconds. */
      ANDROID_INSTRUMENTATION_EXECUTION_TIME_MS,

      /** The extra options that Android instrumentation will pass to the test */
      ANDROID_INSTRUMENTATION_EXTRA_OPTIONS,

      /** Test specific Android instrumentation test arguments. */
      TEST_SPECIFIC_TEST_ARGS,

      /**
       * Store the ';' separated filenames of instrumentation logs (relative to
       * TestInfo.getGenFileDir) for Android instrumentation test.
       */
      ANDROID_INSTRUMENTATION_LOG_FILENAMES,

      /** The epoch time when the Android instrumentation test execution ends. */
      ANDROID_INSTRUMENTATION_TEST_END_EPOCH_MS,

      /** The epoch time when the Android instrumentation test execution starts. */
      ANDROID_INSTRUMENTATION_TEST_START_EPOCH_MS,

      /** Android instrumentation shard index for uniform sharding. */
      ANDROID_INSTRUMENTATION_SHARD_INDEX,

      /** Android instrumentation shard count for uniform sharding. */
      ANDROID_INSTRUMENTATION_SHARD_COUNT,

      /**
       * A fully-qualified test case class name, or className#methodName to specify only one method
       * of the class, or a comma separated list of them, which is used for one shard in Android
       * Instrumentation smart sharding.
       */
      ANDROID_INSTRUMENTATION_SMART_SHARD_TEST_NAMES,

      /**
       * Legacy comma-separated list of test targets (package.class#method) to retry. Kept for
       * backward compatibility with older Lab Servers; prefer {@link
       * #ANDROID_INSTRUMENTATION_RETRY_TEST_TARGET_LIST}.
       *
       * <p>TODO: baisheng - Remove this property once all labs migrate to the new property.
       */
      ANDROID_INSTRUMENTATION_RETRY_TEST_TARGETS,

      /** A JSON array of test targets (package.class#method) to retry. */
      ANDROID_INSTRUMENTATION_RETRY_TEST_TARGET_LIST,

      /** Android instrumentation check retry test targets time in milliseconds. */
      ANDROID_INSTRUMENTATION_CHECK_RETRY_TEST_TARGETS_TIME_MS,
    }

    /** AndroidFlashstationDecorator property name constants. */
    public enum AndroidFlashstationDecorator implements PropertyName {
      /** Whether the test is using the V4 Build API. */
      ENABLE_V4_BUILD_API,

      /** Whether the test is using the MH flashstation key. */
      USE_MH_FLASHSTATION_KEY,

      /** Whether the test is using the MH flashstation key illegally. */
      USE_MH_FLASHSTATION_KEY_ILLEGALLY,

      /** The project ID retrieved from the key file. */
      FLASHSTATION_PROJECT_ID,

      /** The client email retrieved from the key file. */
      FLASHSTATION_CLIENT_EMAIL,

      /** The OAuth2 access token for Flashstation authentication. */
      FLASHSTATION_ACCESS_TOKEN,
    }

    /** AndroidSetPropDecorator property name constants. */
    public enum AndroidSetPropDecorator implements PropertyName {

      /** The extra Android device properties to be set before running test. */
      ANDROID_SET_PROP_DECORATOR_EXTRA_PROPERTIES
    }

    /** AndroidAndIosAccountDecorator property name constants. */
    public enum AndroidAndIosAccountDecorator implements PropertyName {
      /** The status of validating a list of Google accounts. */
      ACCOUNT_VALIDATION_STATUS,

      /** Error message for validation failure */
      ACCOUNT_VALIDATION_FAILURE_ERROR_MESSAGE,

      /** Error adding account using LST form TestaccountService */
      ADD_ACCOUNT_USING_LST_FROM_TAS_ERROR_MESSAGE,

      /** Missing LST or Obfuscated GaiaID or both the test properties */
      TEST_PROPERTY_FOR_LST_OR_OBFUSCATED_GAIA_ID_MISSING,

      /** LST and Obfuscated GaiaID mismatch */
      TAS_LST_AND_OBFUSCATED_GAIA_ID_MISMATCH
    }

    /** AndroidAccountDecorator property name constants. */
    public enum AndroidAccountDecorator implements PropertyName {

      /** Comma separated email addresses of the Google accounts to set on the device. */
      ANDROID_ACCOUNT_DECORATOR_EMAILS,

      /** Comma separated passwords of given accounts in the order of given accounts in emails. */
      ANDROID_ACCOUNT_DECORATOR_PASSWORDS,

      /** Comma separated LSTs from TestaccountService of accounts in order of emails. */
      ANDROID_ACCOUNT_DECORATOR_LSTS_FROM_TAS,

      /** Comma-separated obfuscated Gaia IDs of accounts in order of emails. */
      ANDROID_ACCOUNT_DECORATOR_OBFUSCATED_GAIA_IDS,

      /** Comma separated auth code of given accounts in the order of given accounts in emails. */
      ANDROID_ACCOUNT_DECORATOR_AUTHCODES,
    }

    /** AndroidHdVideoDecorator property name constants. */
    public enum AndroidHdVideoDecorator implements PropertyName {
      /** Start time of recording the (first) video. */
      ANDROID_HD_VIDEO_DECORATOR_VIDEO_START_EPOCH_MS,
    }

    /** AndroidRoboTest property name constants. */
    public enum AndroidRoboTest implements PropertyName {
      /** Start time of the Robo test. */
      ANDROID_ROBO_TEST_TEST_START_EPOCH_MS,
      /** End time of the Robo test. */
      ANDROID_ROBO_TEST_TEST_END_EPOCH_MS,
    }

    /** AndroidTestLoopTest property name constants. */
    public enum AndroidTestLoopTest implements PropertyName {
      /** End time of the scenario testing in AndroidTestLoopTest. */
      ANDROID_TEST_LOOP_TEST_END_EPOCH_MS,

      /** Start time of the scenario testing in AndroidTestLoopTest. */
      ANDROID_TEST_LOOP_TEST_START_EPOCH_MS,

      /** Failure message of the scenario testing in AndroidTestLoopTest. */
      ANDROID_TEST_LOOP_FAILURE_MESSAGE,
    }

    /** IosGoogleAccountDecorator property name constants. */
    public enum IosGoogleAccountDecorator implements PropertyName {

      /** Comma separated email addresses of the Google accounts to set on the device. */
      IOS_GOOGLE_ACCOUNT_DECORATOR_EMAILS,

      /** Comma separated passwords of given accounts in the order of given accounts in emails. */
      IOS_GOOGLE_ACCOUNT_DECORATOR_PASSWORDS,

      /** Comma separated LSTs of given accounts in the order of given accounts in emails. */
      IOS_GOOGLE_ACCOUNT_DECORATOR_LSTS_FROM_TAS,

      /**
       * Comma separated Obfuscated GaiaId of given accounts in the order of given accounts in
       * emails.
       */
      IOS_GOOGLE_ACCOUNT_DECORATOR_OBFUSCATED_GAIA_IDS,
    }

    /** iOS Passcode property name constants. */
    public enum IosPasscode implements PropertyName {
      /** Whether the decide has been set a passcode or not. */
      DEVICE_PASSCODE_SET,
      /** The path to unlock toke file. */
      DEVICE_PASSCODE_TOKEN_FILE_PATH,
    }

    /** iOS test property name constants. */
    public enum IosTest implements PropertyName {
      /** The signing identity of the test bundle/app under test. */
      TEST_SIGNING_IDENTITY,
      /** Whether the job uses shared lab Google device for testing. */
      USE_SHARED_LAB_GOOGLE_DEVICE,
    }

    /** iOS app information property names. */
    public enum IosAppInfo implements PropertyName {
      /**
       * Property name prefix of version code. Will append bundle id (replaced '.' with '_') after
       * it.
       */
      VERSION_CODE_,

      /**
       * Property name prefix of version name. Will append bundle id (replaced '.' with '_') after
       * it.
       */
      VERSION_NAME_,
    }

    /** Lab property name constants. */
    public enum Lab implements PropertyName {}

    /** Battery test property name constants. */
    public enum Battery implements PropertyName {
      /** Duration property of the test */
      BATTERY_TEST_DURATION,

      /** Sample number. */
      BATTERY_TEST_SAMPLE,

      /** Average current consumption property of the test. */
      BATTERY_TEST_AVERAGE_CONSUMPTION,

      /** Highest peak current of the test. */
      BATTERY_TEST_HIGHEST_PEAK,

      /** Average voltage property of the test. */
      BATTERY_TEST_AVERAGE_VOLTAGE,

      /** Highest peak voltage of the test. */
      BATTERY_TEST_PEAK_VOLTAGE,

      /** Average power consumption of the test. */
      BATTERY_TEST_AVERAGE_POWER,

      /** Highest power consumption of the test. */
      BATTERY_TEST_PEAK_POWER,

      /** Lowest power consumption of the test. */
      BATTERY_TEST_LOWEST_POWER,

      /** Stddev of power consumption of the test. */
      BATTERY_TEST_STDDEV_POWER,

      /** Original array of power consumption. */
      BATTERY_TEST_POWER_ITERATIONS,

      /** Average power consumption of all iterations in the test. */
      BATTERY_TEST_POWER_ITERATIONS_AVERAGE,

      /** Stddev of power consumption of all iterations in the test. */
      BATTERY_TEST_POWER_ITERATIONS_STDDEV,

      /** Iteration number in the test. */
      BATTERY_TEST_POWER_ITERATIONS_NUMBER,

      /** Average CPU system time of all iterations in the test. */
      BATTERY_TEST_CPU_SYSTEM_TIME_ITERATIONS_AVERAGE,

      /** Stddev of CPU system time of all iterations in the test. */
      BATTERY_TEST_CPU_SYSTEM_TIME_ITERATIONS_STDDEV,

      /** Average CPU user time of all iterations in the test. */
      BATTERY_TEST_CPU_USER_TIME_ITERATIONS_AVERAGE,

      /** Stddev of CPU user time of all iterations in the test. */
      BATTERY_TEST_CPU_USER_TIME_ITERATIONS_STDDEV,

      /** Average full wakelock count of all iterations in the test. */
      BATTERY_TEST_FULL_WAKELOCK_COUNT_ITERATIONS_AVERAGE,

      /** Stddev of full wakelock count of all iterations in the test. */
      BATTERY_TEST_FULL_WAKELOCK_COUNT_ITERATIONS_STDDEV,

      /** Average partial wakelock count of all iterations in the test. */
      BATTERY_TEST_PARTIAL_WAKELOCK_COUNT_ITERATIONS_AVERAGE,

      /** Stddev of partial wakelock count of all iterations in the test. */
      BATTERY_TEST_PARTIAL_WAKELOCK_COUNT_ITERATIONS_STDDEV,

      /** Original array of cpu user time. */
      BATTERY_TEST_CPU_USER_TIME,

      /** Original array of cpu system time. */
      BATTERY_TEST_CPU_SYSTEM_TIME,

      /** Average WIFI received data of all iterations in the test. */
      BATTERY_TEST_WIFI_RX_AVERAGE,

      /** Stddev of WIFI received data of all iterations in the test. */
      BATTERY_TEST_WIFI_RX_STDDEV,

      /** Average WIFI transmitted data of all iterations in the test. */
      BATTERY_TEST_WIFI_TX_AVERAGE,

      /** Stddev of WIFI transmitted data of all iterations in the test. */
      BATTERY_TEST_WIFI_TX_STDDEV,

      /** Original array of WIFI received bytes. */
      BATTERY_TEST_WIFI_RX,

      /** Original array of WIFI transmitted bytes. */
      BATTERY_TEST_WIFI_TX,

      /** Additional Monsoon monitoring command timeout. */
      ADDITIONAL_MONSOON_MONITORING_TIMEOUT_MS,
    }

    /** Apk information property names. */
    public enum ApkInfo implements PropertyName {
      /**
       * Property name prefix of version code. Will append package name (replaced '.' with '_')
       * after it.
       */
      VERSION_CODE_,

      /**
       * Property name prefix of version name. Will append package name (replaced '.' with '_')
       * after it.
       */
      VERSION_NAME_,

      /**
       * Property name prefix of apk size. Will append package name (replaced '.' with '_') after
       * it.
       */
      APK_SIZE_,

      /**
       * Main package name. To tell system health push lib which package the default measurements
       * belongs to.
       */
      MAIN_PACKAGE_NAME,

      /**
       * Property name. To tell the installation process whether to skip GmsCore compatibility check
       * of the given apks. It is the map of the apk file name and the footprinter of the file
       * content.
       */
      GMSCORE_APKS_SKIP_COMPATIBILITY_CHECK,
    }

    /** App info property name constants. */
    public enum AppInfo implements PropertyName {
      /**
       * The id of app under test. For Android, it is build package name. For iOS, it is bundle id.
       */
      AUT_ID,
    }

    /** Moscar property name constants. */
    public enum Moscar implements PropertyName {
      /** Name of the job property which stores the sponge invocation info. */
      SPONGE_LINK_OF_TEST,
      /** Name of the job property which stores the ID of the Moscar V1 project. */
      MOSCAR_V1_PROJECT_ID,
    }

    /** Dashboard property name constants. */
    public enum Dashboard implements PropertyName {
      /** Name of the test property which stores the file path needed by the exception dashboard. */
      EXCEPTION_STACK_FILE,
      /**
       * Name of the test property which stores the file paths needed by the performance dashboard.
       */
      PERFORMANCE_ANNOTATED_FILES,
    }

    /** Test runner benchmark property name constants. */
    public enum TestRunnerBenchmark implements PropertyName {
      /** SciMark 2.0 score of a MH test runner benchmark test. */
      MH_TR_BENCHMARK_CPU_SCIMARK2_SCORE,
    }

    /** AndroidSetWifiDecorator property name constants. */
    public enum AndroidSetWifiDecorator implements PropertyName {
      /** Name of the device property for the default wifi ssid. */
      DEFAULT_WIFI_SSID,
      /** Name of the device property for the default wifi psk. */
      DEFAULT_WIFI_PSK,
    }

    /** ACID test property name constants. */
    public enum Acid implements PropertyName {
      /** scrcpy server port. */
      MH_ACID_SCRCPY_PORT,

      /** RTC server port. */
      MH_ACID_WEB_RTC_PORT,

      /** USB port */
      MH_ACID_USB_PORT,

      /** CloudRPC endpoint for RTC proxy server. */
      MH_RTC_CLOUD_RPC_PROXY_ENDPOINT,

      /** Device USB address. */
      MH_USB_ADDRESS,

      /** gRPC TPC proxy server port. */
      MH_DATA_PROXY_PORT
    }

    /** UtpDriver property name constants. */
    public enum UtpDriver implements PropertyName {

      /**
       * UTP command timeout configuration for UtpDriver.
       *
       * <p>The format of the timeout value is defined by ISO-8601 same as the output format of
       * java.time.Duration.toString().
       *
       * <p>This property is optional. When it is not present, UTP driver will use the timeout value
       * from the original count down timer of MH test info.
       */
      MH_UTP_DRIVER_UTP_COMMAND_TIMEOUT,

      /**
       * The working dir of UTP command.
       *
       * <p>This property is optional. When it is not present, UTP driver will use working directory
       * from utpRunnerPath.
       */
      MH_UTP_DRIVER_UTP_COMMAND_WORKING_DIR,

      /**
       * The path of UTP launcher binary file.
       *
       * <p>This property is optional. When it is not present, UTP driver will use a fixed file path
       * defined in UtpDriver.java.
       */
      MH_UTP_DRIVER_UTP_LAUNCHER_BINARY_FILE,

      /**
       * The path of UTP main binary file.
       *
       * <p>This property is optional. When it is not present, UTP driver will use a fixed file path
       * defined in UtpDriver.java.
       */
      MH_UTP_DRIVER_UTP_MAIN_BINARY_FILE,

      /** Exitcode of UTP runner. Format: integer. */
      MH_UTP_DRIVER_UTP_EXITCODE,

      /** Boolean field, indicating whether we need to save the command into TestInfo. */
      MH_UTP_DRIVER_NEED_COMMAND,

      /**
       * Command executed in UTP driver.
       *
       * <p>Format: The Base64 encoder result of com.google.devtools.mobileharness.infra.controller
       * .test.local.utp.CommandStringProto.CommandString.
       */
      MH_UTP_DRIVER_UTP_COMMAND,

      /** Start time of the UTP test. */
      MH_UTP_DRIVER_TEST_START_EPOCH_MS,

      /** End time of the UTP test. */
      MH_UTP_DRIVER_TEST_END_EPOCH_MS,
    }

    /** AdhocTestbedDriver property name constants. */
    public enum AdhocTestbedDriver implements PropertyName {
      /** Whether the TestInfo is for a adhoc testbed sub device. */
      IS_ADHOC_TESTBED_SUB_DEVICE,
    }

    /** DefaultSpongeTreeGenerator property name constants. */
    public enum DefaultSpongeTreeGenerator implements PropertyName {
      /** Whether to omit the test info from Sponge. */
      OMIT_FROM_SPONGE,
    }

    /** AndroidGmsCoreFetcherPlugin property name constants. */
    public enum AndroidGmsCoreFetcherPlugin implements PropertyName {
      /** The path from where to download the GMS APK. */
      GMS_APK_PATH,
      /** The time it took to fetch the GMS APK, in milliseconds. */
      GMS_APK_FETCH_MS,
      /** Whether the GMS APK was downloaded from L-Space. */
      GMS_DOWNLOADED_FROM_LSPACE,
    }
  }

  /** Tenant device config property name constants. */
  public enum TenantConfig implements PropertyName {
    /** The tenant ID associated with the tenant device config. */
    TENANT_CONFIG_ID,
    /** The UUID of the tenant device config. */
    TENANT_CONFIG_UUID,
    /** The path to the source file that generated the tenant device config. */
    TENANT_CONFIG_SOURCE_PATH,
  }
}
