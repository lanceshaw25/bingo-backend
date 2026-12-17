package dev.lshaw.bingo.service;

import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * A {@link TaskScheduler} for tests that never runs anything on its own. It records scheduled
 * tasks, and {@link #tick()} runs each active one once, as if its delay had passed. Tests stay
 * fast and repeatable because nothing waits on a real clock.
 *
 * <p>Its clock starts at {@link #NOW} and stands still until a test {@link #advance moves it}.
 *
 * <p>Only {@link #scheduleWithFixedDelay(Runnable, Instant, Duration)} (repeating) and
 * {@link #schedule(Runnable, Instant)} (one-shot: runs on the next tick, then is done) are
 * supported, since that is all {@link GameService} uses.
 */
public class ManualTaskScheduler implements TaskScheduler {

	public static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

	/** @param delay the delay between runs, or {@code null} for a one-shot task */
	public record ScheduledTask(Runnable task, Instant startTime, Duration delay, ManualFuture future) {
		public boolean isActive() {
			return !future.isDone();
		}

		public boolean isOneShot() {
			return delay == null;
		}
	}

	private final List<ScheduledTask> tasks = new ArrayList<>();

	private Instant now = NOW;

	/** Moves the clock forward. Runs nothing: use {@link #tick()} for that. */
	public void advance(Duration time) {
		now = now.plus(time);
	}

	public List<ScheduledTask> tasks() {
		return List.copyOf(tasks);
	}

	public List<ScheduledTask> activeTasks() {
		return tasks.stream().filter(ScheduledTask::isActive).toList();
	}

	/** Runs every task that has not been cancelled, once. */
	public void tick() {
		for (ScheduledTask t : activeTasks()) {
			if (t.isActive()) { // an earlier task in this tick may have cancelled it
				t.task().run();
				if (t.isOneShot()) {
					t.future().finish();
				}
			}
		}
	}

	public void tick(int times) {
		for (int i = 0; i < times; i++) {
			tick();
		}
	}

	@Override
	public Clock getClock() {
		return Clock.fixed(now, ZoneOffset.UTC);
	}

	@Override
	public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, Instant startTime, Duration delay) {
		ManualFuture future = new ManualFuture();
		tasks.add(new ScheduledTask(task, startTime, delay, future));
		return future;
	}

	@Override
	public ScheduledFuture<?> schedule(Runnable task, Trigger trigger) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ScheduledFuture<?> schedule(Runnable task, Instant startTime) {
		ManualFuture future = new ManualFuture();
		tasks.add(new ScheduledTask(task, startTime, null, future));
		return future;
	}

	@Override
	public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, Instant startTime, Duration period) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, Duration period) {
		throw new UnsupportedOperationException();
	}

	@Override
	public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, Duration delay) {
		throw new UnsupportedOperationException();
	}

	/** A future that only tracks whether it was cancelled or, for a one-shot task, has run. */
	public static final class ManualFuture implements ScheduledFuture<Object> {

		private volatile boolean cancelled;
		private volatile boolean finished;

		void finish() {
			finished = true;
		}

		@Override
		public boolean cancel(boolean mayInterruptIfRunning) {
			cancelled = true;
			return true;
		}

		@Override
		public boolean isCancelled() {
			return cancelled;
		}

		@Override
		public boolean isDone() {
			return cancelled || finished;
		}

		@Override
		public Object get() {
			throw new UnsupportedOperationException();
		}

		@Override
		public Object get(long timeout, TimeUnit unit) {
			throw new UnsupportedOperationException();
		}

		@Override
		public long getDelay(TimeUnit unit) {
			return 0;
		}

		@Override
		public int compareTo(Delayed other) {
			return Long.compare(getDelay(TimeUnit.NANOSECONDS), other.getDelay(TimeUnit.NANOSECONDS));
		}
	}
}
