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

load("@rules_java//java:defs.bzl", "java_binary", "java_library")
load("@rules_oci//oci:defs.bzl", "oci_image", "oci_load", "oci_push")
load("@rules_pkg//pkg:tar.bzl", "pkg_tar")

package(
    default_applicable_licenses = ["//:license"],
    default_visibility = ["//:deviceinfra_all_pkg"],
)

exports_files(["bootstrap.json"])

java_library(
    name = "grpc_relay_server_lib",
    srcs = ["GrpcRelayServer.java"],
    deps = [
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/dualconduit/proxy:util",
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/relay",
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/relay/service:connection_manager",
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/relay/service:relay_service",
        "//src/java/com/google/devtools/mobileharness/shared/util/comm/server:sever_builder_factory",
        "//src/java/com/google/devtools/mobileharness/shared/util/flags",
        "//src/java/com/google/devtools/mobileharness/shared/util/flags/core:flags_manager",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@grpc-java//core",
        "@maven//:com_google_guava_guava",
    ],
)

# Standalone gRPC relay server. It runs outside the OLC server, in its own container.
java_binary(
    name = "grpc_relay",
    main_class = "com.google.devtools.mobileharness.shared.util.comm.relay.server.GrpcRelayServer",
    runtime_deps = [
        ":grpc_relay_server_lib",
        # Loaded by reflection in ServerBuilderFactory when --use_alts is set.
        "@grpc-java//alts",
        # Resolves the DualConduit xDS addresses of the workers.
        "@grpc-java//xds",
    ],
)

# ==========================================
# Build and push Docker image.
# ==========================================
pkg_tar(
    name = "grpc_relay_tar",
    srcs = [":grpc_relay_deploy.jar"],
    package_dir = "/grpc_relay",
)

pkg_tar(
    name = "grpc_xds_bootstrap_tar",
    srcs = ["bootstrap.json"],
    package_dir = "/etc/grpc",
)

oci_image(
    name = "grpc_relay_image",
    base = "@distroless_java25",
    entrypoint = [
        "/usr/bin/java",
        "-jar",
        "/grpc_relay/grpc_relay_deploy.jar",
    ],
    # DualConduitUtil.isXdsBootstrapped() requires exactly this value.
    env = {"GRPC_XDS_BOOTSTRAP": "/etc/grpc/bootstrap.json"},
    tags = ["deviceinfra_need_gcloud_auth"],
    tars = [
        ":grpc_relay_tar",
        ":grpc_xds_bootstrap_tar",
    ],
    user = "nonroot",
)

oci_load(
    name = "grpc_relay_load",
    image = ":grpc_relay_image",
    repo_tags = ["grpcrelay/grpc-relay:latest"],
    tags = ["deviceinfra_need_gcloud_auth"],
)

oci_push(
    name = "grpc_relay_push",
    image = ":grpc_relay_image",
    remote_tags = ["latest"],
    tags = ["deviceinfra_need_gcloud_auth"],
)
