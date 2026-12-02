package com.example.bank_system.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.example.bank_system.common.Result;
import com.example.bank_system.common.ResultCode;
import com.example.bank_system.data.repository.MoneyRepository;
import com.example.bank_system.data.sqlite.SqliteMoneyRepository;
import com.example.bank_system.domain.model.LedgerHistoryRow;
import com.example.bank_system.domain.model.OperationPayload;
import com.example.bank_system.domain.model.Receipt;
import com.example.bank_system.domain.model.SubmissionIntent;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import static org.junit.Assert.*;

/**
 * M04 instrumentation tests: FT-01 through FT-07, FT-14.
 * Run with: .\gradlew.bat connectedDebugAndroidTest
 */
@RunWith(AndroidJUnit4.class)
public class PostingTest {

    private RandNestDbHelper  helper;
    private MoneyRepository   repo;
    private static final long NOW = 1_700_000_000_000L;

    // Two test account IDs
    private static final String SPEND_ID = "spend-acct-uuid-001";
    private static final String SAVE_ID  = "save-acct-uuid-002";

    @Before
    public void setUp() {
        Context ctx = ApplicationProvider.getApplicationContext();
        ctx.deleteDatabase(RandNestDbHelper.DB_NAME);
        helper = new RandNestDbHelper(ctx);

        SQLiteDatabase db = helper.getWritableDatabase();
        db.execSQL("INSERT INTO profiles (profile_id, display_name, setup_completed, created_at_ms)" +
                   " VALUES (1,'Tester',1," + NOW + ")");
        db.execSQL("INSERT INTO app_settings (profile_id) VALUES (1)");
        db.execSQL("INSERT INTO accounts (account_id,profile_id,account_name,account_type,created_at_ms)" +
                   " VALUES ('" + SPEND_ID + "',1,'Spending','SPENDING'," + NOW + ")");
        db.execSQL("INSERT INTO accounts (account_id,profile_id,account_name,account_type,created_at_ms)" +
                   " VALUES ('" + SAVE_ID + "',1,'Savings','SAVINGS'," + (NOW+1) + ")");

        repo = new SqliteMoneyRepository(helper);
    }

    @After
    public void tearDown() {
        helper.close();
        ApplicationProvider.getApplicationContext()
                           .deleteDatabase(RandNestDbHelper.DB_NAME);
    }

    // ── FT-01: Fund R1,000 once ───────────────────────────────────────────

    @Test
    public void FT01_fundOnce_balanceIncreasesExactly() {
        long cents = 100_000L; // R1,000.00
        Receipt r  = postFunding(SPEND_ID, cents);

        assertEquals(cents, r.amountCents);
        assertEquals(cents, readBalance(SPEND_ID));

        // Exactly one ledger entry
        List<LedgerHistoryRow> history = listHistory(SPEND_ID);
        assertEquals(1, history.size());
        assertTrue(history.get(0).isCredit());
        assertEquals(cents, history.get(0).deltaCents);
    }

    // ── FT-02: Expense R125.75 from R1,000 ───────────────────────────────

    @Test
    public void FT02_expense_exactCentsDeducted() {
        postFunding(SPEND_ID, 100_000L);
        long expenseCents = 12_575L; // R125.75

        OperationPayload payload = OperationPayload.expense(SPEND_ID, expenseCents, null, null);
        Result<SubmissionIntent> prepared = repo.prepareIntent(payload, NOW + 1);
        assertTrue(prepared.isOk());
        Result<Receipt> confirmed = repo.postIntent(
                prepared.getValue().intentId, payload, NOW + 2);
        assertTrue(confirmed.isOk());

        long expectedBalance = 100_000L - 12_575L; // 87,425 cents = R874.25
        assertEquals(expectedBalance, readBalance(SPEND_ID));
    }

    // ── FT-03: Transfer R350 between accounts ────────────────────────────

    @Test
    public void FT03_transfer_atomicTwoLegs_zeroNet() {
        postFunding(SPEND_ID, 100_000L); // R1,000
        postFunding(SAVE_ID,   20_000L); // R200

        long amount = 35_000L; // R350
        OperationPayload payload = OperationPayload.transfer(SPEND_ID, SAVE_ID, amount, null);
        Result<SubmissionIntent> prep = repo.prepareIntent(payload, NOW + 10);
        assertTrue(prep.isOk());
        Result<Receipt> result = repo.postIntent(prep.getValue().intentId, payload, NOW + 11);
        assertTrue(result.isOk());

        assertEquals(65_000L, readBalance(SPEND_ID)); // R650
        assertEquals(55_000L, readBalance(SAVE_ID));  // R550

        // Two ledger entries, zero net
        long spendDelta = sumLedgerDelta(SPEND_ID);
        long saveDelta  = sumLedgerDelta(SAVE_ID);
        assertEquals(0L, spendDelta + saveDelta);
    }

    // ── FT-04: Insufficient funds rejected ───────────────────────────────

    @Test
    public void FT04_insufficientFunds_rejected() {
        postFunding(SPEND_ID, 10_000L); // R100

        OperationPayload payload = OperationPayload.expense(SPEND_ID, 20_000L, null, null);
        Result<SubmissionIntent> prep = repo.prepareIntent(payload, NOW + 1);
        Result<Receipt> result = repo.postIntent(prep.getValue().intentId, payload, NOW + 2);

        assertFalse(result.isOk());
        assertEquals(ResultCode.INSUFFICIENT_FUNDS, result.getCode());
        assertEquals(10_000L, readBalance(SPEND_ID)); // unchanged
    }

    // ── FT-05: Same-account transfer rejected ────────────────────────────

    @Test
    public void FT05_sameAccountTransfer_rejected() {
        postFunding(SPEND_ID, 100_000L);
        OperationPayload payload = OperationPayload.transfer(SPEND_ID, SPEND_ID, 10_000L, null);
        Result<SubmissionIntent> prep = repo.prepareIntent(payload, NOW + 1);
        Result<Receipt> result = repo.postIntent(prep.getValue().intentId, payload, NOW + 2);

        assertFalse(result.isOk());
        assertEquals(ResultCode.VALIDATION_ERROR, result.getCode());
    }

    // ── FT-06: Double-confirm same intent returns existing receipt ────────

    @Test
    public void FT06_doubleConfirm_onlyOnePosting() {
        OperationPayload payload = OperationPayload.funding(SPEND_ID, 100_000L, null, null);
        Result<SubmissionIntent> prep = repo.prepareIntent(payload, NOW);
        String iId = prep.getValue().intentId;

        repo.postIntent(iId, payload, NOW + 1);
        Result<Receipt> second = repo.postIntent(iId, payload, NOW + 2);

        assertEquals(ResultCode.ALREADY_COMPLETED, second.getCode());
        // Balance only incremented once
        assertEquals(100_000L, readBalance(SPEND_ID));
        assertEquals(1, listHistory(SPEND_ID).size());
    }

    // ── FT-07: Cancelled intent cannot be posted ─────────────────────────

    @Test
    public void FT07_cancelledIntent_cannotPost() {
        OperationPayload payload = OperationPayload.funding(SPEND_ID, 100_000L, null, null);
        Result<SubmissionIntent> prep = repo.prepareIntent(payload, NOW);
        String iId = prep.getValue().intentId;

        repo.cancelIntent(iId, NOW + 1);
        Result<Receipt> result = repo.postIntent(iId, payload, NOW + 2);

        assertFalse(result.isOk());
        assertEquals(ResultCode.ALREADY_CANCELLED, result.getCode());
        assertEquals(0L, readBalance(SPEND_ID));
    }

    // ── FT-14: Amount above MAX_POSTING_CENTS rejected ───────────────────

    @Test
    public void FT14_oversizedAmount_rejectedByParser() {
        try {
            com.example.bank_system.domain.util.MoneyParser.parsePositivePostingCents("10000001");
            fail("Should throw");
        } catch (IllegalArgumentException e) {
            assertEquals("error_amount_too_large", e.getMessage());
        }
    }

    // ── History: newest-first ordering ───────────────────────────────────

    @Test
    public void history_newestFirst() {
        postFunding(SPEND_ID, 50_000L);
        // Small expense after
        OperationPayload p2 = OperationPayload.expense(SPEND_ID, 5_000L, "coffee", null);
        Result<SubmissionIntent> prep2 = repo.prepareIntent(p2, NOW + 100);
        repo.postIntent(prep2.getValue().intentId, p2, NOW + 101);

        List<LedgerHistoryRow> rows = listHistory(SPEND_ID);
        assertEquals(2, rows.size());
        // Newest (expense) first
        assertFalse(rows.get(0).isCredit());
        assertTrue(rows.get(1).isCredit());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private Receipt postFunding(String accountId, long cents) {
        OperationPayload payload = OperationPayload.funding(accountId, cents, null, null);
        Result<SubmissionIntent> prep = repo.prepareIntent(payload, NOW);
        Result<Receipt>          post = repo.postIntent(prep.getValue().intentId, payload, NOW + 1);
        assertTrue("Funding must succeed", post.isOk());
        return post.getValue();
    }

    private long readBalance(String accountId) {
        SQLiteDatabase db = helper.getReadableDatabase();
        android.database.Cursor c = db.rawQuery(
            "SELECT COALESCE(SUM(delta_cents),0) FROM ledger_entries WHERE account_id=?",
            new String[]{ accountId });
        try { return c.moveToFirst() ? c.getLong(0) : 0L; } finally { c.close(); }
    }

    private long sumLedgerDelta(String accountId) {
        return readBalance(accountId);
    }

    private List<LedgerHistoryRow> listHistory(String accountId) {
        Result<List<LedgerHistoryRow>> r = repo.listHistory(accountId, 50, 0);
        assertTrue(r.isOk());
        return r.getValue();
    }
}
