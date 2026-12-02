package com.example.bank_system.domain.model;

/**
 * Durable, reviewable posting request stored in operation_intents.
 *
 * Lifecycle: PREPARED → COMPLETED or CANCELLED.
 * A COMPLETED intent retried with the same UUID returns the existing receipt
 * without creating a second posting (idempotency guarantee).
 */
public final class SubmissionIntent {

    public enum Status { PREPARED, COMPLETED, CANCELLED }

    public final String           intentId;
    public final OperationPayload payload;
    public final String           payloadJson;    // canonical UTF-8 JSON
    public final String           payloadSha256;  // lowercase hex SHA-256 of payloadJson bytes
    public final Status           status;
    public final long             createdAtMs;
    public final long             updatedAtMs;
    public final Long             acknowledgedAtMs; // null until receipt is displayed

    public SubmissionIntent(String intentId, OperationPayload payload,
                            String payloadJson, String payloadSha256,
                            Status status, long createdAtMs, long updatedAtMs,
                            Long acknowledgedAtMs) {
        this.intentId         = intentId;
        this.payload          = payload;
        this.payloadJson      = payloadJson;
        this.payloadSha256    = payloadSha256;
        this.status           = status;
        this.createdAtMs      = createdAtMs;
        this.updatedAtMs      = updatedAtMs;
        this.acknowledgedAtMs = acknowledgedAtMs;
    }
}
