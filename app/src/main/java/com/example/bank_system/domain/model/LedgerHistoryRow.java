package com.example.bank_system.domain.model;

/**
 * One row in a per-account transaction history list.
 * Produced by joining ledger_entries → money_operations.
 * deltaCents is signed: positive = credit, negative = debit.
 */
public final class LedgerHistoryRow {

    public final long          entryId;
    public final String        operationId;
    public final OperationType operationType;
    public final long          postedAtMs;
    public final long          deltaCents;    // signed
    public final String        note;
    public final String        category;

    public LedgerHistoryRow(long entryId, String operationId,
                            OperationType operationType, long postedAtMs,
                            long deltaCents, String note, String category) {
        this.entryId       = entryId;
        this.operationId   = operationId;
        this.operationType = operationType;
        this.postedAtMs    = postedAtMs;
        this.deltaCents    = deltaCents;
        this.note          = note;
        this.category      = category;
    }

    public boolean isCredit() { return deltaCents > 0; }
}
