package com.example.bank_system.data.sqlite;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.util.Log;

import com.example.bank_system.common.Result;
import com.example.bank_system.common.ResultCode;
import com.example.bank_system.data.RandNestDbHelper;
import com.example.bank_system.data.repository.MoneyRepository;
import com.example.bank_system.domain.model.LedgerHistoryRow;
import com.example.bank_system.domain.model.LocalProfile;
import com.example.bank_system.domain.model.OperationPayload;
import com.example.bank_system.domain.model.OperationType;
import com.example.bank_system.domain.model.Receipt;
import com.example.bank_system.domain.model.SubmissionIntent;
import com.example.bank_system.domain.model.TransactionDetail;
import com.example.bank_system.domain.util.MoneyParser;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * SQLite implementation of MoneyRepository.
 *
 * The postIntent() method is the financial heart of the app.
 * It must be atomic: either all rows commit together or none do.
 *
 * Threading: every public method must be called on the app's single-thread
 * ExecutorService — never on the main thread.
 */
public final class SqliteMoneyRepository implements MoneyRepository {

    private static final String TAG = "SqliteMoneyRepo";

    private final RandNestDbHelper helper;

    public SqliteMoneyRepository(RandNestDbHelper helper) {
        this.helper = helper;
    }

    // =========================================================================
    // prepareIntent
    // =========================================================================

    @Override
    public Result<SubmissionIntent> prepareIntent(OperationPayload payload, long nowMs) {
        String intentId   = UUID.randomUUID().toString();
        String json       = payload.toCanonicalJson();
        String sha256     = sha256Hex(json);

        ContentValues cv = new ContentValues();
        cv.put("intent_id",      intentId);
        cv.put("operation_type", payload.type.name());
        cv.put("payload_json",   json);
        cv.put("payload_sha256", sha256);
        cv.put("intent_status",  "PREPARED");
        cv.put("created_at_ms",  nowMs);
        cv.put("updated_at_ms",  nowMs);

        try {
            helper.getWritableDatabase().insertOrThrow("operation_intents", null, cv);
            SubmissionIntent intent = new SubmissionIntent(
                    intentId, payload, json, sha256,
                    SubmissionIntent.Status.PREPARED, nowMs, nowMs, null);
            return Result.ok(intent);
        } catch (SQLiteException e) {
            Log.e(TAG, "prepareIntent failed", e);
            return Result.error(ResultCode.STORAGE_ERROR, "error_storage");
        }
    }

    // =========================================================================
    // postIntent  — THE ATOMIC POSTING TRANSACTION
    // =========================================================================

    @Override
    public Result<Receipt> postIntent(String intentId,
                                      OperationPayload payload,
                                      long nowMs) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            // ── 1. Load and validate the persisted intent ──────────────────
            IntentRow intent = queryIntent(db, intentId);
            if (intent == null) {
                return Result.error(ResultCode.NOT_FOUND, "error_intent_not_found");
            }

            // Payload digest must match — guards against tampered retries
            String submittedJson   = payload.toCanonicalJson();
            String submittedSha256 = sha256Hex(submittedJson);
            if (!submittedSha256.equals(intent.payloadSha256) ||
                !submittedJson.equals(intent.payloadJson)) {
                return Result.error(ResultCode.CONFLICT, "error_payload_changed");
            }
            if (!payload.type.name().equals(intent.operationType)) {
                return Result.error(ResultCode.CONFLICT, "error_payload_changed");
            }

            // ── 2. Handle terminal states ──────────────────────────────────
            if ("CANCELLED".equals(intent.status)) {
                return Result.error(ResultCode.ALREADY_CANCELLED, "error_already_cancelled");
            }
            if ("COMPLETED".equals(intent.status)) {
                // Safe retry — return existing receipt
                db.setTransactionSuccessful();
                Receipt existing = loadReceipt(db, intentId);
                if (existing == null) {
                    return Result.error(ResultCode.CORRUPT_DATA, "error_corrupt_data");
                }
                return Result.ok(existing);
            }

            // ── 3. Operation-specific validation and posting ───────────────
            Result<Receipt> postResult = executePosting(db, payload, intentId, nowMs);
            if (!postResult.isOk()) {
                return postResult; // rolls back on endTransaction
            }

            // ── 4. Mark intent COMPLETED ───────────────────────────────────
            ContentValues cv = new ContentValues();
            cv.put("intent_status", "COMPLETED");
            cv.put("updated_at_ms", nowMs);
            int updated = db.update("operation_intents", cv,
                    "intent_id = ? AND intent_status = 'PREPARED'",
                    new String[]{ intentId });
            if (updated != 1) {
                return Result.error(ResultCode.CONFLICT, "error_intent_state_changed");
            }

            db.setTransactionSuccessful();
            return postResult;

        } catch (ArithmeticException e) {
            Log.e(TAG, "Arithmetic overflow during posting", e);
            return Result.error(ResultCode.OVERFLOW, "error_amount_too_large");
        } catch (SQLiteException e) {
            Log.e(TAG, "postIntent SQL error", e);
            return Result.error(ResultCode.STORAGE_ERROR, "error_storage");
        } finally {
            db.endTransaction();
        }
    }

    // =========================================================================
    // Operation-specific posting logic
    // =========================================================================

    private Result<Receipt> executePosting(SQLiteDatabase db,
                                           OperationPayload payload,
                                           String intentId,
                                           long nowMs) {
        switch (payload.type) {
            case DEMO_FUNDING:    return postFunding(db, payload, intentId, nowMs);
            case EXPENSE:         return postExpense(db, payload, intentId, nowMs);
            case TRANSFER:        return postTransfer(db, payload, intentId, nowMs);
            case BILL_SETTLEMENT: return postBillSettlement(db, payload, intentId, nowMs);
            default:
                return Result.error(ResultCode.VALIDATION_ERROR, "error_unknown_type");
        }
    }

    // ── DEMO_FUNDING: one positive ledger entry ────────────────────────────

    private Result<Receipt> postFunding(SQLiteDatabase db, OperationPayload p,
                                        String intentId, long nowMs) {
        // Verify account ownership
        if (!accountOwnedByProfile(db, p.accountId)) {
            return Result.error(ResultCode.NOT_FOUND, "error_account_not_found");
        }
        // Check balance cap (balance + amount ≤ MAX_BALANCE_CENTS)
        long currentBalance = sumLedger(db, p.accountId);
        long newBalance     = Math.addExact(currentBalance, p.amountCents);
        if (newBalance > MoneyParser.MAX_BALANCE_CENTS) {
            return Result.error(ResultCode.OVERFLOW, "error_amount_too_large");
        }

        insertOperation(db, intentId, p.type, p.note, p.category, nowMs);
        insertLedgerEntry(db, intentId, p.accountId, p.amountCents);

        return Result.ok(buildReceipt(intentId, p, nowMs));
    }

    // ── EXPENSE: one negative ledger entry ────────────────────────────────

    private Result<Receipt> postExpense(SQLiteDatabase db, OperationPayload p,
                                        String intentId, long nowMs) {
        if (!accountOwnedByProfile(db, p.accountId)) {
            return Result.error(ResultCode.NOT_FOUND, "error_account_not_found");
        }
        long currentBalance = sumLedger(db, p.accountId);
        // BR-04: balance must not go below zero
        if (currentBalance < p.amountCents) {
            return Result.error(ResultCode.INSUFFICIENT_FUNDS, "error_insufficient_funds");
        }

        insertOperation(db, intentId, p.type, p.note, p.category, nowMs);
        insertLedgerEntry(db, intentId, p.accountId, Math.negateExact(p.amountCents));

        return Result.ok(buildReceipt(intentId, p, nowMs));
    }

    // ── TRANSFER: two ledger entries, same transaction ─────────────────────

    private Result<Receipt> postTransfer(SQLiteDatabase db, OperationPayload p,
                                         String intentId, long nowMs) {
        // BR-05: source and destination must be different accounts
        if (p.sourceId.equals(p.destinationId)) {
            return Result.error(ResultCode.VALIDATION_ERROR, "error_same_account");
        }
        if (!accountOwnedByProfile(db, p.sourceId) ||
            !accountOwnedByProfile(db, p.destinationId)) {
            return Result.error(ResultCode.NOT_FOUND, "error_account_not_found");
        }
        long sourceBalance = sumLedger(db, p.sourceId);
        if (sourceBalance < p.amountCents) {
            return Result.error(ResultCode.INSUFFICIENT_FUNDS, "error_insufficient_funds");
        }
        long destBalance = sumLedger(db, p.destinationId);
        long newDest     = Math.addExact(destBalance, p.amountCents);
        if (newDest > MoneyParser.MAX_BALANCE_CENTS) {
            return Result.error(ResultCode.OVERFLOW, "error_amount_too_large");
        }

        insertOperation(db, intentId, p.type, p.note, null, nowMs);
        insertLedgerEntry(db, intentId, p.sourceId,      Math.negateExact(p.amountCents));
        insertLedgerEntry(db, intentId, p.destinationId, p.amountCents);

        return Result.ok(buildReceipt(intentId, p, nowMs));
    }

    // ── BILL_SETTLEMENT: one negative entry + bill status update ──────────

    private Result<Receipt> postBillSettlement(SQLiteDatabase db, OperationPayload p,
                                               String intentId, long nowMs) {
        if (!accountOwnedByProfile(db, p.accountId)) {
            return Result.error(ResultCode.NOT_FOUND, "error_account_not_found");
        }
        // Bill must still be UNPAID
        long billAmount = getBillAmountIfUnpaid(db, p.billId, p.accountId);
        if (billAmount < 0) {
            return Result.error(ResultCode.CONFLICT, "error_bill_already_settled");
        }
        if (billAmount != p.amountCents) {
            return Result.error(ResultCode.CONFLICT, "error_bill_amount_mismatch");
        }
        long balance = sumLedger(db, p.accountId);
        if (balance < p.amountCents) {
            return Result.error(ResultCode.INSUFFICIENT_FUNDS, "error_insufficient_funds");
        }

        insertOperation(db, intentId, p.type, null, null, nowMs);
        insertLedgerEntry(db, intentId, p.accountId, Math.negateExact(p.amountCents));

        // Mark bill PAID — conditional update requires exactly 1 row
        ContentValues cv = new ContentValues();
        cv.put("bill_status",       "PAID");
        cv.put("paid_operation_id", intentId);
        cv.put("paid_at_ms",        nowMs);
        cv.put("updated_at_ms",     nowMs);
        int rows = db.update("planned_bills", cv,
                "bill_id = ? AND bill_status = 'UNPAID'",
                new String[]{ p.billId });
        if (rows != 1) {
            throw new SQLiteException("Bill status update affected " + rows + " rows");
        }

        return Result.ok(buildReceipt(intentId, p, nowMs));
    }

    // =========================================================================
    // cancelIntent
    // =========================================================================

    @Override
    public Result<Void> cancelIntent(String intentId, long nowMs) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("intent_status", "CANCELLED");
            cv.put("updated_at_ms", nowMs);
            // Only cancel PREPARED — ignore if already COMPLETED or CANCELLED
            helper.getWritableDatabase().update("operation_intents", cv,
                    "intent_id = ? AND intent_status = 'PREPARED'",
                    new String[]{ intentId });
            return Result.ok();
        } catch (SQLiteException e) {
            Log.e(TAG, "cancelIntent failed", e);
            return Result.error(ResultCode.STORAGE_ERROR, "error_storage");
        }
    }

    // =========================================================================
    // findReceipt
    // =========================================================================

    @Override
    public Result<Receipt> findReceipt(String operationId) {
        try (SQLiteDatabase db = helper.getReadableDatabase()) {
            Receipt r = loadReceipt(db, operationId);
            if (r == null) return Result.error(ResultCode.NOT_FOUND, "error_not_found");
            return Result.ok(r);
        } catch (SQLiteException e) {
            Log.e(TAG, "findReceipt failed", e);
            return Result.error(ResultCode.STORAGE_ERROR, "error_storage");
        }
    }

    // =========================================================================
    // listHistory
    // =========================================================================

    @Override
    public Result<List<LedgerHistoryRow>> listHistory(String accountId,
                                                       int limit, int offset) {
        String sql =
            "SELECT e.entry_id, e.operation_id, o.operation_type, o.posted_at_ms," +
            "       e.delta_cents, o.note, o.category" +
            " FROM ledger_entries AS e" +
            " JOIN money_operations AS o ON o.operation_id = e.operation_id" +
            " WHERE e.account_id = ?" +
            " ORDER BY o.posted_at_ms DESC, e.entry_id DESC" +
            " LIMIT ? OFFSET ?";

        try (SQLiteDatabase db = helper.getReadableDatabase();
             Cursor c = db.rawQuery(sql,
                     new String[]{ accountId,
                                   String.valueOf(limit),
                                   String.valueOf(offset) })) {
            List<LedgerHistoryRow> rows = new ArrayList<>(c.getCount());
            while (c.moveToNext()) {
                rows.add(new LedgerHistoryRow(
                        c.getLong(0),
                        c.getString(1),
                        OperationType.fromString(c.getString(2)),
                        c.getLong(3),
                        c.getLong(4),
                        c.isNull(5) ? null : c.getString(5),
                        c.isNull(6) ? null : c.getString(6)
                ));
            }
            return Result.ok(rows);
        } catch (SQLiteException e) {
            Log.e(TAG, "listHistory failed", e);
            return Result.error(ResultCode.STORAGE_ERROR, "error_storage");
        }
    }

    // =========================================================================
    // getTransactionDetail
    // =========================================================================

    @Override
    public Result<TransactionDetail> getTransactionDetail(String operationId) {
        String opSql =
            "SELECT o.operation_type, o.posted_at_ms, o.note, o.category," +
            "       pb.bill_id" +
            " FROM money_operations o" +
            " LEFT JOIN planned_bills pb ON pb.paid_operation_id = o.operation_id" +
            " WHERE o.operation_id = ?";

        String legSql =
            "SELECT e.account_id, a.account_name, e.delta_cents" +
            " FROM ledger_entries e" +
            " JOIN accounts a ON a.account_id = e.account_id" +
            " WHERE e.operation_id = ?" +
            " ORDER BY e.delta_cents DESC"; // credit first

        try (SQLiteDatabase db = helper.getReadableDatabase()) {

            // Load operation header
            OperationType opType;
            long          postedAtMs;
            String        note, category, billId;

            try (Cursor c = db.rawQuery(opSql, new String[]{ operationId })) {
                if (!c.moveToFirst()) {
                    return Result.error(ResultCode.NOT_FOUND, "error_not_found");
                }
                opType     = OperationType.fromString(c.getString(0));
                postedAtMs = c.getLong(1);
                note       = c.isNull(2) ? null : c.getString(2);
                category   = c.isNull(3) ? null : c.getString(3);
                billId     = c.isNull(4) ? null : c.getString(4);
            }

            // Load legs
            java.util.List<TransactionDetail.Leg> legs = new java.util.ArrayList<>();
            try (Cursor c = db.rawQuery(legSql, new String[]{ operationId })) {
                while (c.moveToNext()) {
                    legs.add(new TransactionDetail.Leg(
                            c.getString(0),  // account_id
                            c.getString(1),  // account_name
                            c.getLong(2)     // delta_cents
                    ));
                }
            }

            if (legs.isEmpty()) {
                return Result.error(ResultCode.CORRUPT_DATA, "error_corrupt_data");
            }

            return Result.ok(new TransactionDetail(
                    operationId, opType, postedAtMs,
                    note, category, legs, billId));

        } catch (SQLiteException e) {
            Log.e(TAG, "getTransactionDetail failed", e);
            return Result.error(ResultCode.STORAGE_ERROR, "error_storage");
        }
    }

    // =========================================================================
    // acknowledgeReceipt
    // =========================================================================

    @Override
    public Result<Void> acknowledgeReceipt(String operationId, long nowMs) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("acknowledged_at_ms", nowMs);
            helper.getWritableDatabase().update("operation_intents", cv,
                    "intent_id = ? AND intent_status = 'COMPLETED'" +
                    " AND acknowledged_at_ms IS NULL",
                    new String[]{ operationId });
            return Result.ok();
        } catch (SQLiteException e) {
            Log.e(TAG, "acknowledgeReceipt failed", e);
            return Result.error(ResultCode.STORAGE_ERROR, "error_storage");
        }
    }

    // =========================================================================
    // Private SQL helpers
    // =========================================================================

    private void insertOperation(SQLiteDatabase db, String operationId,
                                 OperationType type, String note,
                                 String category, long nowMs) {
        ContentValues cv = new ContentValues();
        cv.put("operation_id",   operationId);
        cv.put("operation_type", type.name());
        if (note     != null) cv.put("note",     note);
        if (category != null) cv.put("category", category);
        cv.put("posted_at_ms",   nowMs);
        db.insertOrThrow("money_operations", null, cv);
    }

    private void insertLedgerEntry(SQLiteDatabase db, String operationId,
                                   String accountId, long deltaCents) {
        ContentValues cv = new ContentValues();
        cv.put("operation_id", operationId);
        cv.put("account_id",   accountId);
        cv.put("delta_cents",  deltaCents);
        db.insertOrThrow("ledger_entries", null, cv);
    }

    /** Returns SUM(delta_cents) for an account, or 0 if no entries. */
    private long sumLedger(SQLiteDatabase db, String accountId) {
        try (Cursor c = db.rawQuery(
                "SELECT COALESCE(SUM(delta_cents),0) FROM ledger_entries WHERE account_id=?",
                new String[]{ accountId })) {
            return c.moveToFirst() ? c.getLong(0) : 0L;
        }
    }

    private boolean accountOwnedByProfile(SQLiteDatabase db, String accountId) {
        try (Cursor c = db.rawQuery(
                "SELECT 1 FROM accounts WHERE account_id=? AND profile_id=?",
                new String[]{ accountId,
                              String.valueOf(LocalProfile.PROFILE_ID) })) {
            return c.moveToFirst();
        }
    }

    /** Returns the bill amount_cents if bill is UNPAID, or -1 otherwise. */
    private long getBillAmountIfUnpaid(SQLiteDatabase db, String billId,
                                       String accountId) {
        try (Cursor c = db.rawQuery(
                "SELECT amount_cents FROM planned_bills" +
                " WHERE bill_id=? AND spending_account_id=? AND bill_status='UNPAID'",
                new String[]{ billId, accountId })) {
            return c.moveToFirst() ? c.getLong(0) : -1L;
        }
    }

    private IntentRow queryIntent(SQLiteDatabase db, String intentId) {
        try (Cursor c = db.rawQuery(
                "SELECT intent_status, payload_json, payload_sha256, operation_type" +
                " FROM operation_intents WHERE intent_id=?",
                new String[]{ intentId })) {
            if (!c.moveToFirst()) return null;
            return new IntentRow(c.getString(0), c.getString(1),
                                 c.getString(2), c.getString(3));
        }
    }

    private Receipt loadReceipt(SQLiteDatabase db, String operationId) {
        try (Cursor c = db.rawQuery(
                "SELECT o.operation_id, o.operation_type, o.posted_at_ms," +
                "       o.note, o.category," +
                "       e1.account_id AS acct1, e1.delta_cents AS delta1," +
                "       e2.account_id AS acct2" +
                " FROM money_operations o" +
                " LEFT JOIN ledger_entries e1 ON e1.operation_id=o.operation_id" +
                "      AND e1.delta_cents > 0" +   // credit leg (or single for expense/bill)
                " LEFT JOIN ledger_entries e2 ON e2.operation_id=o.operation_id" +
                "      AND e2.delta_cents < 0" +   // debit leg
                " WHERE o.operation_id=?" +
                " LIMIT 1",
                new String[]{ operationId })) {

            if (!c.moveToFirst()) return null;

            OperationType type    = OperationType.fromString(c.getString(1));
            long          delta1  = c.isNull(6) ? 0L : Math.abs(c.getLong(6));
            String        acct1   = c.isNull(5) ? null : c.getString(5);
            String        acct2   = c.isNull(7) ? null : c.getString(7);

            // Determine primary amount: credit amount for FUNDING/TRANSFER,
            // debit amount for EXPENSE/BILL_SETTLEMENT
            long amount = delta1 > 0 ? delta1 : 0L;
            if (amount == 0) {
                // Expense / bill settlement — read debit leg
                try (Cursor c2 = db.rawQuery(
                        "SELECT ABS(delta_cents) FROM ledger_entries" +
                        " WHERE operation_id=? AND delta_cents<0 LIMIT 1",
                        new String[]{ operationId })) {
                    if (c2.moveToFirst()) amount = c2.getLong(0);
                }
            }

            return new Receipt(
                    c.getString(0), type,
                    (type == OperationType.TRANSFER) ? null : acct1,
                    (type == OperationType.TRANSFER) ? acct2 : null,   // source (debit)
                    (type == OperationType.TRANSFER) ? acct1 : null,   // dest (credit)
                    amount,
                    c.isNull(3) ? null : c.getString(3),
                    c.isNull(4) ? null : c.getString(4),
                    c.getLong(2)
            );
        }
    }

    private Receipt buildReceipt(String intentId, OperationPayload p, long nowMs) {
        return new Receipt(
                intentId, p.type,
                p.accountId, p.sourceId, p.destinationId,
                p.amountCents, p.note, p.category, nowMs);
    }

    // =========================================================================
    // SHA-256
    // =========================================================================

    static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : hash) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    // ── Internal value object ──────────────────────────────────────────────

    private static final class IntentRow {
        final String status, payloadJson, payloadSha256, operationType;
        IntentRow(String status, String payloadJson,
                  String payloadSha256, String operationType) {
            this.status        = status;
            this.payloadJson   = payloadJson;
            this.payloadSha256 = payloadSha256;
            this.operationType = operationType;
        }
    }
}
