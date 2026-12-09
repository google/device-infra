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

package com.google.devtools.mobileharness.fe.v6.service.shared;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.ForwardingListenableFuture;
import com.google.common.util.concurrent.ForwardingListeningExecutorService;
import com.google.common.util.concurrent.ListenableScheduledFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.ListeningScheduledExecutorService;
import com.google.common.util.concurrent.SettableFuture;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;

/**
 * Deterministic {@link ListeningScheduledExecutorService} that captures scheduled timeout tasks so
 * tests can fire timeouts selectively without sleeping.
 */
public final class ManualScheduledExecutor extends ForwardingListeningExecutorService
    implements ListeningScheduledExecutorService {
  private final ListeningExecutorService delegate = newDirectExecutorService();
  private final List<ScheduledTask> scheduledTasks = new ArrayList<>();

  private record ScheduledTask(Runnable command, Duration delay, SettableFuture<Void> future) {}

  @Override
  protected ListeningExecutorService delegate() {
    return delegate;
  }

  public ImmutableList<Duration> scheduledDelays() {
    return scheduledTasks.stream().map(ScheduledTask::delay).collect(toImmutableList());
  }

  public void fireMatching(Duration delay) {
    ImmutableList<ScheduledTask> matching =
        scheduledTasks.stream()
            .filter(task -> task.delay().equals(delay) && !task.future().isCancelled())
            .collect(toImmutableList());
    for (ScheduledTask task : matching) {
      task.command().run();
      task.future().set(null);
    }
  }

  @Override
  public ListenableScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
    Duration duration = Duration.ofNanos(unit.toNanos(delay));
    SettableFuture<Void> future = SettableFuture.create();
    scheduledTasks.add(new ScheduledTask(command, duration, future));
    return new ManualScheduledFuture(future, duration);
  }

  @Override
  public <V> ListenableScheduledFuture<V> schedule(
      Callable<V> callable, long delay, TimeUnit unit) {
    throw new UnsupportedOperationException();
  }

  @Override
  public ListenableScheduledFuture<?> scheduleAtFixedRate(
      Runnable command, long initialDelay, long period, TimeUnit unit) {
    throw new UnsupportedOperationException();
  }

  @Override
  public ListenableScheduledFuture<?> scheduleWithFixedDelay(
      Runnable command, long initialDelay, long delay, TimeUnit unit) {
    throw new UnsupportedOperationException();
  }

  private static final class ManualScheduledFuture
      extends ForwardingListenableFuture.SimpleForwardingListenableFuture<Void>
      implements ListenableScheduledFuture<Void> {
    private final Duration delay;

    ManualScheduledFuture(SettableFuture<Void> delegate, Duration delay) {
      super(delegate);
      this.delay = delay;
    }

    @Override
    public long getDelay(TimeUnit unit) {
      return unit.convert(delay);
    }

    @Override
    public int compareTo(Delayed other) {
      return Long.compare(getDelay(NANOSECONDS), other.getDelay(NANOSECONDS));
    }
  }
}
