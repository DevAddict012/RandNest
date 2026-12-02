package com.example.bank_system.domain.service;

import com.example.bank_system.common.Result;
import com.example.bank_system.common.ResultCode;
import com.example.bank_system.data.repository.MoneyRepository;
import com.example.bank_system.domain.model.LedgerHistoryRow;
import com.example.bank_system.domain.model.OperationPayload;
import com.example.bank_system.domain.model.Receipt;
import com.example.bank_system.domain.model.SubmissionIntent;
import com.example.bank_system.domain.model.TransactionDetail;
import com.example.bank_system.domain.util.MoneyParser;

import java.util.List;

/**
 * Coordinates the two-step posting protocol for all money operations.
 *
 * Step 1 — preparePosting(): validate inputs, build payload, persist PREPARED intent.
 *           Call this before showing the Review screen.
 * Step 2 — confirmPosting(): hand the intentId + payload to the repository's
 *           atomic postIntent() transaction.
 *
 * The service never touches SQLite directly — that is the repository's job.
 * It only validates user input and enforces business rules that do not
 * require reading the live database state (those are checked inside the
 * DB transaction in SqliteMoneyRepository).
 */
public final class MoneyService {

    private static final int HISTORY_PAGE_SIZE = 50;

    private final MoneyRepository moneyRepository;
    private final SessionManager  sessionManager;

    public MoneyService(MoneyRepository moneyRepository, SessionManager sessionManager) {
        this.moneyRepository = moneyRepository;
        this.sessionManager  = sessionManager;
    }

    // -------------------------------------------------------------------------
    // DEMO FUNDING
    // -------------------------------------------------------------------------

    public Result<SubmissionIntent> prepareFunding(String accountId,
                                                   String amountRaw,
                                                   String note,
                                                   String category,
                                                   long nowMs) {
        if (!sessionManager.isUnlocked()) {
            return Result.error(ResultCode.LOCKED, "error_locked");
        }
        long cents;
        try {
            cents = MoneyParser.parsePositivePostingCents(amountRaw);
        } catch (IllegalArgumentException e) {
            return Result.error(ResultCode.VALIDATION_ERROR, e.getMessage());
        }
        OperationPayload payload = OperationPayload.funding(accountId, cents, note, category);
        return moneyRepository.prepareIntent(payload, nowMs);
    }

    // -------------------------------------------------------------------------
    // EXPENSE
    // -------------------------------------------------------------------------

    public Result<SubmissionIntent> prepareExpense(String accountId,
                                                   String amountRaw,
                                                   String note,
                                                   String category,
                                                   long nowMs) {
        if (!sessionManager.isUnlocked()) {
            return Result.error(ResultCode.LOCKED, "error_locked");
        }
        long cents;
        try {
            cents = MoneyParser.parsePositivePostingCents(amountRaw);
        } catch (IllegalArgumentException e) {
            return Result.error(ResultCode.VALIDATION_ERROR, e.getMessage());
        }
        OperationPayload payload = OperationPayload.expense(accountId, cents, note, category);
        return moneyRepository.prepareIntent(payload, nowMs);
    }

    // -------------------------------------------------------------------------
    // TRANSFER
    // -------------------------------------------------------------------------

    public Result<SubmissionIntent> prepareTransfer(String sourceId,
                                                    String destinationId,
                                                    String amountRaw,
                                                    String note,
                                                    long nowMs) {
        if (!sessionManager.isUnlocked()) {
            return Result.error(ResultCode.LOCKED, "error_locked");
        }
        if (sourceId == null || destinationId == null) {
            return Result.error(ResultCode.VALIDATION_ERROR, "error_account_required");
        }
        if (sourceId.equals(destinationId)) {
            return Result.error(ResultCode.VALIDATION_ERROR, "error_same_account");
        }
        long cents;
        try {
            cents = MoneyParser.parsePositivePostingCents(amountRaw);
        } catch (IllegalArgumentException e) {
            return Result.error(ResultCode.VALIDATION_ERROR, e.getMessage());
        }
        OperationPayload payload = OperationPayload.transfer(sourceId, destinationId,
                cents, note);
        return moneyRepository.prepareIntent(payload, nowMs);
    }

    // -------------------------------------------------------------------------
    // Confirm any prepared intent
    // -------------------------------------------------------------------------

    public Result<Receipt> confirmPosting(String intentId,
                                          OperationPayload payload,
                                          long nowMs) {
        if (!sessionManager.isUnlocked()) {
            return Result.error(ResultCode.LOCKED, "error_locked");
        }
        return moneyRepository.postIntent(intentId, payload, nowMs);
    }

    // -------------------------------------------------------------------------
    // Cancel
    // -------------------------------------------------------------------------

    public Result<Void> cancelPosting(String intentId, long nowMs) {
        return moneyRepository.cancelIntent(intentId, nowMs);
    }

    // -------------------------------------------------------------------------
    // Receipt and history
    // -------------------------------------------------------------------------

    public Result<Receipt> findReceipt(String operationId) {
        return moneyRepository.findReceipt(operationId);
    }

    public Result<TransactionDetail> getTransactionDetail(String operationId) {
        return moneyRepository.getTransactionDetail(operationId);
    }

    public Result<List<LedgerHistoryRow>> listHistory(String accountId, int page) {
        int offset = page * HISTORY_PAGE_SIZE;
        return moneyRepository.listHistory(accountId, HISTORY_PAGE_SIZE, offset);
    }

    public Result<Void> acknowledgeReceipt(String operationId, long nowMs) {
        return moneyRepository.acknowledgeReceipt(operationId, nowMs);
    }
}
