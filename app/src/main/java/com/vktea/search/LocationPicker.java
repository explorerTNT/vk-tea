package com.vktea.search;

import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import com.vktea.R;
import com.vktea.auth.Session;
import java.util.ArrayList;
import java.util.List;

/** A picker for one location; choosing or dismissing it cancels pending callbacks. */
final class LocationPicker {
    interface Selection { void selected(LocationDirectory.Place place); }
    private final AppCompatActivity activity;
    private final boolean countries;
    private final long countryId, session;
    private final Selection selection;
    private final LocationDirectory directory = new LocationDirectory();
    private final Handler handler = new Handler();
    private final List<LocationDirectory.Place> rows = new ArrayList<>();
    private final ArrayList<String> labels = new ArrayList<>();
    private final ArrayAdapter<String> adapter;
    private final AlertDialog dialog;
    private final TextView status;
    private final Button more;
    private final EditText query;
    private int nextOffset;
    private boolean loading, hasMore, failed, closed;

    LocationPicker(AppCompatActivity activity, boolean countries, long countryId, Selection selection) {
        this.activity = activity; this.countries = countries; this.countryId = countryId;
        this.selection = selection; this.session = Session.generation();
        View view = activity.getLayoutInflater().inflate(R.layout.dialog_location_picker, null);
        query = view.findViewById(R.id.location_query);
        status = view.findViewById(R.id.location_status);
        more = view.findViewById(R.id.location_more);
        ListView list = view.findViewById(R.id.location_list);
        adapter = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1, labels);
        list.setAdapter(adapter);
        dialog = new AlertDialog.Builder(activity)
                .setTitle(countries ? R.string.search_filter_country : R.string.search_filter_city)
                .setView(view).setNegativeButton(android.R.string.cancel, (d, w) -> d.dismiss()).create();
        dialog.setOnDismissListener(d -> close());
        list.setOnItemClickListener((parent, child, position, id) -> {
            if (closed || session != Session.generation()) return;
            LocationDirectory.Place value = position == 0 ? null : rows.get(position - 1);
            close();
            dialog.dismiss();
            selection.selected(value);
        });
        more.setOnClickListener(v -> load(failed ? !rows.isEmpty() : true));
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                directory.cancel(); handler.removeCallbacksAndMessages(null);
                loading = false; hasMore = false; failed = false; nextOffset = 0;
                rows.clear(); updateRows(); status.setVisibility(View.GONE); more.setVisibility(View.GONE);
                handler.postDelayed(() -> load(false), 350);
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        updateRows();
    }

    void show() { dialog.show(); load(false); }
    void dismiss() { close(); if (dialog.isShowing()) dialog.dismiss(); }
    private void close() {
        closed = true;
        handler.removeCallbacksAndMessages(null);
        directory.cancel();
    }
    private void updateRows() {
        labels.clear();
        labels.add(activity.getString(countries ? R.string.search_filter_any_country : R.string.search_filter_any_city));
        for (LocationDirectory.Place row : rows) {
            labels.add(row.detail.isEmpty() ? row.title : row.title + " — " + row.detail);
        }
        adapter.notifyDataSetChanged();
    }
    private void load(boolean append) {
        if (closed || loading || session != Session.generation()) return;
        if (append && !hasMore && !failed) return;
        loading = true; failed = false;
        status.setText(R.string.search_location_loading); status.setVisibility(View.VISIBLE);
        more.setVisibility(View.GONE);
        int offset = append ? nextOffset : 0;
        LocationDirectory.Callback callback = new LocationDirectory.Callback() {
            @Override public void success(LocationDirectory.Page page) {
                if (closed || !dialog.isShowing() || session != Session.generation()) return;
                loading = false;
                if (!append) rows.clear();
                rows.addAll(page.items); nextOffset = page.nextOffset; hasMore = page.hasMore;
                updateRows();
                status.setText(R.string.search_location_empty);
                status.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                more.setText(R.string.search_more);
                more.setVisibility(hasMore ? View.VISIBLE : View.GONE);
            }
            @Override public void error() {
                if (closed || !dialog.isShowing() || session != Session.generation()) return;
                loading = false; failed = true;
                status.setText(R.string.search_location_failed); status.setVisibility(View.VISIBLE);
                more.setText(R.string.search_location_retry); more.setVisibility(View.VISIBLE);
            }
        };
        if (countries) directory.countries(activity, query.getText().toString().trim(), offset, callback);
        else directory.cities(activity, countryId, query.getText().toString().trim(), offset, callback);
    }
}
