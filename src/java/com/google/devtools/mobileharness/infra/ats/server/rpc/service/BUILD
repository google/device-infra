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

package(
    default_applicable_licenses = ["//:license"],
    default_visibility = [
        "//src/java/com/google/devtools/mobileharness/infra/ats/server:__pkg__",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/controller:__subpackages__",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/rpc:__subpackages__",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/storage:__subpackages__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/server:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/server/controller:__subpackages__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/server/rpc:__subpackages__",
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/server/storage:__subpackages__",
    ],
)

java_library(
    name = "ats_service_exception",
    srcs = ["AtsServiceException.java"],
    deps = [
        "@grpc-java//core",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "ats_grpc_invoker",
    srcs = ["AtsGrpcInvoker.java"],
    deps = [
        ":ats_service_exception",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@grpc-java//core",
        "@grpc-java//stub",
    ],
)

java_library(
    name = "ats_settings_service",
    srcs = ["AtsSettingsServiceImpl.java"],
    deps = [
        ":ats_grpc_invoker",
        ":ats_service_exception",
        "//src/devtools/mobileharness/infra/ats/server/proto:settings_java_proto",
        "//src/devtools/mobileharness/infra/ats/server/proto:settings_service_java_grpc",
        "//src/devtools/mobileharness/infra/ats/server/proto:settings_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/controller/settings:default_file_cleaner_settings",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/storage:ats_settings_store",
        "@grpc-java//stub",
        "@maven//:com_google_errorprone_error_prone_annotations",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
        "@maven//:javax_inject_jsr330_api",
        "@protobuf//:protobuf_java_util",
    ],
)
