package com.example.bank_system.domain.util;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Converts user-entered decimal text into integer ZAR cents.
 *
 * Rules (Phase 3 §3.2, BR-01, BR-03):
 *  - Accepts: "1234", "1234.5", "1234.56"
 *  - Rejects: blank, negative, zero, currency symbols, commas, exponent
 *             notation, more than two fractional digits, leading dots.
 *  - Uses BigDecimal.movePointRight(2).longValueExact() — never binary float.
 *  - MAX_POSTING_CENTS  = 1,000,000,000  (R10,000,000.00)
 *  - MAX_BALANCE_CENTS  = 100,000,000,000 (R1,000,000,000.00)
 *  - Reserve parsing uses parseNonNegativeReserveCents() — zero is allowed.
 */
public final class MoneyParser {

    /** R10,000,000.00 — maximum single posting amount */
    public static final long MAX_POSTING_CENTS = 1_000_000_000L;

    /** R1,000,000,000.00 — maximum account balance */
    public static final long MAX_BALANCE_CENTS = 100_000_000_000L;

    /** Accepts only: optional integer digits, optional '.' followed by 1–2 digits */
    private static final java.util.regex.Pattern AMOUNT_PATTERN =
            java.util.regex.Pattern.compile("^(?:0|[1-9][0-9]*)(?:\\.[0-9]{1,2})?$");

    private MoneyParser() { }

    // -------------------------------------------------------------------------
    // Posting amounts  (must be > 0 and ≤ MAX_POSTING_CENTS)
    // -------------------------------------------------------------------------

    /**
     * Parses a user-entered amount string into positive integer cents.
     *
     * @param raw  The text from the amount EditText (e.g. "125.75").
     * @return     Cents as a positive long.
     * @throws IllegalArgumentException if the input is invalid or out of range.
     *         The exception message is a string-resource key suitable for display.
     */
    public static long parsePositivePostingCents(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("error_amount_required");
        }
        String trimmed = raw.trim();
        if (!AMOUNT_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("error_amount_invalid");
        }
        long cents;
        try {
            cents = new BigDecimal(trimmed).movePointRight(2).longValueExact();
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("error_amount_invalid", ex);
        }
        if (cents <= 0) {
            throw new IllegalArgumentException("error_amount_must_be_positive");
        }
        if (cents > MAX_POSTING_CENTS) {
            throw new IllegalArgumentException("error_amount_too_large");
        }
        return cents;
    }

    // -------------------------------------------------------------------------
    // Reserve amounts  (must be ≥ 0 and ≤ MAX_POSTING_CENTS)
    // -------------------------------------------------------------------------

    /**
     * Like {@link #parsePositivePostingCents} but zero is accepted (clear reserve).
     */
    public static long parseNonNegativeReserveCents(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0L; // empty field = clear reserve
        }
        String trimmed = raw.trim();
        if (!AMOUNT_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("error_amount_invalid");
        }
        long cents;
        try {
            cents = new BigDecimal(trimmed).movePointRight(2).longValueExact();
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("error_amount_invalid", ex);
        }
        if (cents < 0) {
            throw new IllegalArgumentException("error_amount_must_be_positive");
        }
        if (cents > MAX_POSTING_CENTS) {
            throw new IllegalArgumentException("error_amount_too_large");
        }
        return cents;
    }

    // -------------------------------------------------------------------------
    // Checked arithmetic helpers (overflow-safe, BR-01)
    // -------------------------------------------------------------------------

    /** Adds two cent values; throws ArithmeticException on overflow. */
    public static long addExact(long a, long b) {
        return Math.addExact(a, b);
    }

    /** Subtracts two cent values; throws ArithmeticException on overflow. */
    public static long subtractExact(long a, long b) {
        return Math.subtractExact(a, b);
    }
}
