package io.docflow.engine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Light-weight startup phase timer. Every long-running step in the engine
 * boot path wraps itself in a {@link #mark} block; at
 * {@link org.springframework.boot.context.event.ApplicationReadyEvent}
 * time we log a summary table so a slow boot is a single grep away from
 * its root cause.
 *
 * <p>Thread-safe via {@code synchronized(ENTRIES)}; the engine startup
 * path is single-threaded but a few @EventListener hooks fire from
 * Spring's parallel bean init in later versions, so we don't trust the
 * single-thread property.</p>
 */
public final class StartupTimings {

    private static final Logger log = LoggerFactory.getLogger(StartupTimings.class);

    private static final long JVM_START_NANOS = System.nanoTime();
    private static final List<Entry> ENTRIES = new ArrayList<>();

    private StartupTimings() {}

    public record Entry(String phase, long durationNanos, long tStartNanos) {}

    /** Record a phase and return the elapsed millis so a caller can log it inline too. */
    public static long record(String phase, long startedAtNanos) {
        long now = System.nanoTime();
        long dur = now - startedAtNanos;
        synchronized (ENTRIES) {
            ENTRIES.add(new Entry(phase, dur, startedAtNanos - JVM_START_NANOS));
        }
        return TimeUnit.NANOSECONDS.toMillis(dur);
    }

    /** Idiom: {@code var t = StartupTimings.start("mapping-load"); ...; t.done();} */
    public static Tick start(String phase) { return new Tick(phase); }

    public static final class Tick {
        private final String phase;
        private final long started = System.nanoTime();
        private Tick(String phase) { this.phase = phase; }
        public long done() { return record(phase, started); }
    }

    /** Dumps the collected phases as a table into the logs. Call from
     *  an {@code ApplicationReadyEvent} listener. */
    public static void logSummary() {
        List<Entry> snap;
        synchronized (ENTRIES) { snap = new ArrayList<>(ENTRIES); }
        snap.sort((a, b) -> Long.compare(a.tStartNanos, b.tStartNanos));

        long totalBootNanos = System.nanoTime() - JVM_START_NANOS;
        StringBuilder sb = new StringBuilder();
        sb.append(System.lineSeparator());
        sb.append("=== Docflow startup phases (total ")
          .append(TimeUnit.NANOSECONDS.toMillis(totalBootNanos))
          .append(" ms) ===").append(System.lineSeparator());
        sb.append(String.format("  %-32s %10s %10s%n", "phase", "start ms", "took ms"));
        for (Entry e : snap) {
            sb.append(String.format("  %-32s %10d %10d%n",
                e.phase,
                TimeUnit.NANOSECONDS.toMillis(e.tStartNanos),
                TimeUnit.NANOSECONDS.toMillis(e.durationNanos)));
        }
        log.info(sb.toString());
    }
}
