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
    name = "ats_server_tests",
    srcs = glob(["*Test.java"]),
    deps = [
        "//src/devtools/mobileharness/infra/ats/server/proto:settings_java_proto",
        "//src/devtools/mobileharness/infra/ats/server/proto:settings_service_java_grpc",
        "//src/devtools/mobileharness/infra/ats/server/proto:settings_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server:ats_server_lib",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/controller/settings:default_file_cleaner_settings",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/storage:annotations",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/storage:ats_settings_store",
        "//src/java/com/google/devtools/mobileharness/shared/util/database:database_connections",
        "//src/java/com/google/devtools/mobileharness/shared/util/time:time_utils",
        "//src/javatests/com/google/devtools/mobileharness/builddefs:truth",
        "@grpc-java//core",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_inject_guice",
        "@maven//:junit_junit",
    ],
)

junit_test_suites(
    name = "gen_tests",
    sizes = [
        "small",
    ],
    deps = [
        ":ats_server_tests",
    ],
)
