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
    default_visibility = ["//:__subpackages__"],
)

go_library(
    name = "storage",
    srcs = [
        "config.go",
        "evictor.go",
        "fs_linux.go",
        "fs_other.go",
        "hardlink.go",
        "layout.go",
        "oneshot.go",
        "progressive.go",
        "stats.go",
        "storage.go",
        "watermarks.go",
    ],
    importpath = "github.com/google/device-infra/src/devtools/rbe/common/storage",
    deps = [
        "//src/devtools/rbe/common/monitoring",
        "@com_github_golang_glog//:glog",
    ],
)

go_test(
    name = "storage_test",
    srcs = [
        "config_test.go",
        "evictor_test.go",
        "hardlink_test.go",
        "layout_test.go",
        "oneshot_test.go",
        "progressive_test.go",
        "spacethreshold_test.go",
        "stats_test.go",
        "storage_test.go",
        "watermarks_test.go",
    ],
    embed = [":storage"],
    deps = ["//src/devtools/rbe/common/monitoring"],
)
