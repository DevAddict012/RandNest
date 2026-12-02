package com.example.bank_system.ui.money;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.example.bank_system.R;
import com.example.bank_system.RandNestApp;
import com.example.bank_system.common.Result;
import com.example.bank_system.domain.model.SubmissionIntent;
import com.example.bank_system.domain.model.VirtualAccount;
import com.example.bank_system.domain.service.AccountService;
import com.example.bank_system.domain.service.MoneyService;
import com.example.bank_system.ui.base.BaseProtectedActivity;
import com.google.android.material.textfield.TextInputEditText;

import java.util.ArrayList;
import java.util.List;

/**
 * UI-10 (form half) — Select source, destination, amount and optional note,
 * then prepare a TRANSFER intent and hand off to TransferReviewActivity.
 *
 * Rules:
 *  - Source is pre-filled from EXTRA_SOURCE_ACCOUNT_ID if provided (coming
 *    from AccountDetailActivity), otherwise the user picks from a spinner.
 *  - Destination must be a different owned account.
 *  - Same-account selection is caught here and in the posting engine.
 *  - The intent is PREPARED before Review opens — survives process death.
 */
public final class TransferActivity extends BaseProtectedActivity {

    public static final String EXTRA_SOURCE_ACCOUNT_ID   = "extra_source_account_id";
    public static final String EXTRA_SOURCE_ACCOUNT_NAME = "extra_source_account_name";

    private Spinner           spinnerSource;
    private Spinner           spinnerDest;
    private TextInputEditText etAmount;
    private TextInputEditText etNote;
    private Button            btnReview;
    private ProgressBar       progressBar;
    private TextView          tvError;

    private List<VirtualAccount> accounts = new ArrayList<>();
    private String               preselectedSourceId;
    private boolean              submitting = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_transfer);

        preselectedSourceId = getIntent().getStringExtra(EXTRA_SOURCE_ACCOUNT_ID);

        spinnerSource = findViewById(R.id.spinner_source);
        spinnerDest   = findViewById(R.id.spinner_dest);
        etAmount      = findViewById(R.id.et_amount);
        etNote        = findViewById(R.id.et_note);
        btnReview     = findViewById(R.id.btn_review);
        progressBar   = findViewById(R.id.progress_bar);
        tvError       = findViewById(R.id.tv_error);

        View btnBack = findViewById(R.id.btn_back);
        if (btnBack != null) btnBack.setOnClickListener(v -> finish());

        btnReview.setOnClickListener(v -> prepareTransfer());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadAccounts();
    }

    // ── Load all accounts into spinners ───────────────────────────────────

    private void loadAccounts() {
        showLoading(true);
        AccountService svc = RandNestApp.from(this).getAccountService();
        getExecutor().execute(() -> {
            Result<List<VirtualAccount>> result = svc.getAccounts();
            mainHandler.post(() -> {
                if (gone()) return;
                showLoading(false);
                if (result.isOk()) {
                    accounts = result.getValue();
                    populateSpinners();
                } else {
                    showError(getString(R.string.error_storage));
                }
            });
        });
    }

    private void populateSpinners() {
        if (accounts.isEmpty()) {
            showError(getString(R.string.error_no_accounts_for_transfer));
            btnReview.setEnabled(false);
            return;
        }

        List<String> names = new ArrayList<>();
        int preselectedIdx = 0;
        for (int i = 0; i < accounts.size(); i++) {
            VirtualAccount a = accounts.get(i);
            names.add(a.getAccountName() + " (" + a.getAccountType().name() + ")");
            if (a.getAccountId().equals(preselectedSourceId)) preselectedIdx = i;
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);

        spinnerSource.setAdapter(adapter);
        spinnerDest.setAdapter(adapter);

        spinnerSource.setSelection(preselectedIdx);
        // Default destination: first account that is NOT the source
        int destIdx = (preselectedIdx == 0 && accounts.size() > 1) ? 1 : 0;
        spinnerDest.setSelection(destIdx);
    }

    // ── Prepare transfer intent ───────────────────────────────────────────

    private void prepareTransfer() {
        if (submitting || accounts.isEmpty()) return;
        clearError();

        int    srcIdx  = spinnerSource.getSelectedItemPosition();
        int    dstIdx  = spinnerDest.getSelectedItemPosition();
        String srcId   = (srcIdx >= 0 && srcIdx < accounts.size())
                         ? accounts.get(srcIdx).getAccountId() : null;
        String dstId   = (dstIdx >= 0 && dstIdx < accounts.size())
                         ? accounts.get(dstIdx).getAccountId() : null;
        String srcName = (srcIdx >= 0 && srcIdx < accounts.size())
                         ? accounts.get(srcIdx).getAccountName() : "";
        String dstName = (dstIdx >= 0 && dstIdx < accounts.size())
                         ? accounts.get(dstIdx).getAccountName() : "";

        if (srcId != null && srcId.equals(dstId)) {
            showError(getString(R.string.error_same_account));
            return;
        }

        String amountRaw = text(etAmount);
        String note      = text(etNote);

        setLoading(true);
        MoneyService svc   = RandNestApp.from(this).getMoneyService();
        long         nowMs = System.currentTimeMillis();

        final String finalSrcId   = srcId;
        final String finalDstId   = dstId;
        final String finalSrcName = srcName;
        final String finalDstName = dstName;

        getExecutor().execute(() -> {
            Result<SubmissionIntent> result =
                    svc.prepareTransfer(finalSrcId, finalDstId, amountRaw, note, nowMs);
            mainHandler.post(() -> {
                if (gone()) return;
                setLoading(false);
                if (result.isOk()) {
                    openReview(result.getValue(), finalSrcName, finalDstName);
                } else {
                    showError(resolveError(result.getMessageKey()));
                }
            });
        });
    }

    private void openReview(SubmissionIntent intent,
                            String srcName, String dstName) {
        Intent i = new Intent(this, TransferReviewActivity.class);
        i.putExtra(TransferReviewActivity.EXTRA_INTENT_ID,   intent.intentId);
        i.putExtra(TransferReviewActivity.EXTRA_AMOUNT_CENTS, intent.payload.amountCents);
        i.putExtra(TransferReviewActivity.EXTRA_SOURCE_ID,    intent.payload.sourceId);
        i.putExtra(TransferReviewActivity.EXTRA_DEST_ID,      intent.payload.destinationId);
        i.putExtra(TransferReviewActivity.EXTRA_SOURCE_NAME,  srcName);
        i.putExtra(TransferReviewActivity.EXTRA_DEST_NAME,    dstName);
        i.putExtra(TransferReviewActivity.EXTRA_NOTE,
                   intent.payload.note != null ? intent.payload.note : "");
        startActivity(i);
        // Don't finish — user can come back and edit if they cancel review
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private void setLoading(boolean loading) {
        submitting = loading;
        btnReview.setEnabled(!loading);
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

    private static String text(TextInputEditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }

    private String resolveError(String key) {
        if (key == null) return getString(R.string.error_unknown);
        switch (key) {
            case "error_amount_required":         return getString(R.string.error_amount_required);
            case "error_amount_invalid":          return getString(R.string.error_amount_invalid);
            case "error_amount_must_be_positive": return getString(R.string.error_amount_must_be_positive);
            case "error_amount_too_large":        return getString(R.string.error_amount_too_large);
            case "error_same_account":            return getString(R.string.error_same_account);
            case "error_account_required":        return getString(R.string.error_account_not_found);
            case "error_locked":                  return getString(R.string.error_locked);
            default:                              return getString(R.string.error_storage);
        }
    }
}
