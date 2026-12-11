package io.docflow.engine.util;

import java.time.ZoneId;

/** Centralised time-zone for every user-visible timestamp (CSV, history,
 *  log appenders through MDC if we ever set one, banner messages).
 *
 *  <p>Default is {@code Africa/Casablanca} (Aryamind / Morocco). Override
 *  with the {@code docflow.timezone} system property or the standard
 *  {@code TZ} env variable. Never use {@code ZoneId.systemDefault()} —
 *  it varies between the developer box, CI and the client's laptop.</p> */
public final class Zones {

    private Zones() {}

    private static final ZoneId APP = resolve();

    private static ZoneId resolve() {
        String p = System.getProperty("docflow.timezone");
        if (p != null && !p.isBlank()) {
            try { return ZoneId.of(p); } catch (Exception ignored) {}
        }
        String tz = System.getenv("TZ");
        if (tz != null && !tz.isBlank()) {
            try { return ZoneId.of(tz); } catch (Exception ignored) {}
        }
        return ZoneId.of("Africa/Casablanca");
    }

    public static ZoneId app() { return APP; }
}
