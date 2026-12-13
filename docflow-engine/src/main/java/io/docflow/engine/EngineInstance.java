package io.docflow.engine;

import java.util.UUID;

/**
 * Per-JVM identity values the harness uses to prove single-instance
 * semantics across process launches:
 *
 * <ul>
 *   <li>{@link #ID} — a fresh UUID minted by whichever classloader loads
 *       this class first in a given JVM. Two Docflow.exe launches that
 *       race the single-instance gate will each have a DIFFERENT
 *       {@code ID}; after the secondary exits, {@code /health} on the
 *       surviving process returns the primary's {@code ID} consistently.</li>
 *   <li>{@link #PID} — the OS process id of this JVM. Lets the harness
 *       cross-check against {@code Get-NetTCPConnection -LocalPort 8080}:
 *       the owning PID must equal this value.</li>
 * </ul>
 *
 * <p>Both fields are {@code public static final} so a trivial GET of
 * {@code /health} returns them without any dependency injection or
 * request-scoped state. The {@code ID} initialisation runs the first
 * time the class is touched, which is well before Spring is involved
 * (see {@link EngineApplication#main}).</p>
 */
public final class EngineInstance {

    /** Fresh random UUID per JVM. Stable for the lifetime of the
     *  process, changes on every launch. */
    public static final String ID = UUID.randomUUID().toString();

    /** Current OS process id. Stable for the lifetime of the process. */
    public static final long PID = ProcessHandle.current().pid();

    private EngineInstance() {}
}
