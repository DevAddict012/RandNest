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
import com.example.bank_system.domain.model.Receipt;
import com.example.bank_system.domain.model.SubmissionIntent;
import com.example.bank_system.domain.service.MoneyService;
import com.example.bank_system.domain.util.MoneyFormatter;
import com.example.bank_system.ui.base.BaseProtectedActivity;
import com.google.android.material.textfield.TextInputEditText;

/**
 * UI-08 — Add demo funds to a virtual account.
 *
 * Flow:
 *  ENTRY  → user enters amount + optional note → prepareFunding() → REVIEW
 *  REVIEW → shows amount, account name, simulation disclaimer → confirmPosting()
 *  DONE   → navigates to ReceiptActivity with operationId
 *
 * The intent is persisted before Review so a process kill during confirmation
 * does not leave the operation in an unknown state.
 *
 * Receives EXTRA_ACCOUNT_ID and EXTRA_ACCOUNT_NAME via Intent.
 */
public final class FundingActivity extends BaseProtectedActivity {

    public static final String EXTRA_ACCOUNT_ID   = "extra_account_id";
    public static final String EXTRA_ACCOUNT_NAME = "extra_account_name";

    // Views — entry form
    private View               formView;
    private TextInputEditText  etAmount;
    private TextInputEditText  etNote;
    private Button             btnPrepare;

    // Views — review panel
    private View               reviewView;
    private TextView           tvReviewAmount;
    private TextView           tvReviewAccount;
    private Button             btnConfirm;
    private Button             btnCancelReview;

    private TextView           tvError;
    private ProgressBar        progressBar;

    private String             accountId;
    private String             accountName;
    private SubmissionIntent   pendingIntent;
    private boolean            submitting = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_funding);

        accountId   = getIntent().getStringExtra(EXTRA_ACCOUNT_ID);
        accountName = getIntent().getStringExtra(EXTRA_ACCOUNT_NAME);

        formView        = findViewById(R.id.view_form);
        etAmount        = findViewById(R.id.et_amount);
        etNote          = findViewById(R.id.et_note);
        btnPrepare      = findViewById(R.id.btn_prepare);

        reviewView      = findViewById(R.id.view_review);
        tvReviewAmount  = findViewById(R.id.tv_review_amount);
        tvReviewAccount = findViewById(R.id.tv_review_account);
        btnConfirm      = findViewById(R.id.btn_confirm);
        btnCancelReview = findViewById(R.id.btn_cancel_review);

        tvError     = findViewById(R.id.tv_error);
        progressBar = findViewById(R.id.progress_bar);

        View btnBack = findViewById(R.id.btn_back);
        if (btnBack != null) btnBack.setOnClickListener(v -> handleBack());

        btnPrepare.setOnClickListener(v -> prepareFunding());
        btnConfirm.setOnClickListener(v -> confirmFunding());
        btnCancelReview.setOnClickListener(v -> cancelReview());
    }

    // ── Step 1: prepare ───────────────────────────────────────────────────

    private void prepareFunding() {
        if (submitting || accountId == null) return;
        clearError();

        String amountRaw = text(etAmount);
        String note      = text(etNote);

        setLoading(true);
        MoneyService svc = RandNestApp.from(this).getMoneyService();
        long nowMs = System.currentTimeMillis();

        getExecutor().execute(() -> {
            Result<SubmissionIntent> result =
                    svc.prepareFunding(accountId, amountRaw, note, null, nowMs);
            mainHandler.post(() -> {
                if (gone()) return;
                setLoading(false);
                if (result.isOk()) {
                    pendingIntent = result.getValue();
                    showReview(pendingIntent);
                } else {
                    showError(result.getMessageKey());
                }
            });
        });
    }

    private void showReview(SubmissionIntent intent) {
        tvReviewAmount.setText(MoneyFormatter.format(intent.payload.amountCents));
        tvReviewAccount.setText(accountName != null ? accountName : accountId);
        formView.setVisibility(View.GONE);
        reviewView.setVisibility(View.VISIBLE);
    }

    // ── Step 2: confirm ───────────────────────────────────────────────────

    private void confirmFunding() {
        if (submitting || pendingIntent == null) return;
        clearError();
        setLoading(true);

        MoneyService svc   = RandNestApp.from(this).getMoneyService();
        String       iId   = pendingIntent.intentId;
        var          pl    = pendingIntent.payload;
        long         nowMs = System.currentTimeMillis();

        getExecutor().execute(() -> {
            Result<Receipt> result = svc.confirmPosting(iId, pl, nowMs);
            mainHandler.post(() -> {
                if (gone()) return;
                setLoading(false);
                if (result.isOk()) {
                    openReceipt(result.getValue().operationId);
                } else {
                    showError(result.getMessageKey());
                    // If already completed, still navigate to existing receipt
                    if (result.getCode() ==
                            com.example.bank_system.common.ResultCode.ALREADY_COMPLETED) {
                        openReceipt(iId);
                    }
                }
            });
        });
    }

    // ── Cancel review (back from Review → cancel PREPARED intent) ─────────

    private void cancelReview() {
        if (pendingIntent != null) {
            String iId = pendingIntent.intentId;
            getExecutor().execute(() ->
                    RandNestApp.from(this).getMoneyService()
                               .cancelPosting(iId, System.currentTimeMillis()));
        }
        pendingIntent = null;
        reviewView.setVisibility(View.GONE);
        formView.setVisibility(View.VISIBLE);
    }

    private void handleBack() {
        if (reviewView.getVisibility() == View.VISIBLE) {
            cancelReview();
        } else {
            finish();
        }
    }

    // ── Navigation ────────────────────────────────────────────────────────

    private void openReceipt(String operationId) {
        Intent i = new Intent(this, ReceiptActivity.class);
        i.putExtra(ReceiptActivity.EXTRA_OPERATION_ID, operationId);
        startActivity(i);
        finish();
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void setLoading(boolean loading) {
        submitting = loading;
        btnPrepare.setEnabled(!loading);
        btnConfirm.setEnabled(!loading);
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    private void showError(String key) {
        tvError.setText(resolveError(key));
        tvError.setVisibility(View.VISIBLE);
    }

    private void clearError() {
        tvError.setVisibility(View.GONE);
    }

    private boolean gone() {
        return isFinishing() || isDestroyed();
    }

    private static String text(TextInputEditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }

    private String resolveError(String key) {
        if (key == null) return getString(R.string.error_unknown);
        switch (key) {
            case "error_amount_required":        return getString(R.string.error_amount_required);
            case "error_amount_invalid":         return getString(R.string.error_amount_invalid);
            case "error_amount_must_be_positive":return getString(R.string.error_amount_must_be_positive);
            case "error_amount_too_large":       return getString(R.string.error_amount_too_large);
            case "error_account_not_found":      return getString(R.string.error_account_not_found);
            case "error_locked":                 return getString(R.string.error_locked);
            default:                             return getString(R.string.error_storage);
        }
    }
}
