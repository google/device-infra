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

package com.google.devtools.mobileharness.shared.util.shell;

import static java.util.stream.Collectors.joining;

import com.google.common.base.CharMatcher;
import com.google.common.collect.ImmutableList;
import java.util.List;

/** Utility functions for Bourne shell commands, including escaping and tokenizing. */
public abstract class ShellUtils {

  private ShellUtils() {}

  /** Characters that have no special meaning to the shell. */
  private static final String SAFE_PUNCTUATION = "@%-_+:,./";

  /**
   * Quotes a word so that it can be used, without further quoting, as an argument (or part of an
   * argument) in a shell command.
   */
  public static String shellEscape(String word) {
    int len = word.length();
    if (len == 0) {
      // Empty string is a special case: needs to be quoted to ensure that it gets
      // treated as a separate argument.
      return "''";
    }
    for (int ii = 0; ii < len; ii++) {
      char c = word.charAt(ii);
      // We do this positively so as to be sure we don't inadvertently forget
      // any unsafe characters.
      if (!Character.isLetterOrDigit(c) && SAFE_PUNCTUATION.indexOf(c) == -1) {
        // replace() actually means "replace all".
        return "'" + word.replace("'", "'\\''") + "'";
      }
    }
    return word;
  }

  /**
   * Quotes a word so that it can be used, without further quoting, as an argument (or part of an
   * argument) in a shell command, unquoting it first if it is already quoted.
   *
   * <p>Equivalent to {@code shellEscape(unquoteIfQuoted(word))}, e.g. {@code 'foo bar'} stays
   * {@code 'foo bar'}, {@code 'a'\''b'} stays {@code 'a'\''b'} and {@code "$(id)"} becomes {@code
   * '$(id)'}. The shell therefore never expands the value, and escaping an already escaped value
   * again does not change it.
   */
  public static String shellEscapeIfNotQuoted(String word) {
    return shellEscape(unquoteIfQuoted(word));
  }

  /**
   * Returns the value that a POSIX shell reads from a quoted word, or the word itself if it is not
   * a quoted word.
   *
   * <p>A word is unquoted only if it starts and ends with the same quote character ({@code '} or
   * {@code "}), has no unquoted space or tab, and has no unterminated quote. Quoted parts follow
   * POSIX quoting rules: characters inside single quotes are literal, and inside double quotes a
   * backslash only escapes {@code $}, {@code `}, {@code "}, {@code \} and newline. Outside quotes a
   * backslash escapes the next character. No expansion is done, e.g. {@code "$(id)"} becomes {@code
   * $(id)} and {@code "com.Foo\$Inner"} becomes {@code com.Foo$Inner}.
   */
  public static String unquoteIfQuoted(String word) {
    if (word.length() < 2) {
      return word;
    }
    char first = word.charAt(0);
    if ((first != '\'' && first != '"') || word.charAt(word.length() - 1) != first) {
      return word;
    }
    StringBuilder result = new StringBuilder();
    char quotation = '\0'; // NUL, '\'' or '"'
    for (int i = 0, len = word.length(); i < len; i++) {
      char c = word.charAt(i);
      if (quotation == '\'') {
        if (c == '\'') {
          quotation = '\0';
        } else {
          result.append(c);
        }
      } else if (quotation == '"') {
        if (c == '"') {
          quotation = '\0';
        } else if (c == '\\' && i + 1 < len && "$`\"\\\n".indexOf(word.charAt(i + 1)) != -1) {
          char next = word.charAt(++i);
          if (next != '\n') {
            result.append(next);
          }
        } else {
          result.append(c);
        }
      } else if (c == '\'' || c == '"') {
        quotation = c;
      } else if (c == ' ' || c == '\t') {
        return word;
      } else if (c == '\\') {
        if (++i == len) {
          return word;
        }
        char next = word.charAt(i);
        if (next != '\n') {
          result.append(next);
        }
      } else {
        result.append(c);
      }
    }
    return quotation == '\0' ? result.toString() : word;
  }

  /**
   * Joins tokens into a command line which {@link #tokenize} splits back into the same tokens. Only
   * tokens that need it are double-quoted.
   */
  public static String joinTokens(List<String> tokens) {
    return tokens.stream().map(ShellUtils::quoteIfNeeded).collect(joining(" "));
  }

  private static String quoteIfNeeded(String token) {
    if (!token.isEmpty() && CharMatcher.anyOf(" \t\"'\\").matchesNoneOf(token)) {
      return token;
    }
    return "\"" + token.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  /**
   * Given an argv array such as might be passed to execve(2), returns a string that can be copied
   * and pasted into a Bourne shell for a similar effect.
   */
  public static String prettyPrintArgv(List<String> argv) {
    StringBuilder buf = new StringBuilder();
    for (String arg : argv) {
      if (buf.length() > 0) {
        buf.append(' ');
      }
      buf.append(shellEscape(arg));
    }
    return buf.toString();
  }

  /** Thrown by tokenize method if there is an error */
  public static class TokenizationException extends Exception {
    TokenizationException(String message) {
      super(message);
    }
  }

  /**
   * Populates the passed list of command-line options extracted from {@code optionString}, which is
   * a string containing multiple options, delimited in a Bourne shell-like manner.
   *
   * @param optionString the string to be tokenized.
   * @throws TokenizationException if there was an error (such as an unterminated quotation).
   */
  public static ImmutableList<String> tokenize(String optionString) throws TokenizationException {
    ImmutableList.Builder<String> result = ImmutableList.builder();
    // See test suite for examples.
    //
    // Note: backslash escapes the following character, except within a
    // single-quoted region where it is literal.

    StringBuilder token = new StringBuilder();
    boolean forceToken = false;
    char quotation = '\0'; // NUL, '\'' or '"'
    for (int ii = 0, len = optionString.length(); ii < len; ii++) {
      char c = optionString.charAt(ii);
      if (quotation != '\0') { // in quotation
        if (c == quotation) { // end of quotation
          quotation = '\0';
        } else if (c == '\\' && quotation == '"') { // backslash in "-quotation
          if (++ii == len) {
            throw new TokenizationException("backslash at end of string");
          }
          c = optionString.charAt(ii);
          if (c != '\\' && c != '"') {
            token.append('\\');
          }
          token.append(c);
        } else { // regular char, in quotation
          token.append(c);
        }
      } else { // not in quotation
        if (c == '\'' || c == '"') { // begin single/double quotation
          quotation = c;
          forceToken = true;
        } else if (c == ' ' || c == '\t') { // space, not quoted
          if (forceToken || token.length() > 0) {
            result.add(token.toString());
            token = new StringBuilder();
            forceToken = false;
          }
        } else if (c == '\\') { // backslash, not quoted
          if (++ii == len) {
            throw new TokenizationException("backslash at end of string");
          }
          token.append(optionString.charAt(ii));
        } else { // regular char, not quoted
          token.append(c);
        }
      }
    }
    if (quotation != '\0') {
      throw new TokenizationException("unterminated quotation");
    }
    if (forceToken || token.length() > 0) {
      result.add(token.toString());
    }

    return result.build();
  }
}
