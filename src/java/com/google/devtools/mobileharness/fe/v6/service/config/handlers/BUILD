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
    name = "get_device_config_handler",
    srcs = ["GetDeviceConfigHandler.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:basic_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_blocked_groups",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_converter",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_pusher_helper",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/auth",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "check_device_config_permission_handler",
    srcs = ["CheckDeviceConfigPermissionHandler.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/auth",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "update_device_config_handler",
    srcs = ["UpdateDeviceConfigHandler.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:basic_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_converter",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/auth",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@grpc-java//core",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "get_recommended_wifi_handler",
    srcs = ["GetRecommendedWifiHandler.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/admin:admin_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:lab_info_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:wifi_credentials_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "get_host_default_device_config_handler",
    srcs = ["GetHostDefaultDeviceConfigHandler.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_converter",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/auth",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "get_host_config_handler",
    srcs = ["GetHostConfigHandler.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/query/proto:filter_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_blocked_groups",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_converter",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_pusher_helper",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/auth",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:config_result",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:lab_info_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "check_host_config_permission_handler",
    srcs = ["CheckHostConfigPermissionHandler.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/auth",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "update_host_config_handler",
    srcs = ["UpdateHostConfigHandler.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:basic_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/model/proto:lab_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_converter",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_pusher_helper",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/auth",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:config_result",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "unlock_host_properties_handler",
    srcs = ["UnlockHostPropertiesHandler.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_pusher_helper",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "batch_device_config_helper",
    srcs = ["BatchDeviceConfigHelper.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/query/proto:filter_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_blocked_groups",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_pusher_helper",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/auth",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:config_result",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:lab_info_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "get_batch_config_options_handler",
    srcs = ["GetBatchConfigOptionsHandler.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "get_batch_config_dimension_key_suggestions_handler",
    srcs = ["GetBatchConfigDimensionKeySuggestionsHandler.java"],
    deps = [
        ":batch_device_config_helper",
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/model/proto:device_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:dimension_catalog_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:lab_info_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "get_dimension_value_suggestions_handler",
    srcs = ["GetDimensionValueSuggestionsHandler.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/query/proto:filter_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:lab_info_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@grpc-java//context",
        "@maven//:com_github_ben_manes_caffeine_caffeine",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "batch_get_device_dimension_configs_handler",
    srcs = ["BatchGetDeviceDimensionConfigsHandler.java"],
    deps = [
        ":batch_device_config_helper",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "batch_update_device_dimension_configs_handler",
    srcs = ["BatchUpdateDeviceDimensionConfigsHandler.java"],
    deps = [
        ":batch_device_config_helper",
        "//src/devtools/mobileharness/api/deviceconfig/proto:basic_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/model/proto:device_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/ats:ats_config_support",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "get_batch_config_dimension_state_handler",
    srcs = ["GetBatchConfigDimensionStateHandler.java"],
    deps = [
        ":batch_device_config_helper",
        ":get_dimension_value_suggestions_handler",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/ats:ats_config_support",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "preview_batch_device_dimension_config_update_handler",
    srcs = ["PreviewBatchDeviceDimensionConfigUpdateHandler.java"],
    deps = [
        ":batch_device_config_helper",
        ":batch_update_device_dimension_configs_handler",
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/ats:ats_config_support",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "get_wifi_suggestions_handler",
    srcs = ["GetWifiSuggestionsHandler.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/admin:admin_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:configuration_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:lab_info_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/shared/providers:wifi_credentials_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "batch_get_device_wifi_configs_handler",
    srcs = ["BatchGetDeviceWifiConfigsHandler.java"],
    deps = [
        ":batch_device_config_helper",
        "//src/devtools/mobileharness/api/deviceconfig/proto:basic_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "batch_update_device_wifi_configs_handler",
    srcs = ["BatchUpdateDeviceWifiConfigsHandler.java"],
    deps = [
        ":batch_device_config_helper",
        "//src/devtools/mobileharness/api/deviceconfig/proto:basic_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)
