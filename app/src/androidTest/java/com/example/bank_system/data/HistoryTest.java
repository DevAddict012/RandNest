package com.example.bank_system.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.example.bank_system.common.Result;
import com.example.bank_system.data.repository.MoneyRepository;
import com.example.bank_system.data.sqlite.SqliteMoneyRepository;
import com.example.bank_system.domain.model.LedgerHistoryRow;
import com.example.bank_system.domain.model.OperationPayload;
import com.example.bank_system.domain.model.OperationType;
import com.example.bank_system.domain.model.Receipt;
import com.example.bank_system.domain.model.SubmissionIntent;
import com.example.bank_system.domain.model.TransactionDetail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import static org.junit.Assert.*;

/**
 * M06 instrumentation tests — history ordering, pagination, detail correctness.
 * Run with: .\gradlew.bat connectedDebugAndroidTest
 */
@RunWith(AndroidJUnit4.class)
public class HistoryTest {

    private RandNestDbHelper helper;
    private MoneyRepository  repo;

    private static final long   NOW      = 1_700_000_000_000L;
    private static final String SPEND_ID = "spend-m06-001";
    private static final String SAVE_ID  = "save-m06-002";

    @Before
    public void setUp() {
        Context ctx = ApplicationProvider.getApplicationContext();
        ctx.deleteDatabase(RandNestDbHelper.DB_NAME);
        helper = new RandNestDbHelper(ctx);

        SQLiteDatabase db = helper.getWritableDatabase();
        db.execSQL("INSERT INTO profiles (profile_id,display_name,setup_completed,created_at_ms)" +
                   " VALUES (1,'Tester',1," + NOW + ")");
        db.execSQL("INSERT INTO app_settings (profile_id) VALUES (1)");
        db.execSQL("INSERT INTO accounts (account_id,profile_id,account_name,account_type,created_at_ms)" +
                   " VALUES ('" + SPEND_ID + "',1,'Spending','SPENDING'," + NOW + ")");
        db.execSQL("INSERT INTO accounts (account_id,profile_id,account_name,account_type,created_at_ms)" +
                   " VALUES ('" + SAVE_ID + "',1,'Savings','SAVINGS'," + (NOW + 1) + ")");

        repo = new SqliteMoneyRepository(helper);
    }

    @After
    public void tearDown() {
        helper.close();
        ApplicationProvider.getApplicationContext()
                           .deleteDatabase(RandNestDbHelper.DB_NAME);
    }

    // ── History is newest-first ───────────────────────────────────────────

    @Test
    public void history_newestFirst_allOperationTypes() {
        // Post in chronological order: funding → expense → transfer
        Receipt fundReceipt = post(OperationPayload.funding(SPEND_ID, 100_000L, "opening", null), NOW + 1);
        Receipt expReceipt  = post(OperationPayload.expense(SPEND_ID, 10_000L, "coffee", "food"), NOW + 2);
        Receipt xfrReceipt  = post(OperationPayload.transfer(SPEND_ID, SAVE_ID, 5_000L, "savings"), NOW + 3);

        List<LedgerHistoryRow> rows = history(SPEND_ID);

        // Three entries — newest (transfer debit) first
        assertEquals(3, rows.size());

        // Row 0: transfer debit (most recent)
        assertEquals(xfrReceipt.operationId, rows.get(0).operationId);
        assertEquals(OperationType.TRANSFER,  rows.get(0).operationType);
        assertTrue("Transfer debit must be negative", rows.get(0).deltaCents < 0);

        // Row 1: expense
        assertEquals(expReceipt.operationId, rows.get(1).operationId);
        assertEquals(OperationType.EXPENSE,   rows.get(1).operationType);
        assertFalse("Expense must be a debit",  rows.get(1).isCredit());

        // Row 2: funding (oldest)
        assertEquals(fundReceipt.operationId, rows.get(2).operationId);
        assertEquals(OperationType.DEMO_FUNDING, rows.get(2).operationType);
        assertTrue("Funding must be a credit", rows.get(2).isCredit());
    }

    // ── Savings account sees the credit leg of the transfer ───────────────

    @Test
    public void savingsAccount_seesTransferCredit() {
        post(OperationPayload.funding(SPEND_ID, 100_000L, null, null), NOW + 1);
        Receipt xfr = post(OperationPayload.transfer(SPEND_ID, SAVE_ID, 20_000L, null), NOW + 2);

        List<LedgerHistoryRow> saveRows = history(SAVE_ID);
        assertEquals(1, saveRows.size());
        assertEquals(xfr.operationId, saveRows.get(0).operationId);
        assertTrue("Savings must see credit", saveRows.get(0).isCredit());
        assertEquals(20_000L, saveRows.get(0).deltaCents);
    }

    // ── Each account sees exactly its own legs ────────────────────────────

    @Test
    public void eachAccount_seesOnlyItsOwnLeg() {
        post(OperationPayload.funding(SPEND_ID, 100_000L, null, null), NOW + 1);
        post(OperationPayload.funding(SAVE_ID,   50_000L, null, null), NOW + 2);
        post(OperationPayload.transfer(SPEND_ID, SAVE_ID, 10_000L, null), NOW + 3);

        // Spending: 2 entries (funding + transfer debit)
        assertEquals(2, history(SPEND_ID).size());
        // Savings: 2 entries (funding + transfer credit)
        assertEquals(2, history(SAVE_ID).size());
    }

    // ── Pagination: 50-row page boundary ─────────────────────────────────

    @Test
    public void pagination_firstPage50_secondPageRemainder() {
        // Post 55 funding operations
        for (int i = 0; i < 55; i++) {
            post(OperationPayload.funding(SPEND_ID, 1_00L, null, null), NOW + i);
        }

        Result<List<LedgerHistoryRow>> page0 = repo.listHistory(SPEND_ID, 50, 0);
        Result<List<LedgerHistoryRow>> page1 = repo.listHistory(SPEND_ID, 50, 50);

        assertTrue(page0.isOk());
        assertTrue(page1.isOk());
        assertEquals("First page must have 50 rows",  50, page0.getValue().size());
        assertEquals("Second page must have 5 rows",   5, page1.getValue().size());
    }

    // ── Empty history returns empty list (not an error) ───────────────────

    @Test
    public void emptyHistory_returnsEmptyList_notError() {
        Result<List<LedgerHistoryRow>> result = repo.listHistory(SPEND_ID, 50, 0);
        assertTrue(result.isOk());
        assertTrue("Empty history must return an empty list, not null",
                result.getValue() != null && result.getValue().isEmpty());
    }

    // ── TransactionDetail: single-leg funding ─────────────────────────────

    @Test
    public void detail_funding_singleLeg_correctFields() {
        Receipt r = post(OperationPayload.funding(SPEND_ID, 300_000L, "initial deposit", null),
                NOW + 1);

        Result<TransactionDetail> result = repo.getTransactionDetail(r.operationId);
        assertTrue(result.isOk());

        TransactionDetail d = result.getValue();
        assertEquals(OperationType.DEMO_FUNDING, d.operationType);
        assertEquals(300_000L, d.amountCents());
        assertEquals("initial deposit", d.note);
        assertEquals(1, d.legs.size());
        assertTrue("Funding leg must be a credit", d.legs.get(0).isCredit());
        assertEquals(SPEND_ID, d.legs.get(0).accountId);
        assertEquals("Spending", d.legs.get(0).accountName);
        assertNull(d.linkedBillId);
    }

    // ── TransactionDetail: transfer shows both legs with account names ─────

    @Test
    public void detail_transfer_twoLegs_correctAccountNames() {
        post(OperationPayload.funding(SPEND_ID, 100_000L, null, null), NOW + 1);
        Receipt xfr = post(OperationPayload.transfer(SPEND_ID, SAVE_ID, 25_000L, "move savings"),
                NOW + 2);

        Result<TransactionDetail> result = repo.getTransactionDetail(xfr.operationId);
        assertTrue(result.isOk());

        TransactionDetail d = result.getValue();
        assertEquals(OperationType.TRANSFER, d.operationType);
        assertEquals(25_000L, d.amountCents());
        assertEquals("move savings", d.note);
        assertEquals(2, d.legs.size());

        // Credit leg first (ORDER BY delta_cents DESC)
        TransactionDetail.Leg credit = d.legs.get(0);
        TransactionDetail.Leg debit  = d.legs.get(1);
        assertTrue(credit.isCredit());
        assertFalse(debit.isCredit());
        assertEquals("Savings",  credit.accountName);
        assertEquals("Spending", debit.accountName);
        assertEquals( 25_000L, credit.deltaCents);
        assertEquals(-25_000L, debit.deltaCents);
    }

    // ── TransactionDetail: NOT_FOUND for nonexistent operation ───────────

    @Test
    public void detail_unknownOperation_returnsNotFound() {
        Result<TransactionDetail> result = repo.getTransactionDetail("nonexistent-op-id");
        assertFalse(result.isOk());
        assertEquals(com.example.bank_system.common.ResultCode.NOT_FOUND,
                result.getCode());
    }

    // ── History note and category preserved ──────────────────────────────

    @Test
    public void history_noteAndCategory_preserved() {
        post(OperationPayload.funding(SPEND_ID, 50_000L, null, null), NOW + 1);
        post(OperationPayload.expense(SPEND_ID, 5_000L, "lunch out", "food"), NOW + 2);

        List<LedgerHistoryRow> rows = history(SPEND_ID);
        // Row 0 is the expense (newest)
        assertEquals("lunch out", rows.get(0).note);
        assertEquals("food",      rows.get(0).category);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private Receipt post(OperationPayload payload, long nowMs) {
        Result<SubmissionIntent> prep = repo.prepareIntent(payload, nowMs);
        assertTrue("prepareIntent must succeed", prep.isOk());
        Result<Receipt> post = repo.postIntent(prep.getValue().intentId, payload, nowMs + 1);
        assertTrue("postIntent must succeed", post.isOk());
        return post.getValue();
    }

    private List<LedgerHistoryRow> history(String accountId) {
        Result<List<LedgerHistoryRow>> r = repo.listHistory(accountId, 50, 0);
        assertTrue(r.isOk());
        return r.getValue();
    }
}
