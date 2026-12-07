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

load("@grpc-java//:java_grpc_library.bzl", "java_grpc_library")
load("@protobuf//bazel:java_proto_library.bzl", "java_proto_library")
load("@protobuf//bazel:proto_library.bzl", "proto_library")

package(
    default_applicable_licenses = ["//:license"],
    default_visibility = [
        "//:deviceinfra_all_pkg",
    ],
)

proto_library(
    name = "settings_proto",
    srcs = ["settings.proto"],
    deps = [
        "@protobuf//:duration_proto",
    ],
)

java_proto_library(
    name = "settings_java_proto",
    deps = [":settings_proto"],
)

proto_library(
    name = "settings_service_proto",
    srcs = ["settings_service.proto"],
    deps = [
        ":settings_proto",
        "@googleapis//google/api:annotations_proto",
    ],
)

java_proto_library(
    name = "settings_service_java_proto",
    deps = [":settings_service_proto"],
)

java_grpc_library(
    name = "settings_service_java_grpc",
    srcs = [":settings_service_proto"],
    deps = [":settings_service_java_proto"],
)
