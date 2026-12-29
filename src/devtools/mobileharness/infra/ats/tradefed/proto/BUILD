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

load("@protobuf//bazel:java_proto_library.bzl", "java_proto_library")
load("@protobuf//bazel:proto_library.bzl", "proto_library")

package(
    default_applicable_licenses = ["//:license"],
    default_visibility = [
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/incremental:__pkg__",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/result/report:__subpackages__",
        "//src/java/com/google/devtools/mobileharness/infra/ats/console/util/tradefed:__subpackages__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/common:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/console/result/incremental:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/console/result/report:__subpackages__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/console/util/result:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/console/util/tradefed:__subpackages__",
        "//src/javatests/com/google/devtools/mobileharness/platform/android/xts/suite/retry:__pkg__",
    ],
)

proto_library(
    name = "record_proto",
    srcs = [
        "build_info.proto",
        "configuration_description.proto",
        "invocation_context.proto",
        "metric_measurement.proto",
        "test_record.proto",
    ],
    deps = [
        "@protobuf//:any_proto",
        "@protobuf//:timestamp_proto",
    ],
)

java_proto_library(
    name = "record_java_proto",
    deps = [":record_proto"],
)
