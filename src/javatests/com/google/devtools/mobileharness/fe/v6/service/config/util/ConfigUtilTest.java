/*
 * Copyright 2022 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.devtools.mobileharness.fe.v6.service.config.util;

import static com.google.common.truth.Truth.assertThat;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class ConfigUtilTest {

  @Test
  public void stripPrincipalPrefix_stripsSingleUserOrMdbPrefix() {
    assertThat(ConfigUtil.stripPrincipalPrefix("alice")).isEqualTo("alice");
    assertThat(ConfigUtil.stripPrincipalPrefix("user:alice")).isEqualTo("alice");
    assertThat(ConfigUtil.stripPrincipalPrefix("mdb:team-a")).isEqualTo("team-a");
    assertThat(ConfigUtil.stripPrincipalPrefix("user:mdb:team-a")).isEqualTo("mdb:team-a");
    assertThat(ConfigUtil.stripPrincipalPrefix("other:alice")).isEqualTo("other:alice");
  }

  @Test
  public void containsUserPrincipal_matchesBareAndUserPrefixedOnly() {
    assertThat(ConfigUtil.containsUserPrincipal(ImmutableList.of("alice"), "alice")).isTrue();
    assertThat(ConfigUtil.containsUserPrincipal(ImmutableList.of("user:alice"), "alice")).isTrue();
    assertThat(ConfigUtil.containsUserPrincipal(ImmutableList.of("mdb:alice"), "alice")).isFalse();
    assertThat(ConfigUtil.containsUserPrincipal(ImmutableList.of("user:bob"), "alice")).isFalse();
    assertThat(ConfigUtil.containsUserPrincipal(ImmutableList.of(""), "")).isFalse();
  }

  @Test
  public void extractGroupPrincipals_stripsMdbPrefixAndExcludesUserPrefix() {
    assertThat(
            ConfigUtil.extractGroupPrincipals(
                ImmutableList.of(
                    "user:team-only-account", "mdb:team-a", "team-b", "team-a", "mdb:", "")))
        .containsExactly("team-a", "team-b")
        .inOrder();
  }

  @Test
  public void isUuidVolatile_matchesTrueSupportedDimensionIgnoringCaseAndWhitespace() {
    assertThat(ConfigUtil.isUuidVolatile(deviceWithSupportedDimension("uuid_volatile", " TRUE ")))
        .isTrue();
    assertThat(ConfigUtil.isUuidVolatile(deviceWithSupportedDimension("uuid_volatile", "false")))
        .isFalse();
    assertThat(ConfigUtil.isUuidVolatile(deviceWithSupportedDimension("other", "true"))).isFalse();
    assertThat(ConfigUtil.isUuidVolatile(DeviceInfo.getDefaultInstance())).isFalse();
  }

  @Test
  public void opensPublicAccess_detectsOwnerAndLastExecutorTransitions() {
    ImmutableList<String> empty = ImmutableList.of();
    ImmutableList<String> alice = ImmutableList.of("alice");
    ImmutableList<String> bob = ImmutableList.of("bob");
    ImmutableList<String> defaultOwner = ImmutableList.of(ConfigUtil.DEVICE_DEFAULT_OWNER);
    ImmutableList<String> defaultExec = ImmutableList.of(ConfigUtil.DEVICE_DEFAULT_EXECUTOR);

    assertThat(ConfigUtil.opensPublicAccess(alice, empty, empty, empty)).isTrue();
    assertThat(ConfigUtil.opensPublicAccess(alice, bob, empty, bob)).isTrue();
    assertThat(ConfigUtil.opensPublicAccess(alice, empty, defaultOwner, empty)).isTrue();
    assertThat(ConfigUtil.opensPublicAccess(defaultOwner, empty, empty, empty)).isTrue();
    assertThat(ConfigUtil.opensPublicAccess(empty, bob, empty, empty)).isTrue();
    assertThat(ConfigUtil.opensPublicAccess(empty, bob, empty, defaultExec)).isTrue();

    assertThat(ConfigUtil.opensPublicAccess(alice, bob, alice, empty)).isFalse();
    assertThat(ConfigUtil.opensPublicAccess(alice, empty, bob, empty)).isFalse();
    assertThat(ConfigUtil.opensPublicAccess(empty, empty, alice, empty)).isFalse();
    assertThat(ConfigUtil.opensPublicAccess(empty, defaultExec, empty, empty)).isFalse();
    assertThat(ConfigUtil.opensPublicAccess(defaultOwner, empty, defaultOwner, empty)).isFalse();
  }

  private static DeviceInfo deviceWithSupportedDimension(String name, String value) {
    return DeviceInfo.newBuilder()
        .setDeviceFeature(
            DeviceFeature.newBuilder()
                .setCompositeDimension(
                    DeviceCompositeDimension.newBuilder()
                        .addSupportedDimension(
                            DeviceDimension.newBuilder().setName(name).setValue(value))))
        .build();
  }
}
