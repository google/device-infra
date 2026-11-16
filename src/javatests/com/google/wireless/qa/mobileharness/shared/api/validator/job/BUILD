# Copyright 2022 Google LLC
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#    https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#

load("@rules_java//java:defs.bzl", "java_library")
load("//src/javatests/com/google/devtools/mobileharness/builddefs:junit_test_suites.bzl", "junit_test_suites")

package(
    default_applicable_licenses = ["//:license"],
    default_testonly = 1,
)

java_library(
    name = "job",
    srcs = glob(["*.java"]),
    deps = [
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "//src/java/com/google/devtools/mobileharness/api/model/job/in",
        "//src/java/com/google/devtools/mobileharness/infra/controller/scheduler/model/job/in:device_requirements",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/spec:android_install_mainline_modules_decorator_spec",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/spec:mobly_aosp_test_spec",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/spec:tradefed_test_spec",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_cdp_decorator_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_desktop_ota_update_decorator_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_emulator_video_decorator_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_install_mainline_modules_decorator_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_lab_test_support_settings_decorator_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_logcat_monitoring_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_network_activity_logging_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_reverse_usb_tethering_decorator_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_robo_test_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_runtime_stats_decorator_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_set_wifi_decorator_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:android_test_loop_test_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:mobly_aosp_test_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/validator/job:tradefed_test_job_validator",
        "//src/java/com/google/wireless/qa/mobileharness/shared/model/job",
        "//src/java/com/google/wireless/qa/mobileharness/shared/model/job/in",
        "//src/java/com/google/wireless/qa/mobileharness/shared/model/job/in/spec",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto:job_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_desktop_ota_update_decorator_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_emulator_video_decorator_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_lab_test_support_settings_decorator_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_logcat_monitoring_decorator_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_network_activity_logging_decorator_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_reverse_usb_tethering_decorator_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_robo_test_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_runtime_stats_decorator_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_set_wifi_decorator_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:android_test_loop_test_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:job_spec_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto/spec:tradefed_test_spec_java_proto",
        "//src/javatests/com/google/devtools/mobileharness/builddefs:truth",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_testparameterinjector_test_parameter_injector",
        "@maven//:junit_junit",
        "@maven//:org_mockito_mockito_core",
        "@protobuf//:protobuf_java",
        "@protobuf//:protobuf_java_util",
    ],
)

junit_test_suites(
    name = "gen_tests",
    sizes = [
        "small",
    ],
    deps = [":job"],
)
