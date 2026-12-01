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
    name = "config_service_logic",
    srcs = ["ConfigServiceLogic.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "config_service_logic_impl",
    srcs = ["ConfigServiceLogicImpl.java"],
    deps = [
        ":config_service_logic",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:batch_get_configurable_dimension_keys_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:batch_get_device_dimension_configs_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:batch_get_device_wifi_configs_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:batch_update_device_dimension_configs_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:batch_update_device_wifi_configs_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:check_device_config_permission_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:check_device_write_permission_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:check_host_config_permission_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:check_host_write_permission_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_configurable_dimensions_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_device_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_dimension_value_suggestions_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_host_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_host_default_device_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_recommended_wifi_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_wifi_suggestions_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:unlock_host_properties_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:update_device_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:update_host_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "config_service_module",
    srcs = ["ConfigServiceModule.java"],
    deps = [
        ":config_service_logic",
        ":config_service_logic_impl",
        "@maven//:com_google_inject_guice",
    ],
)

java_library(
    name = "config_service_grpc_impl",
    srcs = ["ConfigServiceGrpcImpl.java"],
    deps = [
        ":config_service_logic",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_grpc",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/grpc:fe_grpc_invoker",
        "@grpc-java//stub",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "ats_config_service_logic",
    srcs = ["AtsConfigServiceLogic.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/config:ats_config_service_java_proto",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "ats_config_service_logic_impl",
    srcs = ["AtsConfigServiceLogicImpl.java"],
    deps = [
        ":ats_config_service_logic",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:ats_config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/ats:ats_device_config_template_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/ats:ats_device_dimensions_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/ats:ats_host_wifi_handler",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "ats_config_service_module",
    srcs = ["AtsConfigServiceModule.java"],
    deps = [
        ":ats_config_service_logic",
        ":ats_config_service_logic_impl",
        "@maven//:com_google_inject_guice",
    ],
)

java_library(
    name = "ats_config_service_grpc_impl",
    srcs = ["AtsConfigServiceGrpcImpl.java"],
    deps = [
        ":ats_config_service_logic",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:ats_config_service_java_grpc",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:ats_config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/grpc:fe_grpc_invoker",
        "@grpc-java//stub",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)
