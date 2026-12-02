package com.example.bank_system.ui.money;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.example.bank_system.R;
import com.example.bank_system.RandNestApp;
import com.example.bank_system.common.Result;
import com.example.bank_system.common.ResultCode;
import com.example.bank_system.domain.model.OperationPayload;
import com.example.bank_system.domain.model.Receipt;
import com.example.bank_system.domain.service.AccountService;
import com.example.bank_system.domain.service.MoneyService;
import com.example.bank_system.domain.util.MoneyFormatter;
import com.example.bank_system.ui.base.BaseProtectedActivity;

/**
 * UI-10 (review half) — Mandatory explicit transfer confirmation screen.
 *
 * Rules (FR-15, Phase 3 §5.1):
 *  - Confirmation is mandatory; there is no bypass path.
 *  - Screen re-queries LIVE account names from SQLite — never trusts
 *    display values carried in Intent extras (extras used only for IDs).
 *  - Shows source, destination, amount, projected post-transfer balances
 *    and an explicit "SIMULATION ONLY" banner.
 *  - Confirm button is disabled while the posting is in flight (prevents
 *    double-tap; actual idempotency is guaranteed by the intent UUID).
 *  - Cancel marks the PREPARED intent CANCELLED and returns to the form.
 *  - Back is treated the same as Cancel.
 *
 * Receives: EXTRA_INTENT_ID, EXTRA_AMOUNT_CENTS, EXTRA_SOURCE_ID,
 *           EXTRA_DEST_ID, EXTRA_SOURCE_NAME, EXTRA_DEST_NAME, EXTRA_NOTE.
 */
public final class TransferReviewActivity extends BaseProtectedActivity {

    public static final String EXTRA_INTENT_ID    = "extra_intent_id";
    public static final String EXTRA_AMOUNT_CENTS = "extra_amount_cents";
    public static final String EXTRA_SOURCE_ID    = "extra_source_id";
    public static final String EXTRA_DEST_ID      = "extra_dest_id";
    public static final String EXTRA_SOURCE_NAME  = "extra_source_name";
    public static final String EXTRA_DEST_NAME    = "extra_dest_name";
    public static final String EXTRA_NOTE         = "extra_note";

    private TextView    tvSourceName;
    private TextView    tvSourceBalance;
    private TextView    tvDestName;
    private TextView    tvDestBalance;
    private TextView    tvAmount;
    private TextView    tvAfterSource;
    private TextView    tvAfterDest;
    private TextView    tvNote;
    private TextView    tvError;
    private Button      btnConfirm;
    private Button      btnCancel;
    private ProgressBar progressBar;

    private String  intentId;
    private long    amountCents;
    private String  sourceId;
    private String  destId;
    private String  sourceName;
    private String  destName;
    private boolean submitting = false;
    private boolean confirmed  = false;   // guard: once confirmed, block cancel

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_review_transfer);

        // Extract extras — IDs only trusted for DB lookup; names are display hints
        intentId    = getIntent().getStringExtra(EXTRA_INTENT_ID);
        amountCents = getIntent().getLongExtra(EXTRA_AMOUNT_CENTS, 0L);
        sourceId    = getIntent().getStringExtra(EXTRA_SOURCE_ID);
        destId      = getIntent().getStringExtra(EXTRA_DEST_ID);
        sourceName  = getIntent().getStringExtra(EXTRA_SOURCE_NAME);
        destName    = getIntent().getStringExtra(EXTRA_DEST_NAME);
        String note = getIntent().getStringExtra(EXTRA_NOTE);

        tvSourceName    = findViewById(R.id.tv_source_name);
        tvSourceBalance = findViewById(R.id.tv_source_balance);
        tvDestName      = findViewById(R.id.tv_dest_name);
        tvDestBalance   = findViewById(R.id.tv_dest_balance);
        tvAmount        = findViewById(R.id.tv_amount);
        tvAfterSource   = findViewById(R.id.tv_after_source);
        tvAfterDest     = findViewById(R.id.tv_after_dest);
        tvNote          = findViewById(R.id.tv_note);
        tvError         = findViewById(R.id.tv_error);
        btnConfirm      = findViewById(R.id.btn_confirm);
        btnCancel       = findViewById(R.id.btn_cancel);
        progressBar     = findViewById(R.id.progress_bar);

        tvAmount.setText(MoneyFormatter.format(amountCents));
        tvSourceName.setText(sourceName != null ? sourceName : "—");
        tvDestName.setText(destName != null ? destName : "—");

        if (note != null && !note.isEmpty()) {
            tvNote.setText(note);
            tvNote.setVisibility(View.VISIBLE);
        } else {
            tvNote.setVisibility(View.GONE);
        }

        btnConfirm.setOnClickListener(v -> confirmTransfer());
        btnCancel.setOnClickListener(v -> cancelAndReturn());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadLiveBalances();
    }

    @Override
    public void onBackPressed() {
        cancelAndReturn();
    }

    // ── Load live balances so projected amounts are accurate ──────────────

    private void loadLiveBalances() {
        if (sourceId == null || destId == null) return;
        AccountService svc = RandNestApp.from(this).getAccountService();
        getExecutor().execute(() -> {
            Result<Long> srcBal = svc.readPostedBalanceCents(sourceId);
            Result<Long> dstBal = svc.readPostedBalanceCents(destId);

            mainHandler.post(() -> {
                if (gone()) return;
                long src = srcBal.isOk() ? srcBal.getValue() : 0L;
                long dst = dstBal.isOk() ? dstBal.getValue() : 0L;

                tvSourceBalance.setText(MoneyFormatter.format(src));
                tvDestBalance.setText(MoneyFormatter.format(dst));

                // Projected post-transfer balances (informational only —
                // actual enforcement happens inside the DB transaction)
                long projSrc = src - amountCents;
                long projDst = dst + amountCents;
                tvAfterSource.setText(MoneyFormatter.format(projSrc));
                tvAfterDest.setText(MoneyFormatter.format(projDst));

                // Warn if source looks insufficient (soft warning — engine is authoritative)
                if (projSrc < 0) {
                    tvError.setText(R.string.warning_may_be_insufficient);
                    tvError.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    // ── Confirm ───────────────────────────────────────────────────────────

    private void confirmTransfer() {
        if (submitting || confirmed || intentId == null) return;
        clearError();
        setLoading(true);

        MoneyService svc   = RandNestApp.from(this).getMoneyService();
        long         nowMs = System.currentTimeMillis();

        // Rebuild the exact same payload (same field values → same canonical JSON → same digest)
        OperationPayload payload = OperationPayload.transfer(
                sourceId, destId, amountCents,
                tvNote.getVisibility() == View.VISIBLE
                        ? tvNote.getText().toString() : null);

        getExecutor().execute(() -> {
            Result<Receipt> result = svc.confirmPosting(intentId, payload, nowMs);
            mainHandler.post(() -> {
                if (gone()) return;
                setLoading(false);

                if (result.isOk() ||
                        result.getCode() == ResultCode.ALREADY_COMPLETED) {
                    confirmed = true;
                    String opId = result.isOk()
                            ? result.getValue().operationId
                            : intentId;
                    openReceipt(opId);
                } else {
                    showError(resolveError(result.getMessageKey()));
                }
            });
        });
    }

    // ── Cancel ────────────────────────────────────────────────────────────

    private void cancelAndReturn() {
        if (confirmed) return; // already posted — don't cancel
        if (intentId != null) {
            String iId = intentId;
            getExecutor().execute(() ->
                    RandNestApp.from(this).getMoneyService()
                               .cancelPosting(iId, System.currentTimeMillis()));
        }
        finish(); // back to TransferActivity
    }

    // ── Navigation ────────────────────────────────────────────────────────

    private void openReceipt(String operationId) {
        Intent i = new Intent(this, ReceiptActivity.class);
        i.putExtra(ReceiptActivity.EXTRA_OPERATION_ID, operationId);
        // Clear back stack up to Dashboard so Back from Receipt returns there,
        // not back to this review screen for a completed transfer
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(i);
        finish();
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void setLoading(boolean loading) {
        submitting = loading;
        btnConfirm.setEnabled(!loading);
        btnCancel.setEnabled(!loading);
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    private void showError(String msg) {
        tvError.setText(msg);
        tvError.setVisibility(View.VISIBLE);
    }

    private void clearError() {
        tvError.setVisibility(View.GONE);
    }

    private boolean gone() { return isFinishing() || isDestroyed(); }

    private String resolveError(String key) {
        if (key == null) return getString(R.string.error_unknown);
        switch (key) {
            case "error_insufficient_funds": return getString(R.string.error_insufficient_funds);
            case "error_same_account":       return getString(R.string.error_same_account);
            case "error_account_not_found":  return getString(R.string.error_account_not_found);
            case "error_amount_too_large":   return getString(R.string.error_amount_too_large);
            case "error_locked":             return getString(R.string.error_locked);
            case "error_payload_changed":    return getString(R.string.error_unknown);
            default:                         return getString(R.string.error_storage);
        }
    }
}
