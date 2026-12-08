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

package com.google.devtools.mobileharness.platform.android.accountmanager;

/** Android account credential types. */
public enum AccountCredentialType {
  PASSWORD(1),
  AUTHORIZATION_CODE(2),
  LOGIN_SCOPED_TOKEN(3);

  private final int value;

  AccountCredentialType(int value) {
    this.value = value;
  }

  /**
   * Returns the numeric credential type value expected by {@code AccountManagerApp} and {@code
   * AccountUtils}.
   */
  public int getValue() {
    return value;
  }
}
