package com.example.bank_system.data.repository;

import com.example.bank_system.common.Result;
import com.example.bank_system.domain.model.LedgerHistoryRow;
import com.example.bank_system.domain.model.OperationPayload;
import com.example.bank_system.domain.model.Receipt;
import com.example.bank_system.domain.model.SubmissionIntent;

import java.util.List;

/**
 * Data contract for all money-movement persistence.
 *
 * The two-step posting protocol (Phase 3 §5.1, Phase 4 §9.2–9.3):
 *   1. prepareIntent()  — persist a PREPARED intent before showing Review screen.
 *   2. postIntent()     — atomically commit inside a single DB transaction.
 *
 * Idempotency: calling postIntent() again with the same intentId returns
 * the existing receipt without inserting new ledger rows.
 *
 * All methods must run on a background executor — never on the main thread.
 */
public interface MoneyRepository {

    /**
     * Persists a PREPARED intent row before the user sees the Review screen.
     * Generates a UUID, serialises the payload to canonical JSON, computes SHA-256.
     *
     * @param payload  Validated, immutable posting request.
     * @param nowMs    Current epoch milliseconds.
     * @return OK with the persisted SubmissionIntent, or a typed error.
     */
    Result<SubmissionIntent> prepareIntent(OperationPayload payload, long nowMs);

    /**
     * Atomically posts the intent inside one SQLite transaction.
     *
     * Inside the transaction:
     *   - Re-reads and validates the intent (digest check, status check).
     *   - Validates account ownership, current balance, caps.
     *   - Inserts money_operations + ledger_entries (+ bill update if BILL_SETTLEMENT).
     *   - Marks intent COMPLETED.
     *
     * Returns ALREADY_COMPLETED with the existing receipt if the intent was
     * already posted (safe retry). Returns ALREADY_CANCELLED if cancelled.
     *
     * @param intentId  UUID from prepareIntent().
     * @param payload   Must match the persisted canonical JSON exactly.
     * @param nowMs     Current epoch milliseconds (posted_at_ms).
     */
    Result<Receipt> postIntent(String intentId, OperationPayload payload, long nowMs);

    /**
     * Marks a PREPARED intent as CANCELLED.
     * Has no effect on COMPLETED or already-CANCELLED intents.
     */
    Result<Void> cancelIntent(String intentId, long nowMs);

    /**
     * Retrieves the receipt for an already-committed operation.
     * Returns NOT_FOUND if the operation does not exist.
     */
    Result<Receipt> findReceipt(String operationId);

    /**
     * Returns paginated history rows for one account, newest-first.
     * Uses the approved query: ledger_entries JOIN money_operations
     * ORDER BY posted_at_ms DESC, entry_id DESC.
     *
     * @param accountId  UUID of the account.
     * @param limit      Page size (use 50).
     * @param offset     Row offset for pagination.
     */
    Result<List<LedgerHistoryRow>> listHistory(String accountId, int limit, int offset);

    /**
     * Returns full detail for one posted operation including all ledger legs
     * with resolved account names. Returns NOT_FOUND if the operation does
     * not exist or does not belong to the local profile.
     */
    Result<TransactionDetail> getTransactionDetail(String operationId);

    /**
     * Marks an already-displayed receipt as acknowledged.
     * Sets acknowledged_at_ms on the intent row.
     */
    Result<Void> acknowledgeReceipt(String operationId, long nowMs);
}
