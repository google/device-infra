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

package com.google.devtools.mobileharness.shared.util.command;

import static com.google.common.base.Preconditions.checkNotNull;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe process-wide registry for the active {@link SubprocessSandboxLauncher}.
 *
 * <p>Defaults to {@link SubprocessSandboxLauncher#NO_OP} so standalone callers incur zero behavior
 * change unless a lab server explicitly installs a sandbox backend.
 */
public final class SubprocessSandboxRegistry {

  private static final AtomicReference<SubprocessSandboxLauncher> active =
      new AtomicReference<>(SubprocessSandboxLauncher.NO_OP);

  private SubprocessSandboxRegistry() {}

  public static SubprocessSandboxLauncher get() {
    return active.get();
  }

  public static void register(SubprocessSandboxLauncher launcher) {
    active.set(checkNotNull(launcher));
  }

  public static void reset() {
    active.set(SubprocessSandboxLauncher.NO_OP);
  }
}
