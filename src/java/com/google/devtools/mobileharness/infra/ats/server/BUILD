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

load("@rules_java//java:java_binary.bzl", "java_binary")
load("@rules_java//java:java_library.bzl", "java_library")

package(
    default_applicable_licenses = ["//:license"],
    default_visibility = [
        "//src/javatests/com/google/devtools/mobileharness/infra/ats/server:__pkg__",
    ],
)

java_library(
    name = "ats_server_lib",
    srcs = [
        "AtsServer.java",
        "AtsServerModule.java",
    ],
    runtime_deps = [
        "@maven//:com_kohlschutter_junixsocket_junixsocket_common",
        "@maven//:com_kohlschutter_junixsocket_junixsocket_mysql",
        "@maven//:com_kohlschutter_junixsocket_junixsocket_native_common",
        "@maven//:com_mysql_mysql_connector_j",
    ],
    deps = [
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/rpc/service:ats_settings_service",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/storage:annotations",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/storage:ats_settings_store",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/storage:in_memory_ats_settings_store",
        "//src/java/com/google/devtools/mobileharness/infra/ats/server/storage:jdbc_ats_settings_store",
        "//src/java/com/google/devtools/mobileharness/shared/util/database:database_connections",
        "//src/java/com/google/devtools/mobileharness/shared/util/flags",
        "//src/java/com/google/devtools/mobileharness/shared/util/flags/core:flags_manager",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@grpc-java//core",
        "@grpc-java//netty",
        "@grpc-java//services:reflection",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_inject_guice",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_binary(
    name = "ats_server",
    main_class = "com.google.devtools.mobileharness.infra.ats.server.AtsServer",
    runtime_deps = [":ats_server_lib"],
)
