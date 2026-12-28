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

load("@rules_go//go:def.bzl", "go_library", "go_test")

package(
    default_applicable_licenses = ["//:license"],
    default_visibility = ["//visibility:public"],
)

go_library(
    name = "download",
    srcs = [
        "download.go",
        "staging.go",
        "tracker.go",
        "trash.go",
    ],
    importpath = "github.com/google/device-infra/src/devtools/rbe/casdownloader/download",
    deps = [
        "//src/devtools/rbe/casdownloader/cache",
        "//src/devtools/rbe/common/chunker",
        "//src/devtools/rbe/common/chunkerutil",
        "@org_golang_google_grpc//:grpc",
        "@org_golang_google_grpc//codes",
        "@org_golang_google_grpc//status",
        "@com_github_bazelbuild_remote_apis//build/bazel/remote/execution/v2:remote_execution_go_proto",
        "@com_github_bazelbuild_remote_apis_sdks//go/pkg/client",
        "@com_github_bazelbuild_remote_apis_sdks//go/pkg/digest",
        "@com_github_golang_glog//:glog",
        "@org_chromium_go_luci//common/data/text/units",
        "@org_golang_google_grpc//metadata",
        "@org_golang_x_sync//errgroup",
    ],
)

go_test(
    name = "download_test",
    srcs = [
        "cancel_test.go",
        "chunked_filters_test.go",
        "copy_filters_test.go",
        "download_test.go",
        "enospc_test.go",
        "integrity_test.go",
        "modes_test.go",
        "notes_test.go",
        "overwrite_test.go",
        "remote_failed_test.go",
        "staging_test.go",
        "tracker_test.go",
    ],
    embed = [":download"],
    tags = ["deviceinfra_disable_in_kokoro"],
    deps = [
        "//src/devtools/rbe/casdownloader/cache",
        "//src/devtools/rbe/common/chunker",
        "//src/devtools/rbe/common/chunkerutil",
        "@org_golang_google_grpc//:grpc",
        "@com_github_bazelbuild_remote_apis//build/bazel/remote/execution/v2:remote_execution_go_proto",
        "@com_github_bazelbuild_remote_apis_sdks//go/pkg/client",
        "@com_github_bazelbuild_remote_apis_sdks//go/pkg/digest",
        "@com_github_bazelbuild_remote_apis_sdks//go/pkg/fakes",
        "@org_golang_google_grpc//metadata",
        "@org_golang_google_protobuf//proto",
    ],
)

# Kept separate from download_test, which is disabled in Kokoro because it
# stands up a fake RBE server. These tests need no backend, so they are free to
# run everywhere.
go_test(
    name = "addnote_test",
    srcs = ["addnote_test.go"],
    embed = [":download"],
)

go_test(
    name = "trash_test",
    srcs = ["trash_test.go"],
    embed = [":download"],
)
