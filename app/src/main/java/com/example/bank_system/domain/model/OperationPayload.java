package com.example.bank_system.domain.model;

/**
 * Immutable, validated posting request.
 *
 * Fields follow the canonical JSON payload contract (Phase 4 §9.2):
 *   schema=1, type, accountId, sourceId, destinationId, billId,
 *   amountCents, note, category.
 *
 * Which fields are populated depends on type:
 *   DEMO_FUNDING / EXPENSE   → accountId set;  source/dest/bill null
 *   TRANSFER                 → sourceId + destinationId set; accountId/bill null
 *   BILL_SETTLEMENT          → accountId + billId set; source/dest null
 *
 * Canonical JSON is produced by {@link #toCanonicalJson()} and must be
 * byte-for-byte identical on every call for the same payload (field order fixed).
 */
public final class OperationPayload {

    public final OperationType type;
    public final String        accountId;        // FUNDING / EXPENSE / BILL_SETTLEMENT
    public final String        sourceId;         // TRANSFER source
    public final String        destinationId;    // TRANSFER destination
    public final String        billId;           // BILL_SETTLEMENT
    public final long          amountCents;
    public final String        note;             // optional, trimmed
    public final String        category;         // optional, trimmed

    private OperationPayload(OperationType type,
                             String accountId, String sourceId, String destinationId,
                             String billId, long amountCents,
                             String note, String category) {
        this.type          = type;
        this.accountId     = accountId;
        this.sourceId      = sourceId;
        this.destinationId = destinationId;
        this.billId        = billId;
        this.amountCents   = amountCents;
        this.note          = note;
        this.category      = category;
    }

    // -------------------------------------------------------------------------
    // Factories
    // -------------------------------------------------------------------------

    public static OperationPayload funding(String accountId, long amountCents,
                                           String note, String category) {
        return new OperationPayload(OperationType.DEMO_FUNDING,
                accountId, null, null, null, amountCents,
                trim(note), trim(category));
    }

    public static OperationPayload expense(String accountId, long amountCents,
                                           String note, String category) {
        return new OperationPayload(OperationType.EXPENSE,
                accountId, null, null, null, amountCents,
                trim(note), trim(category));
    }

    public static OperationPayload transfer(String sourceId, String destinationId,
                                            long amountCents, String note) {
        return new OperationPayload(OperationType.TRANSFER,
                null, sourceId, destinationId, null, amountCents,
                trim(note), null);
    }

    public static OperationPayload billSettlement(String accountId, String billId,
                                                  long amountCents) {
        return new OperationPayload(OperationType.BILL_SETTLEMENT,
                accountId, null, null, billId, amountCents, null, null);
    }

    // -------------------------------------------------------------------------
    // Canonical JSON  (fixed field order — must be identical on every call)
    // -------------------------------------------------------------------------

    /**
     * Produces a deterministic UTF-8 JSON string.
     * No external library used — fields are emitted in a fixed order.
     * User-supplied strings are JSON-escaped to prevent injection.
     */
    public String toCanonicalJson() {
        return "{" +
            "\"schema\":1," +
            "\"type\":" + jsonString(type.name()) + "," +
            "\"accountId\":" + jsonStringOrNull(accountId) + "," +
            "\"sourceId\":" + jsonStringOrNull(sourceId) + "," +
            "\"destinationId\":" + jsonStringOrNull(destinationId) + "," +
            "\"billId\":" + jsonStringOrNull(billId) + "," +
            "\"amountCents\":" + amountCents + "," +
            "\"note\":" + jsonStringOrNull(note) + "," +
            "\"category\":" + jsonStringOrNull(category) +
            "}";
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static String trim(String s) {
        return (s == null || s.trim().isEmpty()) ? null : s.trim();
    }

    private static String jsonString(String value) {
        return "\"" + escape(value) + "\"";
    }

    private static String jsonStringOrNull(String value) {
        return value == null ? "null" : jsonString(value);
    }

    /** Minimal JSON string escaping (covers all characters that break JSON). */
    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n");  break;
                case '\r': sb.append("\\r");  break;
                case '\t': sb.append("\\t");  break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }
}
