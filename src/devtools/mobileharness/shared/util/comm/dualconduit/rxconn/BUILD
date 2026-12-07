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
    default_visibility = ["//src/devtools/mobileharness/shared/util/comm/dualconduit:__subpackages__"],
)

go_library(
    name = "rxconn",
    srcs = [
        "conn.go",
        "inbox.go",
        "localsocket.go",
        "outbox.go",
        "protocol0.go",
        "queue.go",
        "refuse.go",
        "rxshield.go",
        "state.go",
        "tcpstate_linux.go",
        "tcpstate_other.go",
        "window.go",
        "wire.go",
    ],
    importpath = "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/rxconn",
    deps = [
        "@com_github_rsocket_rsocket_go//payload",
        "@com_github_rsocket_rsocket_go//rx",
        "@com_github_rsocket_rsocket_go//rx/flux",
        "@org_golang_x_sys//unix",
    ],
)

go_test(
    name = "rxconn_test",
    srcs = [
        "flow_test.go",
        "inbox_test.go",
        "localsocket_test.go",
        "outbox_test.go",
        "protocol0_test.go",
        "race_disabled_test.go",
        "race_enabled_test.go",
        "rxconn_rsocket_test.go",
        "rxconn_test.go",
        "rxshield_test.go",
        "state_test.go",
        "tcpstate_linux_test.go",
        "window_test.go",
        "wire_test.go",
    ],
    embed = [":rxconn"],
    deps = [
        "@com_github_jjeffcaii_reactor_go//scheduler",
        "@com_github_rsocket_rsocket_go//:rsocket-go",
        "@com_github_rsocket_rsocket_go//core/transport",
        "@com_github_rsocket_rsocket_go//payload",
        "@com_github_rsocket_rsocket_go//rx",
        "@com_github_rsocket_rsocket_go//rx/flux",
    ],
)
