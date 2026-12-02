package com.example.bank_system.ui.history;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.example.bank_system.R;
import com.example.bank_system.RandNestApp;
import com.example.bank_system.common.Result;
import com.example.bank_system.domain.model.TransactionDetail;
import com.example.bank_system.domain.service.MoneyService;
import com.example.bank_system.domain.util.MoneyFormatter;
import com.example.bank_system.ui.base.BaseProtectedActivity;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * UI-12 — Full transaction detail.
 *
 * Rules (FR-18):
 *  - Shows: type, amount, all ledger legs with account names, timestamp,
 *    category, note, internal reference ID, and linked bill ID when present.
 *  - Data is always read from SQLite using the operation ID — never from
 *    Intent extras.
 *  - Posted transactions are immutable; this screen has no edit/delete.
 *  - For transfers, both legs are shown with their account names and signed amounts.
 *
 * Receives EXTRA_OPERATION_ID via Intent.
 */
public final class TransactionDetailActivity extends BaseProtectedActivity {

    public static final String EXTRA_OPERATION_ID = "extra_operation_id";

    private TextView    tvType;
    private TextView    tvAmount;
    private TextView    tvTimestamp;
    private TextView    tvRef;
    private TextView    tvCategory;
    private TextView    tvNote;
    private TextView    tvLinkedBill;
    private LinearLayout legsContainer;
    private ProgressBar progressBar;
    private TextView    tvError;

    private String operationId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_transaction_detail);

        operationId = getIntent().getStringExtra(EXTRA_OPERATION_ID);

        tvType       = findViewById(R.id.tv_op_type);
        tvAmount     = findViewById(R.id.tv_amount);
        tvTimestamp  = findViewById(R.id.tv_timestamp);
        tvRef        = findViewById(R.id.tv_ref);
        tvCategory   = findViewById(R.id.tv_category);
        tvNote       = findViewById(R.id.tv_note);
        tvLinkedBill = findViewById(R.id.tv_linked_bill);
        legsContainer= findViewById(R.id.legs_container);
        progressBar  = findViewById(R.id.progress_bar);
        tvError      = findViewById(R.id.tv_error);

        View btnBack = findViewById(R.id.btn_back);
        if (btnBack != null) btnBack.setOnClickListener(v -> finish());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadDetail();
    }

    private void loadDetail() {
        if (operationId == null) { showError(); return; }
        progressBar.setVisibility(View.VISIBLE);

        MoneyService svc = RandNestApp.from(this).getMoneyService();
        getExecutor().execute(() -> {
            Result<TransactionDetail> result = svc.getTransactionDetail(operationId);
            mainHandler.post(() -> {
                if (gone()) return;
                progressBar.setVisibility(View.GONE);
                if (result.isOk()) {
                    render(result.getValue());
                } else {
                    showError();
                }
            });
        });
    }

    private void render(TransactionDetail d) {
        // Type
        tvType.setText(friendlyType(d.operationType));

        // Amount (absolute, formatted)
        tvAmount.setText(MoneyFormatter.format(d.amountCents()));

        // Colour by type: funding/transfer → teal, expense/bill → red
        boolean isCreditOp = d.operationType == com.example.bank_system.domain.model.OperationType.DEMO_FUNDING
                          || d.operationType == com.example.bank_system.domain.model.OperationType.TRANSFER;
        tvAmount.setTextColor(isCreditOp
                ? getColor(R.color.primary_teal)
                : getColor(android.R.color.holo_red_dark));

        // Timestamp
        tvTimestamp.setText(new SimpleDateFormat("dd MMM yyyy  HH:mm:ss",
                Locale.getDefault()).format(new Date(d.postedAtMs)));

        // Reference
        tvRef.setText(d.operationId);

        // Category
        if (d.category != null && !d.category.isEmpty()) {
            tvCategory.setText(d.category);
            tvCategory.setVisibility(View.VISIBLE);
            tvCategory.setTag("parent");
            ((View) tvCategory.getParent()).setVisibility(View.VISIBLE);
        } else {
            hideRow(tvCategory);
        }

        // Note
        if (d.note != null && !d.note.isEmpty()) {
            tvNote.setText(d.note);
            tvNote.setVisibility(View.VISIBLE);
        } else {
            hideRow(tvNote);
        }

        // Linked bill
        if (d.linkedBillId != null) {
            tvLinkedBill.setText(getString(R.string.detail_linked_bill, shorten(d.linkedBillId)));
            tvLinkedBill.setVisibility(View.VISIBLE);
        } else {
            tvLinkedBill.setVisibility(View.GONE);
        }

        // Ledger legs
        legsContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (TransactionDetail.Leg leg : d.legs) {
            View row = inflater.inflate(R.layout.item_detail_leg, legsContainer, false);

            TextView tvAcct   = row.findViewById(R.id.tv_leg_account);
            TextView tvDelta  = row.findViewById(R.id.tv_leg_delta);

            tvAcct.setText(leg.accountName);
            tvDelta.setText(MoneyFormatter.formatSigned(leg.deltaCents));
            tvDelta.setTextColor(leg.isCredit()
                    ? getColor(R.color.primary_teal)
                    : getColor(android.R.color.holo_red_dark));

            legsContainer.addView(row);
        }
    }

    private void hideRow(TextView tv) {
        tv.setVisibility(View.GONE);
        // Also hide the label above it if it's inside a row parent
        View parent = (View) tv.getParent();
        if (parent != null) parent.setVisibility(View.GONE);
    }

    private void showError() {
        progressBar.setVisibility(View.GONE);
        tvError.setText(R.string.error_not_found);
        tvError.setVisibility(View.VISIBLE);
    }

    private boolean gone() { return isFinishing() || isDestroyed(); }

    private static String friendlyType(com.example.bank_system.domain.model.OperationType t) {
        switch (t) {
            case DEMO_FUNDING:    return "Demo Funding";
            case EXPENSE:         return "Expense";
            case TRANSFER:        return "Transfer";
            case BILL_SETTLEMENT: return "Bill Payment";
            default:              return t.name();
        }
    }

    private static String shorten(String uuid) {
        return uuid == null ? "—" : "…" + uuid.substring(Math.max(0, uuid.length() - 8));
    }
}
