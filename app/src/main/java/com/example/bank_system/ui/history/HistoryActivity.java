package com.example.bank_system.ui.history;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.example.bank_system.R;
import com.example.bank_system.RandNestApp;
import com.example.bank_system.common.Result;
import com.example.bank_system.domain.model.LedgerHistoryRow;
import com.example.bank_system.domain.model.OperationType;
import com.example.bank_system.domain.service.MoneyService;
import com.example.bank_system.domain.util.MoneyFormatter;
import com.example.bank_system.ui.base.BaseProtectedActivity;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * UI-11 — Per-account transaction history, newest-first with pagination.
 *
 * Rules (FR-17, Phase 3 §4.4):
 *  - Query: ledger_entries JOIN money_operations ORDER BY posted_at_ms DESC, entry_id DESC
 *  - 50 rows per page; "Load more" appends the next page.
 *  - Each row taps into TransactionDetailActivity.
 *  - Account ID received via EXTRA_ACCOUNT_ID; name via EXTRA_ACCOUNT_NAME.
 *  - Reloads from scratch on onResume so a freshly committed operation
 *    is immediately visible when the user navigates back from a posting screen.
 */
public final class HistoryActivity extends BaseProtectedActivity {

    public static final String EXTRA_ACCOUNT_ID   = "extra_account_id";
    public static final String EXTRA_ACCOUNT_NAME = "extra_account_name";

    private LinearLayout  listContainer;
    private ProgressBar   progressBar;
    private TextView      tvEmpty;
    private Button        btnLoadMore;

    private String              accountId;
    private String              accountName;
    private final List<LedgerHistoryRow> allRows = new ArrayList<>();
    private int                 currentPage  = 0;
    private boolean             hasMore      = true;
    private boolean             loading      = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_history);

        accountId   = getIntent().getStringExtra(EXTRA_ACCOUNT_ID);
        accountName = getIntent().getStringExtra(EXTRA_ACCOUNT_NAME);

        listContainer = findViewById(R.id.list_container);
        progressBar   = findViewById(R.id.progress_bar);
        tvEmpty       = findViewById(R.id.tv_empty);
        btnLoadMore   = findViewById(R.id.btn_load_more);

        // Toolbar subtitle
        TextView tvTitle = findViewById(R.id.tv_title);
        if (tvTitle != null && accountName != null) tvTitle.setText(accountName);

        View btnBack = findViewById(R.id.btn_back);
        if (btnBack != null) btnBack.setOnClickListener(v -> finish());

        btnLoadMore.setOnClickListener(v -> loadPage());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Reset and reload from page 0 so new postings appear immediately
        allRows.clear();
        currentPage = 0;
        hasMore     = true;
        listContainer.removeAllViews();
        tvEmpty.setVisibility(View.GONE);
        btnLoadMore.setVisibility(View.GONE);
        loadPage();
    }

    // ── Load one page (50 rows) ───────────────────────────────────────────

    private void loadPage() {
        if (loading || !hasMore || accountId == null) return;
        loading = true;
        progressBar.setVisibility(View.VISIBLE);
        btnLoadMore.setEnabled(false);

        MoneyService svc  = RandNestApp.from(this).getMoneyService();
        int          page = currentPage;

        getExecutor().execute(() -> {
            Result<List<LedgerHistoryRow>> result = svc.listHistory(accountId, page);
            mainHandler.post(() -> {
                if (gone()) return;
                loading = false;
                progressBar.setVisibility(View.GONE);
                btnLoadMore.setEnabled(true);

                if (!result.isOk()) {
                    showError();
                    return;
                }

                List<LedgerHistoryRow> rows = result.getValue();
                allRows.addAll(rows);

                if (rows.size() < 50) {
                    hasMore = false;
                    btnLoadMore.setVisibility(View.GONE);
                } else {
                    btnLoadMore.setVisibility(View.VISIBLE);
                }

                if (allRows.isEmpty()) {
                    tvEmpty.setVisibility(View.VISIBLE);
                } else {
                    tvEmpty.setVisibility(View.GONE);
                    appendRows(rows);
                    currentPage++;
                }
            });
        });
    }

    // ── Render rows ───────────────────────────────────────────────────────

    private void appendRows(List<LedgerHistoryRow> rows) {
        LayoutInflater inflater = LayoutInflater.from(this);
        for (LedgerHistoryRow row : rows) {
            View item = inflater.inflate(R.layout.item_history_row, listContainer, false);

            TextView tvType   = item.findViewById(R.id.tv_op_type);
            TextView tvAmount = item.findViewById(R.id.tv_amount);
            TextView tvDate   = item.findViewById(R.id.tv_date);
            TextView tvNote   = item.findViewById(R.id.tv_note);

            tvType.setText(friendlyType(row.operationType));

            // Signed amount — credit green, debit red
            String amtText = MoneyFormatter.formatSigned(row.deltaCents);
            tvAmount.setText(amtText);
            tvAmount.setTextColor(row.isCredit()
                    ? getColor(R.color.primary_teal)
                    : getColor(android.R.color.holo_red_dark));

            String dateStr = new SimpleDateFormat("dd MMM yyyy  HH:mm",
                    Locale.getDefault()).format(new Date(row.postedAtMs));
            tvDate.setText(dateStr);

            if (row.note != null && !row.note.isEmpty()) {
                tvNote.setText(row.note);
                tvNote.setVisibility(View.VISIBLE);
            } else if (row.category != null && !row.category.isEmpty()) {
                tvNote.setText(row.category);
                tvNote.setVisibility(View.VISIBLE);
            } else {
                tvNote.setVisibility(View.GONE);
            }

            // Tap → detail screen
            item.setOnClickListener(v -> openDetail(row.operationId));

            listContainer.addView(item);

            // Thin divider
            View divider = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1);
            lp.setMarginStart(16);
            lp.setMarginEnd(16);
            divider.setLayoutParams(lp);
            divider.setBackgroundColor(0xFFEEEEEE);
            listContainer.addView(divider);
        }
    }

    private void openDetail(String operationId) {
        Intent i = new Intent(this, TransactionDetailActivity.class);
        i.putExtra(TransactionDetailActivity.EXTRA_OPERATION_ID, operationId);
        startActivity(i);
    }

    private void showError() {
        tvEmpty.setText(R.string.error_storage);
        tvEmpty.setVisibility(View.VISIBLE);
    }

    private boolean gone() { return isFinishing() || isDestroyed(); }

    private static String friendlyType(OperationType t) {
        switch (t) {
            case DEMO_FUNDING:    return "Demo Funding";
            case EXPENSE:         return "Expense";
            case TRANSFER:        return "Transfer";
            case BILL_SETTLEMENT: return "Bill Payment";
            default:              return t.name();
        }
    }
}
