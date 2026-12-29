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
}
