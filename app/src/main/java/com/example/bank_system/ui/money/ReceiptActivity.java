package com.example.bank_system.ui.money;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import com.example.bank_system.R;
import com.example.bank_system.RandNestApp;
import com.example.bank_system.common.Result;
import com.example.bank_system.domain.model.Receipt;
import com.example.bank_system.domain.service.MoneyService;
import com.example.bank_system.domain.util.MoneyFormatter;
import com.example.bank_system.ui.base.BaseProtectedActivity;
import com.example.bank_system.ui.dashboard.DashboardActivity;

import android.content.Intent;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * UI-12A — Posting receipt screen.
 *
 * Rules:
 *  - Only shown for a COMMITTED operation (read from money_operations).
 *  - Marks acknowledged_at_ms after displaying — once only.
 *  - Back from receipt returns to Dashboard (not to Review), clearing the
 *    stack so the user cannot accidentally re-confirm.
 *
 * Receives EXTRA_OPERATION_ID via Intent.
 */
public final class ReceiptActivity extends BaseProtectedActivity {

    public static final String EXTRA_OPERATION_ID = "extra_operation_id";

    private TextView tvOperationType;
    private TextView tvAmount;
    private TextView tvAccount;
    private TextView tvTimestamp;
    private TextView tvRef;
    private TextView tvNote;
    private TextView tvError;
    private Button   btnDone;

    private String operationId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_receipt);

        operationId = getIntent().getStringExtra(EXTRA_OPERATION_ID);

        tvOperationType = findViewById(R.id.tv_operation_type);
        tvAmount        = findViewById(R.id.tv_amount);
        tvAccount       = findViewById(R.id.tv_account);
        tvTimestamp     = findViewById(R.id.tv_timestamp);
        tvRef           = findViewById(R.id.tv_ref);
        tvNote          = findViewById(R.id.tv_note);
        tvError         = findViewById(R.id.tv_error);
        btnDone         = findViewById(R.id.btn_done);

        btnDone.setOnClickListener(v -> goToDashboard());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadReceipt();
    }

    private void loadReceipt() {
        if (operationId == null) { showError(); return; }

        MoneyService svc = RandNestApp.from(this).getMoneyService();
        getExecutor().execute(() -> {
            Result<Receipt> result = svc.findReceipt(operationId);
            // Acknowledge after display
            if (result.isOk()) {
                svc.acknowledgeReceipt(operationId, System.currentTimeMillis());
            }
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result.isOk()) {
                    render(result.getValue());
                } else {
                    showError();
                }
            });
        });
    }

    private void render(Receipt r) {
        tvOperationType.setText(friendlyType(r.operationType.name()));
        tvAmount.setText(MoneyFormatter.format(r.amountCents));

        // Show relevant account reference
        String acctRef = r.accountId != null ? shortRef(r.accountId) :
                         (r.sourceId != null ? shortRef(r.sourceId) + " → " +
                          shortRef(r.destinationId) : "—");
        tvAccount.setText(acctRef);

        // Format timestamp
        String ts = new SimpleDateFormat("dd MMM yyyy  HH:mm:ss",
                Locale.getDefault()).format(new Date(r.postedAtMs));
        tvTimestamp.setText(ts);
        tvRef.setText("Ref: " + r.operationId);

        if (r.note != null && !r.note.isEmpty()) {
            tvNote.setText(r.note);
            tvNote.setVisibility(View.VISIBLE);
        } else {
            tvNote.setVisibility(View.GONE);
        }
    }

    private void showError() {
        tvError.setVisibility(View.VISIBLE);
        tvError.setText(R.string.error_receipt_not_found);
    }

    private void goToDashboard() {
        Intent i = new Intent(this, DashboardActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    private static String friendlyType(String type) {
        switch (type) {
            case "DEMO_FUNDING":    return "Demo Funding";
            case "EXPENSE":         return "Expense";
            case "TRANSFER":        return "Transfer";
            case "BILL_SETTLEMENT": return "Bill Payment";
            default:                return type;
        }
    }

    private static String shortRef(String uuid) {
        return uuid == null ? "—" : "…" + uuid.substring(Math.max(0, uuid.length() - 8));
    }
}
