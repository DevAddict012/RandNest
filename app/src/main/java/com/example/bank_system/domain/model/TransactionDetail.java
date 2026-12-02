package com.example.bank_system.domain.model;

import java.util.List;

/**
 * Full detail view of one posted money operation.
 *
 * Returned by MoneyRepository.getTransactionDetail().
 * Contains the operation header plus ALL ledger legs so the UI can display
 * both sides of a transfer correctly.
 */
public final class TransactionDetail {

    /** One signed ledger leg belonging to this operation. */
    public static final class Leg {
        public final String accountId;
        public final String accountName;   // resolved at query time
        public final long   deltaCents;    // signed

        public Leg(String accountId, String accountName, long deltaCents) {
            this.accountId   = accountId;
            this.accountName = accountName;
            this.deltaCents  = deltaCents;
        }

        public boolean isCredit() { return deltaCents > 0; }
    }

    public final String        operationId;
    public final OperationType operationType;
    public final long          postedAtMs;
    public final String        note;
    public final String        category;
    public final List<Leg>     legs;         // 1 for FUNDING/EXPENSE/BILL_SETTLEMENT, 2 for TRANSFER
    public final String        linkedBillId; // non-null only for BILL_SETTLEMENT

    public TransactionDetail(String operationId, OperationType operationType,
                             long postedAtMs, String note, String category,
                             List<Leg> legs, String linkedBillId) {
        this.operationId   = operationId;
        this.operationType = operationType;
        this.postedAtMs    = postedAtMs;
        this.note          = note;
        this.category      = category;
        this.legs          = legs;
        this.linkedBillId  = linkedBillId;
    }

    /** Convenience: total absolute amount (always positive). */
    public long amountCents() {
        for (Leg l : legs) {
            if (l.deltaCents > 0) return l.deltaCents;
        }
        // All debit (expense/bill settlement) — take absolute of first leg
        return legs.isEmpty() ? 0L : Math.abs(legs.get(0).deltaCents);
    }
}
