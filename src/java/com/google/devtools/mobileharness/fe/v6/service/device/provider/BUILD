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
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/device:__subpackages__",
    ],
)

java_library(
    name = "provider",
    srcs = [
        "CloudFileTransferStubProvider.java",
        "DeviceOpsStubProvider.java",
        "DeviceTestHistoryProvider.java",
        "NoOpDeviceOpsStubProvider.java",
        "NoOpDeviceTestHistoryProvider.java",
        "NoOpRunningTestInfoProvider.java",
        "RunningTestInfoProvider.java",
    ],
    visibility = [
        "//java/com/google/devtools/mobileharness/fe/v6/service:__subpackages__",
        "//javatests/com/google/devtools/mobileharness/fe/v6/service:__subpackages__",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service:__subpackages__",
        "//src/javatests/com/google/devtools/mobileharness/fe/v6/service:__subpackages__",
    ],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/device:device_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/infra/lab/rpc/stub:device_ops",
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/filetransfer/cloud/rpc/stub:cloud_file_transfer_stub",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "oss_device_ops_stub_provider",
    srcs = ["OssDeviceOpsStubProvider.java"],
    visibility = [
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared:__pkg__",
        "//src/javatests/com/google/devtools/mobileharness/fe/v6/service/device/provider:__pkg__",
    ],
    deps = [
        ":provider",
        "//src/devtools/mobileharness/api/model/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/query/proto:filter_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/common/metrics/stability/rpc:exception",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:lab_info_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/infra/client/api/util/stub:stub_utils",
        "//src/java/com/google/devtools/mobileharness/infra/lab/rpc/stub:device_ops",
        "//src/java/com/google/devtools/mobileharness/infra/lab/rpc/stub/grpc:device_ops_grpc_stub",
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/stub:channel_factory",
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/stub:channel_manager",
        "//src/java/com/google/wireless/qa/mobileharness/lab/proto:device_ops_serv_java_proto",
        "@grpc-java//context",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)
