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

import com.google.auto.value.AutoBuilder;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SPI for optionally wrapping test runner subprocesses in a per-test OS sandbox.
 *
 * <p>Backends register themselves via {@link SubprocessSandboxRegistry}. The default {@link #NO_OP}
 * implementation returns the original command unchanged.
 */
public interface SubprocessSandboxLauncher {

  /** Default launcher that leaves commands unsandboxed. */
  SubprocessSandboxLauncher NO_OP =
      request -> SandboxedCommand.unsandboxed(request.command(), request.environment());

  /**
   * Optionally wraps {@code request} in a per-test sandbox.
   *
   * <p>Callers must invoke {@link SandboxedCommand#close()} in a {@code finally} block after the
   * subprocess exits so leases, sockets, and cgroups are deterministically released.
   */
  SandboxedCommand maybeWrap(SandboxRequest request) throws IOException;

  /** Inputs describing the test subprocess and the host paths it requires. */
  record SandboxRequest(
      String testId,
      ImmutableSet<String> authorizedDeviceIds,
      ImmutableList<String> command,
      ImmutableMap<String, String> environment,
      ImmutableSet<Path> readOnlyPaths,
      ImmutableSet<Path> readWritePaths,
      ImmutableMap<Path, Path> symlinkAliases,
      Duration timeout) {

    public SandboxRequest {
      checkNotNull(testId);
      checkNotNull(authorizedDeviceIds);
      checkNotNull(command);
      checkNotNull(environment);
      checkNotNull(readOnlyPaths);
      checkNotNull(readWritePaths);
      checkNotNull(symlinkAliases);
      checkNotNull(timeout);
    }

    public static Builder builder() {
      return new AutoBuilder_SubprocessSandboxLauncher_SandboxRequest_Builder()
          .setAuthorizedDeviceIds(ImmutableSet.of())
          .setEnvironment(ImmutableMap.of())
          .setReadOnlyPaths(ImmutableSet.of())
          .setReadWritePaths(ImmutableSet.of())
          .setSymlinkAliases(ImmutableMap.of())
          .setTimeout(Duration.ofMinutes(30));
    }

    /** Builder for {@link SandboxRequest}. */
    @AutoBuilder
    public abstract static class Builder {
      public abstract Builder setTestId(String testId);

      public abstract Builder setAuthorizedDeviceIds(Set<String> authorizedDeviceIds);

      public abstract Builder setCommand(List<String> command);

      public abstract Builder setEnvironment(Map<String, String> environment);

      public abstract Builder setReadOnlyPaths(Set<Path> readOnlyPaths);

      public abstract Builder setReadWritePaths(Set<Path> readWritePaths);

      public abstract Builder setSymlinkAliases(Map<Path, Path> symlinkAliases);

      public abstract Builder setTimeout(Duration timeout);

      public abstract SandboxRequest build();
    }
  }

  /** Prepared command and lifecycle cleanup handle returned by {@link #maybeWrap}. */
  final class SandboxedCommand implements Closeable {
    private final boolean sandboxed;
    private final ImmutableList<String> command;
    private final ImmutableMap<String, String> environment;
    private final Closeable closer;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private SandboxedCommand(
        boolean sandboxed,
        ImmutableList<String> command,
        ImmutableMap<String, String> environment,
        Closeable closer) {
      this.sandboxed = sandboxed;
      this.command = command;
      this.environment = environment;
      this.closer = closer;
    }

    public static SandboxedCommand unsandboxed(
        List<String> command, Map<String, String> environment) {
      return new SandboxedCommand(
          false, ImmutableList.copyOf(command), ImmutableMap.copyOf(environment), () -> {});
    }

    public static SandboxedCommand sandboxed(
        List<String> command, Map<String, String> environment, Closeable closer) {
      return new SandboxedCommand(
          true,
          ImmutableList.copyOf(command),
          ImmutableMap.copyOf(environment),
          checkNotNull(closer));
    }

    public boolean isSandboxed() {
      return sandboxed;
    }

    public ImmutableList<String> command() {
      return command;
    }

    public ImmutableMap<String, String> environment() {
      return environment;
    }

    @Override
    public void close() throws IOException {
      if (closed.compareAndSet(false, true)) {
        closer.close();
      }
    }
  }
}
