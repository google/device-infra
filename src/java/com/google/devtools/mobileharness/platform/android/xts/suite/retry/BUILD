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

package(default_applicable_licenses = ["//:license"])

java_library(
    name = "previous_result_loader",
    srcs = ["PreviousResultLoader.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/infra/ats/common:__pkg__",
        "//src/java/com/google/devtools/mobileharness/infra/ats/common/jobcreator:__pkg__",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite/subplan:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/common:__subpackages__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/console/controller/sessionplugin:__subpackages__",
        "//src/javatests/com/google/devtools/mobileharness/platform/android/xts/suite:__subpackages__",
    ],
    deps = [
        ":retry_command_line_args_preserver",
        ":retry_result_merger_helper",
        "//src/devtools/mobileharness/infra/ats/common/proto:session_request_info_java_proto",
        "//src/devtools/mobileharness/infra/ats/console/result/proto:incremental_session_metadata_java_proto",
        "//src/devtools/mobileharness/infra/ats/console/result/proto:report_java_proto",
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "//src/java/com/google/devtools/mobileharness/infra/ats/common:session_request_info_util",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/command/parser:command_line_parser",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/incremental:incremental_result_converter",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/incremental:incremental_session_metadata_util",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/report:compatibility_report_parser",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/report:compatibility_report_util",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/report:test_result_proto_util",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/xml:xml_constants",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/util/result:result_lister_helper",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/constant:xts_constants",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite:suite_common",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "//src/java/com/google/devtools/mobileharness/shared/util/file/local",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "//src/java/com/google/devtools/mobileharness/shared/util/shell",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "retry_generator",
    srcs = ["RetryGenerator.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/infra/ats/common/jobcreator:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/common/jobcreator:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/platform/android/xts/suite/retry:__pkg__",
    ],
    deps = [
        ":previous_result_loader",
        ":retry_args",
        "//src/devtools/mobileharness/infra/ats/common/proto:xts_common_java_proto",
        "//src/devtools/mobileharness/infra/ats/console/result/proto:report_java_proto",
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite:suite_test_filter",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite/subplan:sub_plan",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite/subplan:sub_plan_helper",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "retry_command_line_args_preserver",
    srcs = ["RetryCommandLineArgsPreserver.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/infra/ats/common/jobcreator:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/common/jobcreator:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/platform/android/xts/suite/retry:__pkg__",
    ],
    deps = [
        "//src/devtools/mobileharness/infra/ats/common/proto:session_request_info_java_proto",
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/command/parser:command_line_parser",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite:module_arg",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "//src/java/com/google/devtools/mobileharness/shared/util/shell",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "retry_args",
    srcs = ["RetryArgs.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/infra/ats/common/jobcreator:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/common/jobcreator:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/platform/android/xts/suite/retry:__pkg__",
    ],
    deps = [
        "//src/devtools/mobileharness/infra/ats/common/proto:xts_common_java_proto",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite:suite_test_filter",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "retry_result_helper",
    srcs = ["RetryResultHelper.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite/subplan:__pkg__",
    ],
    deps = [
        "//src/devtools/mobileharness/infra/ats/console/result/proto:report_java_proto",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/common:test_status",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite:suite_test_filter",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "retry_report_log_merger",
    srcs = ["RetryReportLogMerger.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/infra/ats/common:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/platform/android/xts/suite/retry:__pkg__",
    ],
    deps = [
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "//src/java/com/google/devtools/mobileharness/shared/util/file/local",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_code_gson_gson",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "retry_result_merger_helper",
    srcs = ["RetryResultMergerHelper.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/infra/ats/common:__pkg__",
        "//src/java/com/google/devtools/mobileharness/infra/ats/common/jobcreator:__pkg__",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite/retry:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/platform/android/xts/suite/retry:__pkg__",
    ],
    deps = [
        "//src/devtools/mobileharness/infra/ats/console/result/proto:report_java_proto",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/report:compatibility_report_util",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/xml:xml_constants",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/common/util:abi_util",
        "//src/java/com/google/devtools/mobileharness/shared/util/flags",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "retry_report_merger",
    srcs = ["RetryReportMerger.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/infra/ats/common:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/common:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/platform/android/xts/suite/retry:__pkg__",
    ],
    deps = [
        ":previous_result_loader",
        ":retry_args",
        ":retry_generator",
        ":retry_result_merger_helper",
        "//src/devtools/mobileharness/infra/ats/common/proto:xts_common_java_proto",
        "//src/devtools/mobileharness/infra/ats/console/result/proto:report_java_proto",
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite/subplan:sub_plan",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "//src/java/com/google/devtools/mobileharness/shared/util/flags",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "retry_stats_helper",
    srcs = ["RetryStatsHelper.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/suite:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/platform/android/xts/suite:__pkg__",
    ],
    deps = [
        "//src/devtools/mobileharness/infra/ats/console/result/proto:report_java_proto",
        "//src/java/com/google/devtools/mobileharness/platform/android/xts/common:test_status",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "@maven//:com_google_guava_guava",
    ],
)
