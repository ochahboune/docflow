package io.docflow.engine.licence;

/**
 * State machine for a loaded licence.
 *
 * <ul>
 *   <li>{@link #OK} — in date, more than 30 days left.</li>
 *   <li>{@link #WARN_EXPIRING} — valid, ≤ 30 days left. Amber banner.</li>
 *   <li>{@link #GRACE} — expired, inside the 7-day grace window. Red banner,
 *       issue/cancel still allowed so an invoice already in flight can land.</li>
 *   <li>{@link #EXPIRED} — grace is over. Read-only mode.</li>
 *   <li>{@link #WRONG_MACHINE} — fingerprint mismatch. Read-only mode,
 *       different message.</li>
 *   <li>{@link #NONE} — no licence file. Read-only mode from the first
 *       request onwards (startup is allowed so the operator can install one).</li>
 *   <li>{@link #ROLLBACK} — system clock went backwards &gt; 1 day vs the
 *       last-seen date persisted in {@code data/licence-seen}. Read-only
 *       mode; defends against setting the clock back to re-enable an
 *       expired licence.</li>
 *   <li>{@link #INVALID_SIGNATURE} — licence file is present but doesn't
 *       verify. Read-only; distinct message so the operator knows it's
 *       been tampered with, not expired.</li>
 *   <li>{@link #FINGERPRINT_UNREADABLE} — the licence IS fingerprint-
 *       bound but we could not read any stable machine id (registry
 *       access denied / corrupt / no /etc/machine-id). Read-only mode
 *       with "Empreinte du poste illisible — contactez Aryamind".</li>
 * </ul>
 */
public enum LicenceStatus {
    OK, WARN_EXPIRING, GRACE, EXPIRED, WRONG_MACHINE, NONE, ROLLBACK,
    INVALID_SIGNATURE, FINGERPRINT_UNREADABLE;

    public boolean isReadOnly() {
        return this == EXPIRED || this == WRONG_MACHINE || this == NONE
            || this == ROLLBACK || this == INVALID_SIGNATURE
            || this == FINGERPRINT_UNREADABLE;
    }
}
