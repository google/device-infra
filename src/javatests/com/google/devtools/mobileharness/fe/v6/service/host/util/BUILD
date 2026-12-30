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

load("@rules_java//java:java_library.bzl", "java_library")
load("//src/javatests/com/google/devtools/mobileharness/builddefs:junit_test_suites.bzl", "junit_test_suites")

package(
    default_applicable_licenses = ["//:license"],
)

java_library(
    name = "util",
    testonly = 1,
    srcs = glob(["*.java"]),
    deps = [
        "//src/devtools/mobileharness/api/model/proto:device_java_proto",
        "//src/devtools/mobileharness/api/model/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/device:device_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/host:host_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/host:host_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:daemon_statuses",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:device_health_breakdowns",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:host_connectivity_statuses",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:host_types",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:host_version_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:lab_activities",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:lab_server_action_availabilities",
        "//src/javatests/com/google/devtools/mobileharness/builddefs:truth",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_truth_extensions_truth_proto_extension",
        "@maven//:junit_junit",
    ],
)

junit_test_suites(
    name = "gen_tests",
    sizes = [
        "small",
    ],
    deps = [":util"],
)
