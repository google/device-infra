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
    name = "config_result",
    srcs = ["ConfigResult.java"],
    deps = [
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
    ],
)

java_library(
    name = "configuration_provider",
    srcs = ["ConfigurationProvider.java"],
    deps = [
        ":config_result",
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:global_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
    ],
)

java_library(
    name = "configuration_provider_impl",
    srcs = ["ConfigurationProviderImpl.java"],
    deps = [
        ":config_result",
        ":configuration_provider",
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_config_service_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:global_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/service/deviceconfig/rpc/stub:device_config_stub",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "lab_info_provider",
    srcs = ["LabInfoProvider.java"],
    deps = [
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "lab_info_provider_impl",
    srcs = ["LabInfoProviderImpl.java"],
    deps = [
        ":lab_info_provider",
        ":routed_universe_lab_info_stub_factory",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/infra/master/rpc/stub:lab_info",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "no_op_configuration_provider",
    srcs = ["NoOpConfigurationProvider.java"],
    deps = [
        ":config_result",
        ":configuration_provider",
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:global_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
    ],
)

java_library(
    name = "routed_universe_lab_info_stub_factory",
    srcs = ["RoutedUniverseLabInfoStubFactory.java"],
    deps = ["//src/java/com/google/devtools/mobileharness/infra/master/rpc/stub:lab_info"],
)

java_library(
    name = "no_op_routed_universe_lab_info_stub_factory",
    srcs = ["NoOpRoutedUniverseLabInfoStubFactory.java"],
    deps = [
        ":routed_universe_lab_info_stub_factory",
        "//src/java/com/google/devtools/mobileharness/infra/master/rpc/stub:lab_info",
    ],
)

java_library(
    name = "wifi_credentials_store",
    srcs = ["WifiCredentialsStore.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/admin:admin_resources_java_proto",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "no_op_wifi_credentials_store",
    srcs = ["NoOpWifiCredentialsStore.java"],
    deps = [
        ":wifi_credentials_store",
        "//src/devtools/mobileharness/fe/v6/service/proto/admin:admin_resources_java_proto",
        "@maven//:com_google_guava_guava",
    ],
)
