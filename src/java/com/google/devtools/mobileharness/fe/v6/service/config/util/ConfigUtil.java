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

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.base.Ascii;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension;
import java.util.Collection;

/** Utility for configuration checks. */
public final class ConfigUtil {

  public static final String DEVICE_DEFAULT_OWNER = "mobileharness-device-default-owner";
  public static final String DEVICE_DEFAULT_EXECUTOR = "mobileharness-device-default-executor";
  public static final String UUID_VOLATILE_DIMENSION =
      Ascii.toLowerCase(Dimension.Name.UUID_VOLATILE.name());

  private ConfigUtil() {}

  /** Checks whether the owner list is empty or only contains the default owner. */
  public static boolean isOwnerEmptyOrDefault(Collection<String> owners) {
    ImmutableSet<String> uniqueOwners = ImmutableSet.copyOf(owners);
    return uniqueOwners.isEmpty()
        || (uniqueOwners.size() == 1 && uniqueOwners.contains(DEVICE_DEFAULT_OWNER));
  }

  /**
   * Checks whether the exception or any of its causes or suppressed exceptions indicates an invalid
   * user error (e.g. Cloud IAM policy failure for an unknown user ID).
   */
  public static boolean isInvalidUserError(Throwable t) {
    Throwable current = t;
    while (current != null) {
      String msg = current.getMessage();
      if (msg != null) {
        if (msg.contains("IAM_SET_DEVICE_POLICY_ERROR")
            || msg.contains("IAM_SET_LAB_DEFAULT_DEVICE_POLICY_ERROR")) {
          return true;
        }
      }
      for (Throwable suppressed : current.getSuppressed()) {
        if (isInvalidUserError(suppressed)) {
          return true;
        }
      }
      current = current.getCause();
    }
    return false;
  }

  private static final String USER_PRINCIPAL_PREFIX = "user:";
  private static final String MDB_PRINCIPAL_PREFIX = "mdb:";

  /** Strips a single optional {@code user:} or {@code mdb:} prefix from {@code principal}. */
  public static String stripPrincipalPrefix(String principal) {
    if (principal.startsWith(USER_PRINCIPAL_PREFIX)) {
      return principal.substring(USER_PRINCIPAL_PREFIX.length());
    }
    if (principal.startsWith(MDB_PRINCIPAL_PREFIX)) {
      return principal.substring(MDB_PRINCIPAL_PREFIX.length());
    }
    return principal;
  }

  /**
   * Returns true if {@code principals} directly names {@code username}, either bare or with the
   * {@code user:} prefix. Entries prefixed with {@code mdb:} represent groups and are returned by
   * {@link #extractGroupPrincipals}.
   */
  public static boolean containsUserPrincipal(Collection<String> principals, String username) {
    if (username.isEmpty()) {
      return false;
    }
    return principals.stream()
        .filter(principal -> !principal.startsWith(MDB_PRINCIPAL_PREFIX))
        .map(ConfigUtil::stripPrincipalPrefix)
        .anyMatch(username::equals);
  }

  /**
   * Returns distinct, non-empty candidate group names from {@code principals} with any leading
   * {@code mdb:} prefix stripped. Entries prefixed with {@code user:} are excluded because they
   * grant access only to the named account itself rather than members of a group with that name.
   */
  public static ImmutableList<String> extractGroupPrincipals(Collection<String> principals) {
    return principals.stream()
        .filter(principal -> !principal.startsWith(USER_PRINCIPAL_PREFIX))
        .map(ConfigUtil::stripPrincipalPrefix)
        .filter(principal -> !principal.isEmpty())
        .distinct()
        .collect(toImmutableList());
  }

  /**
   * Returns true when {@code deviceInfo} reports the {@code uuid_volatile} supported dimension as
   * {@code true}.
   */
  public static boolean isUuidVolatile(DeviceInfo deviceInfo) {
    return deviceInfo
        .getDeviceFeature()
        .getCompositeDimension()
        .getSupportedDimensionList()
        .stream()
        .anyMatch(dimension ->
            dimension.getName().equals(UUID_VOLATILE_DIMENSION)
                && Ascii.equalsIgnoreCase(dimension.getValue().trim(), "true"));
  }

  /**
   * Returns true when transitioning from {@code (beforeOwners, beforeExecutors)} to {@code
   * (afterOwners, afterExecutors)} opens configuration or test execution to all users.
   */
  public static boolean opensPublicAccess(
      Collection<String> beforeOwners,
      Collection<String> beforeExecutors,
      Collection<String> afterOwners,
      Collection<String> afterExecutors) {
    ImmutableList<String> prevOwners = normalizeDistinct(beforeOwners);
    ImmutableList<String> nextOwners = normalizeDistinct(afterOwners);
    boolean hadRealOwners = hasRealPrincipal(prevOwners);
    boolean hasRealOwners = hasRealPrincipal(nextOwners);
    boolean nextUnclaimed = isUnclaimedOwners(nextOwners);
    if (!prevOwners.isEmpty() && !hasRealOwners && !nextUnclaimed) {
      return true;
    }
    if (hadRealOwners && !hasRealOwners && nextUnclaimed) {
      return true;
    }
    return prevOwners.isEmpty()
        && nextOwners.isEmpty()
        && hasRealPrincipal(beforeExecutors)
        && !hasRealPrincipal(afterExecutors);
  }

  private static ImmutableList<String> normalizeDistinct(Collection<String> values) {
    return values.stream()
        .map(String::trim)
        .filter(value -> !value.isEmpty())
        .distinct()
        .collect(toImmutableList());
  }

  private static boolean hasRealPrincipal(Collection<String> principals) {
    return principals.stream()
        .map(String::trim)
        .anyMatch(principal -> {
          if (principal.isEmpty()) {
            return false;
          }
          String bare = stripPrincipalPrefix(principal);
          return !bare.equals(DEVICE_DEFAULT_OWNER) && !bare.equals(DEVICE_DEFAULT_EXECUTOR);
        });
  }

  private static boolean isUnclaimedOwners(ImmutableList<String> normalizedOwners) {
    return !normalizedOwners.isEmpty()
        && normalizedOwners.stream()
            .allMatch(owner -> stripPrincipalPrefix(owner).equals(DEVICE_DEFAULT_OWNER));
  }
}
