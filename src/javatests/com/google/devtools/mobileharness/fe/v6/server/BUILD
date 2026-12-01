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
    name = "tests",
    testonly = 1,
    srcs = glob(["*.java"]),
    deps = [
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/server:annotations",
        "//src/java/com/google/devtools/mobileharness/fe/v6/server:oss_fe_server_lib",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/admin:admin_service_module",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config:ats_config_service_module",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config:config_service_module",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/device:device_service_module",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host:host_service_module",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/job",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search:search_service_module",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/session",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared:oss_stubs",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/test",
        "//src/java/com/google/devtools/mobileharness/fe/v6/shared/util/concurrent:oss_executor_module",
        "//src/java/com/google/devtools/mobileharness/infra/master/rpc/stub:lab_info",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_inject_guice",
        "@maven//:junit_junit",
        "@maven//:org_mockito_mockito_core",
    ],
)

junit_test_suites(
    name = "gen_tests",
    sizes = [
        "small",
    ],
    deps = [":tests"],
)
