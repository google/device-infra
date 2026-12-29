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

package com.google.devtools.mobileharness.shared.util.command.backend;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static org.junit.Assert.assertThrows;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class CommandTest {

  private static final String SYNTHETIC_CREDENTIALS_KEY = "GOOGLE_APPLICATION_CREDENTIALS";
  private static final String SYNTHETIC_CREDENTIALS_VALUE = "/tmp/synthetic-creds.json";
  private static final String SYNTHETIC_TOKEN_KEY = "SYNTHETIC_API_TOKEN";
  private static final String SYNTHETIC_TOKEN_VALUE = "synthetic-secret-value";

  @Test
  public void toString_noArguments_returnsExecutableOnly() {
    Command command = Command.command("/usr/bin/synthetic-tool").withEnvironment(ImmutableMap.of());

    assertThat(command.toString()).isEqualTo("/usr/bin/synthetic-tool");
  }

  @Test
  public void toString_withArguments_joinsExecutableAndArguments() {
    Command command =
        Command.command("/usr/bin/synthetic-tool", "--flag", "value")
            .withEnvironment(ImmutableMap.of());

    assertThat(command.toString()).isEqualTo("/usr/bin/synthetic-tool --flag value");
  }

  @Test
  public void toString_defaultEnvironment_matchesExecutableOnly() {
    Command command = Command.command("/usr/bin/synthetic-tool");

    // Compare via boolean so a regression cannot print System.getenv() in failure diagnostics.
    assertWithMessage("Command.toString() should equal executable without environment")
        .that(command.toString().equals("/usr/bin/synthetic-tool"))
        .isTrue();
  }

  @Test
  public void toString_withEnvironment_omitsEnvironmentVariables() {
    Command command = syntheticCommandWithEnvironment("/my/custom/bin/tool", "--flag", "value");

    assertThat(command.toString()).isEqualTo("/my/custom/bin/tool --flag value");
  }

  @Test
  public void commandStartException_withCause_omitsEnvironmentFromMessage() {
    Command command = syntheticCommandWithEnvironment("/my/custom/bin/tool", "--flag");

    CommandStartException exception =
        new CommandStartException(command, new IOException("spawn failed"));

    assertThat(exception).hasMessageThat().isEqualTo("/my/custom/bin/tool --flag");
  }

  @Test
  public void commandStartException_withMessage_omitsEnvironmentFromMessage() {
    Command command = syntheticCommandWithEnvironment("/my/custom/bin/tool", "--flag");

    CommandStartException exception = new CommandStartException(command, "failed to start");

    assertThat(exception).hasMessageThat().isEqualTo("/my/custom/bin/tool --flag: failed to start");
  }

  @Test
  public void commandFailureException_withEnvironment_omitsEnvironmentFromMessage() {
    Command command = syntheticCommandWithEnvironment("/my/custom/bin/tool", "--flag");
    CommandResult result =
        new CommandResult(1, new CapturingOutputStream(), new CapturingOutputStream());

    CommandFailureException exception = new CommandFailureException(command, result);

    assertThat(exception).hasMessageThat().startsWith("/my/custom/bin/tool --flag: ");
    assertThat(exception).hasMessageThat().contains("exit code=1");
    assertThat(exception).hasMessageThat().doesNotContain(SYNTHETIC_CREDENTIALS_KEY);
    assertThat(exception).hasMessageThat().doesNotContain(SYNTHETIC_CREDENTIALS_VALUE);
    assertThat(exception).hasMessageThat().doesNotContain(SYNTHETIC_TOKEN_KEY);
    assertThat(exception).hasMessageThat().doesNotContain(SYNTHETIC_TOKEN_VALUE);
    assertThat(exception).hasMessageThat().doesNotContain("environment=");
  }

  @Test
  public void atomicResultAwait_timeout_omitsEnvironmentFromMessage() {
    Command command = syntheticCommandWithEnvironment("/my/custom/bin/tool", "--flag");
    AtomicResult result = new AtomicResult(command, () -> {});

    TimeoutException exception =
        assertThrows(TimeoutException.class, () -> result.await(Duration.ZERO));

    assertThat(exception)
        .hasMessageThat()
        .isEqualTo("/my/custom/bin/tool --flag did not complete after PT0S");
  }

  @Test
  public void toString_withSensitiveArgumentIndices_redactsSensitiveArguments() {
    Command command =
        Command.command("/usr/bin/unzip", "-P", SYNTHETIC_TOKEN_VALUE, "-o", "/tmp/archive.zip")
            .withSensitiveArgumentIndices(ImmutableSet.of(1));

    assertThat(command.arguments())
        .containsExactly("-P", SYNTHETIC_TOKEN_VALUE, "-o", "/tmp/archive.zip")
        .inOrder();
    assertThat(command.sensitiveArgumentIndices()).containsExactly(1);
    assertThat(command.toString()).isEqualTo("/usr/bin/unzip -P <redacted> -o /tmp/archive.zip");
  }

  @Test
  public void withSensitiveArgumentIndices_outOfBounds_throwsIllegalArgumentException() {
    Command command = Command.command("/usr/bin/tool", "arg0");

    assertThrows(
        IllegalArgumentException.class,
        () -> command.withSensitiveArgumentIndices(ImmutableSet.of(-1)));
    assertThrows(
        IllegalArgumentException.class,
        () -> command.withSensitiveArgumentIndices(ImmutableSet.of(1)));
  }

  @Test
  public void withArgumentsAppended_preservesSensitiveArgumentIndices() {
    Command command =
        Command.command("/usr/bin/unzip", "-P", SYNTHETIC_TOKEN_VALUE)
            .withSensitiveArgumentIndices(ImmutableSet.of(1))
            .withArgumentsAppended("-o", "/tmp/archive.zip");

    assertThat(command.sensitiveArgumentIndices()).containsExactly(1);
    assertThat(command.toString()).isEqualTo("/usr/bin/unzip -P <redacted> -o /tmp/archive.zip");
  }

  @Test
  public void withArguments_clearsSensitiveArgumentIndices() {
    Command command =
        Command.command("/usr/bin/unzip", "-P", SYNTHETIC_TOKEN_VALUE)
            .withSensitiveArgumentIndices(ImmutableSet.of(1))
            .withArguments("-v");

    assertThat(command.sensitiveArgumentIndices()).isEmpty();
    assertThat(command.toString()).isEqualTo("/usr/bin/unzip -v");
  }

  @Test
  public void withSensitiveArgumentIndices_emptySet_allowedOnZeroArgCommandAndClearsExisting() {
    Command zeroArg =
        Command.command("/usr/bin/tool").withSensitiveArgumentIndices(ImmutableSet.of());
    Command cleared =
        Command.command("/usr/bin/unzip", "-P", SYNTHETIC_TOKEN_VALUE)
            .withSensitiveArgumentIndices(ImmutableSet.of(1))
            .withSensitiveArgumentIndices(ImmutableSet.of());

    assertThat(zeroArg.sensitiveArgumentIndices()).isEmpty();
    assertThat(zeroArg.toString()).isEqualTo("/usr/bin/tool");
    assertThat(cleared.sensitiveArgumentIndices()).isEmpty();
    assertThat(cleared.toString()).isEqualTo("/usr/bin/unzip -P " + SYNTHETIC_TOKEN_VALUE);
  }

  @Test
  public void withNonArgumentMutators_preserveSensitiveArgumentIndices() {
    Command command =
        Command.command("/usr/bin/unzip", "-P", SYNTHETIC_TOKEN_VALUE)
            .withSensitiveArgumentIndices(ImmutableSet.of(1))
            .withExecutable("/bin/unzip")
            .withEnvironment(ImmutableMap.of("K", "V"))
            .withWorkingDirectory(Path.of("/tmp"))
            .withStdinFromUtf8("in")
            .withStdoutToJvm()
            .withStderrToJvm()
            .withSuccessExitCodes(0, 1)
            .withExecutor(Command.NATIVE_EXECUTOR);

    assertThat(command.sensitiveArgumentIndices()).containsExactly(1);
    assertThat(command.toString()).isEqualTo("/bin/unzip -P <redacted>");
  }

  @Test
  public void commandStartException_withSensitiveArgumentIndices_redactsSensitiveArguments() {
    Command command =
        Command.command("/usr/bin/unzip", "-P", SYNTHETIC_TOKEN_VALUE, "-o", "/tmp/archive.zip")
            .withSensitiveArgumentIndices(ImmutableSet.of(1));

    CommandStartException withCause =
        new CommandStartException(command, new IOException("spawn failed"));
    CommandStartException withMessage = new CommandStartException(command, "failed to start");

    assertThat(withCause)
        .hasMessageThat()
        .isEqualTo("/usr/bin/unzip -P <redacted> -o /tmp/archive.zip");
    assertThat(withMessage)
        .hasMessageThat()
        .isEqualTo("/usr/bin/unzip -P <redacted> -o /tmp/archive.zip: failed to start");
  }

  @Test
  public void commandFailureException_withSensitiveArgumentIndices_redactsSensitiveArguments() {
    Command command =
        Command.command("/usr/bin/unzip", "-P", SYNTHETIC_TOKEN_VALUE, "-o", "/tmp/archive.zip")
            .withSensitiveArgumentIndices(ImmutableSet.of(1));
    CommandResult result =
        new CommandResult(82, new CapturingOutputStream(), new CapturingOutputStream());

    CommandFailureException exception = new CommandFailureException(command, result);

    assertThat(exception)
        .hasMessageThat()
        .startsWith("/usr/bin/unzip -P <redacted> -o /tmp/archive.zip: ");
    assertThat(exception).hasMessageThat().doesNotContain(SYNTHETIC_TOKEN_VALUE);
  }

  @Test
  public void atomicResultAwait_timeoutWithSensitiveArgumentIndices_redactsSensitiveArguments() {
    Command command =
        Command.command("/usr/bin/unzip", "-P", SYNTHETIC_TOKEN_VALUE)
            .withSensitiveArgumentIndices(ImmutableSet.of(1));
    AtomicResult result = new AtomicResult(command, () -> {});

    TimeoutException exception =
        assertThrows(TimeoutException.class, () -> result.await(Duration.ZERO));

    assertThat(exception)
        .hasMessageThat()
        .isEqualTo("/usr/bin/unzip -P <redacted> did not complete after PT0S");
  }

  @Test
  public void commandProcessToString_withSensitiveArgumentIndices_redactsSensitiveArguments() {
    Command command =
        Command.command("/usr/bin/unzip", "-P", SYNTHETIC_TOKEN_VALUE)
            .withSensitiveArgumentIndices(ImmutableSet.of(1));
    CommandProcess process =
        new CommandProcess(command) {
          @Override
          protected void killHook() {}

          @Override
          protected void killForciblyHook() {}

          @Override
          protected long processIdHook() {
            return 1L;
          }

          @Override
          protected OutputStream stdinStreamHook() {
            return OutputStream.nullOutputStream();
          }
        };

    assertThat(process.toString()).contains("command=/usr/bin/unzip -P <redacted>");
    assertThat(process.toString()).doesNotContain(SYNTHETIC_TOKEN_VALUE);
  }

  private static Command syntheticCommandWithEnvironment(String executable, String... args) {
    return Command.command(executable, args)
        .withEnvironment(
            SYNTHETIC_CREDENTIALS_KEY,
            SYNTHETIC_CREDENTIALS_VALUE,
            SYNTHETIC_TOKEN_KEY,
            SYNTHETIC_TOKEN_VALUE);
  }
}
