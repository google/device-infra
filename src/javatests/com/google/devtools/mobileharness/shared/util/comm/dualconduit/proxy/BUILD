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

load("@rules_java//java:defs.bzl", "java_library", "java_test")

package(default_applicable_licenses = ["//:license"])

java_library(
    name = "fake_state_channel",
    testonly = 1,
    srcs = ["FakeStateChannel.java"],
    deps = [
        "//src/java/com/google/devtools/mobileharness/shared/util/time:sleeper",
        "//src/javatests/com/google/devtools/mobileharness/builddefs:truth",
        "@grpc-java//core",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_errorprone_error_prone_annotations",
    ],
)

java_test(
    name = "DialerChannelWatcherTest",
    srcs = ["DialerChannelWatcherTest.java"],
    deps = [
        ":fake_state_channel",
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/dualconduit/proxy",
        "//src/java/com/google/devtools/mobileharness/shared/util/time:sleeper",
        "//src/javatests/com/google/devtools/mobileharness/builddefs:truth",
        "@grpc-java//core",
        "@maven//:junit_junit",
        "@maven//:org_mockito_mockito_core",
    ],
)

java_test(
    name = "ReverseProxiedServerTest",
    srcs = ["ReverseProxiedServerTest.java"],
    deps = [
        ":fake_state_channel",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/proto:dual_conduit_java_proto",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/proto:dual_conduit_service_java_grpc",
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/dualconduit/proxy",
        "//src/java/com/google/devtools/mobileharness/shared/util/time:sleeper",
        "//src/javatests/com/google/devtools/mobileharness/builddefs:truth",
        "//src/javatests/com/google/devtools/mobileharness/shared/util/junit/rule:capture_logs",
        "@grpc-java//context",
        "@grpc-java//core",
        "@grpc-java//core:inprocess",
        "@grpc-java//stub",
        "@maven//:com_google_guava_guava",
        "@maven//:junit_junit",
        "@maven//:org_mockito_mockito_core",
    ],
)
