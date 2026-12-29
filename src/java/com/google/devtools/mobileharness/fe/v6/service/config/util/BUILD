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

package(
    default_applicable_licenses = ["//:license"],
    default_visibility = ["//src/devtools/mobileharness/fe/v6:visibility"],
)

java_library(
    name = "config_converter",
    srcs = ["ConfigConverter.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:basic_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/model/proto:device_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/common:common_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
    ],
)

java_library(
    name = "config_util",
    srcs = ["ConfigUtil.java"],
    deps = [
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/constant:dimension",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "config_blocked_groups",
    srcs = ["ConfigBlockedGroups.java"],
    deps = [
        ":config_util",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "config_service_capability",
    srcs = [
        "ConfigServiceCapability.java",
        "ConfigServiceCapabilityFactory.java",
    ],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/flags",
        "@maven//:com_google_inject_extensions_guice_assistedinject",
    ],
)

java_library(
    name = "config_pusher_helper",
    srcs = ["ConfigPusherHelper.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/api/model/error",
    ],
)

java_library(
    name = "no_op_config_pusher_helper",
    srcs = ["NoOpConfigPusherHelper.java"],
    deps = [
        ":config_pusher_helper",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
    ],
)

java_library(
    name = "batch_device_config_policy",
    srcs = ["BatchDeviceConfigPolicy.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/spec:testbed_device_spec",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "batch_device_config_util",
    srcs = ["BatchDeviceConfigUtil.java"],
    deps = [
        ":batch_device_config_policy",
        "//src/devtools/mobileharness/api/deviceconfig/proto:basic_java_proto",
        "//src/devtools/mobileharness/api/model/proto:device_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/spec:testbed_device_spec",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "oss_batch_device_config_policy",
    srcs = ["OssBatchDeviceConfigPolicy.java"],
    deps = [
        ":batch_device_config_policy",
        ":batch_device_config_util",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/api/spec:testbed_device_spec",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)
