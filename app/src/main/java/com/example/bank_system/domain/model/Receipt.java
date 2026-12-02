package com.example.bank_system.domain.model;

/**
 * Immutable snapshot of a successfully committed money operation.
 * Shown in ReceiptActivity after every successful posting.
 * Only ever constructed after the DB transaction has committed.
 */
public final class Receipt {

    public final String        operationId;
    public final OperationType operationType;
    public final String        accountId;      // primary account (null for TRANSFER)
    public final String        sourceId;       // TRANSFER only
    public final String        destinationId;  // TRANSFER only
    public final long          amountCents;
    public final String        note;
    public final String        category;
    public final long          postedAtMs;

    public Receipt(String operationId, OperationType operationType,
                   String accountId, String sourceId, String destinationId,
                   long amountCents, String note, String category, long postedAtMs) {
        this.operationId   = operationId;
        this.operationType = operationType;
        this.accountId     = accountId;
        this.sourceId      = sourceId;
        this.destinationId = destinationId;
        this.amountCents   = amountCents;
        this.note          = note;
        this.category      = category;
        this.postedAtMs    = postedAtMs;
    }
}
