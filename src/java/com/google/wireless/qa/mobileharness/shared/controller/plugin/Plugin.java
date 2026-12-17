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

package com.google.wireless.qa.mobileharness.shared.controller.plugin;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Flag annotation for marking a Mobile Harness plugin class.
 *
 * <p>Jar-loaded client plugins ({@link PluginType#CLIENT}) running with Gateway are instantiated
 * anew per stage in an isolated class loader inside a shared long-lived worker JVM, and events may
 * be redelivered (at-least-once):
 *
 * <ul>
 *   <li><b>No leaks</b>: Never allocate RPC stubs, HTTP clients, thread pools, isolated class
 *       loaders, or temp files in {@code static} initializers, field initializers, or constructors.
 *       Create resources lazily after param/disable checks and release them via {@code
 *       try}-with-resources or by implementing {@link AutoCloseable}. Single-process runners do not
 *       invoke {@code AutoCloseable.close()}, so plugins that may also run outside staged Gateway
 *       execution should prefer method-scoped {@code try}-with-resources or also call {@code
 *       close()} in {@code onJobEnd}.
 *   <li><b>Stateless across events</b>: Do not store cross-stage state in instance or mutable
 *       {@code static} fields; persist job-start state in {@code JobInfo.properties()} and
 *       test-event state in {@code TestInfo.properties()}.
 *   <li><b>No subprocesses, shutdown hooks, or background schedulers</b>: Do not fork subprocesses,
 *       register JVM shutdown hooks ({@code Runtime.getRuntime().addShutdownHook}), or start
 *       long-lived background threads / {@code ScheduledExecutorService} instances. If bounded
 *       short-lived in-handler parallelism is strictly necessary, use daemon threads with bounded
 *       {@code shutdown()}/{@code awaitTermination}/{@code shutdownNow()} rather than bare Java 21
 *       {@code try (ExecutorService ... = Executors.newFixedThreadPool(...))} (non-daemon default
 *       threads and unbounded {@code close()}).
 *   <li><b>Lightweight, bounded, and interrupt-safe</b>: Keep handlers lightweight, idempotent
 *       under redelivery, and well within 10 minutes per event (a contractual ceiling; ideally
 *       under 30 seconds for job-end handlers and under 1-2 minutes for others). Set explicit
 *       RPC/HTTP deadlines; inside helpers propagate {@link InterruptedException}, and at the
 *       {@code @Subscribe} boundary catch {@link InterruptedException}, call {@code
 *       Thread.currentThread().interrupt()}, and return promptly.
 * </ul>
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Plugin {

  /** Types of a Mobile Harness plugin. */
  enum PluginType {

    /** A plugin whose type is not specified. */
    UNSPECIFIED,

    /** Lab plugin. */
    LAB,

    /**
     * Client plugin.
     *
     * <p>When running with Gateway, staged execution creates a fresh instance per stage in an
     * isolated class loader (for jar-loaded plugins) inside a shared worker JVM and closes jar
     * plugin instances implementing {@link AutoCloseable} at stage end. Single-process runners do
     * not call {@code AutoCloseable.close()}, so dual-mode plugins should prefer method-scoped
     * {@code try}-with-resources or also call {@code close()} in {@code onJobEnd}. Keep client
     * plugins stateless across events, lazy/closeable, lightweight, idempotent, interrupt-safe, and
     * well within 10 minutes per event.
     */
    CLIENT,

    /** Gateway plugin. */
    GATEWAY,

    /** Forge-on-Mac plugin. */
    FOM,
  }

  /**
   * The type of the plugin to control where the plugin will be loaded.
   *
   * <p>The default value is {@linkplain PluginType#UNSPECIFIED UNSPECIFIED} but <b>you should
   * always specify another value</b>.
   */
  PluginType type() default PluginType.UNSPECIFIED;
}
