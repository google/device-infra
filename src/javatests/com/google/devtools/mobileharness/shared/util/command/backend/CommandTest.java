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
import java.io.IOException;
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

  private static Command syntheticCommandWithEnvironment(String executable, String... args) {
    return Command.command(executable, args)
        .withEnvironment(
            SYNTHETIC_CREDENTIALS_KEY,
            SYNTHETIC_CREDENTIALS_VALUE,
            SYNTHETIC_TOKEN_KEY,
            SYNTHETIC_TOKEN_VALUE);
  }
}
