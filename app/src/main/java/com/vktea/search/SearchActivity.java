package com.vktea.search;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Быстрый поиск по мотивам Coffee QuickSearchActivity:
 * подсказки search.getHints, люди users.search, сообщества groups.search.
 */
public class SearchActivity extends com.vktea.ui.TeaActivity {

    static final class Result {
        final long id;
        final String title;
        final String subtitle;
        final String avatar;
        final boolean group;
        Result(long id, String title, String subtitle, String avatar, boolean group) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.avatar = avatar;
            this.group = group;
        }
    }

    private EditText input;
    private RecyclerView list;
    private TextView state;
    private View loading;
    private final List<Result> results = new ArrayList<>();
    private int tab;
    private int requestGeneration;
    private final Handler debounce = new Handler();
    private long sessionGeneration;
    private boolean started;
    private PeopleSearchFilters peopleFilters = PeopleSearchFilters.defaults();
    private TextView filterButton;
    private View moreButton;
    private int peopleOffset;
    private boolean loadingPage, hasMore;
    private androidx.appcompat.app.AlertDialog filterDialog;
    private LocationPicker locationPicker;
    private final Runnable sessionUpdates = this::onSessionChanged;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_search);
        sessionGeneration = Session.generation();
        input = findViewById(R.id.search_input);
        list = findViewById(R.id.search_list);
        state = findViewById(R.id.search_state);
        loading = findViewById(R.id.search_loading);
        filterButton = findViewById(R.id.search_people_filters);
        moreButton = findViewById(R.id.search_more);
        filterButton.setOnClickListener(v -> showPeopleFilters());
        moreButton.setOnClickListener(v -> searchPage(input.getText().toString().trim(), true));
        if (savedInstanceState != null) {
            try {
                peopleFilters = PeopleSearchFilters.validate(savedInstanceState.getInt("filter_sex", 0),
                        savedInstanceState.getString("filter_from", ""), savedInstanceState.getString("filter_to", ""))
                        .withLocation(savedInstanceState.getLong("filter_country", 0), savedInstanceState.getString("filter_country_name", ""),
                                savedInstanceState.getLong("filter_city", 0), savedInstanceState.getString("filter_city_name", ""));
            } catch (IllegalArgumentException ignored) { peopleFilters = PeopleSearchFilters.defaults(); }
        }
        updateFilterButton();
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new Adapter());
        com.vktea.util.RecyclerSteady.steady(list);
        findViewById(R.id.search_back).setOnClickListener(v -> finish());
        com.google.android.material.tabs.TabLayout tabs = findViewById(R.id.search_tabs);
        if (com.vktea.ui.AppearanceSettings.isStyleB(this)) {
            com.vktea.ui.StyleBCards.tabs(tabs);
            com.vktea.ui.StyleBCards.card(input, false, 0, 0);
            input.setPaddingRelative(dpStyleB(12), 0, dpStyleB(12), 0);
            android.widget.LinearLayout.LayoutParams params = (android.widget.LinearLayout.LayoutParams) input.getLayoutParams();
            params.setMarginEnd(dpStyleB(12));
            params.topMargin = dpStyleB(5);
            params.bottomMargin = dpStyleB(5);
            input.setLayoutParams(params);
            input.setTextColor(com.vktea.ui.TeaColors.get(this, R.color.almost_black));
            input.setHintTextColor(com.vktea.ui.TeaColors.get(this, R.color.post_time));
            state.setTextColor(com.vktea.ui.TeaColors.get(this, R.color.post_time));
        }

        tabs.addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab t) {
                tab = t.getPosition();
                updateFilterButton();
                debounce.removeCallbacksAndMessages(null);
                search(input.getText().toString().trim());
            }
            @Override public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab t) { }
            @Override public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab t) { }
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || event != null && event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                debounce.removeCallbacksAndMessages(null);
                search(input.getText().toString().trim());
                return true;
            }
            return false;
        });
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                debounce.removeCallbacksAndMessages(null);
                ++requestGeneration;
                resetPage();
                String query = s.toString().trim();
                if (query.isEmpty()) {
                    showEmpty(R.string.search_empty_query);
                    return;
                }
                clearResults();
                state.setVisibility(View.GONE);
                loading.setVisibility(View.GONE);
                if (started) debounce.postDelayed(() -> search(query), 400);
            }
        });
        showEmpty(R.string.search_empty_query);
        input.requestFocus();
    }

    @Override protected void onStart() {
        super.onStart();
        if (started) return;
        started = true;
        Session.addChangeListener(sessionUpdates);
        sessionGeneration = Session.generation();
        debounce.removeCallbacksAndMessages(null);
        if (!input.getText().toString().trim().isEmpty()) search(input.getText().toString().trim());
    }

    @Override protected void onStop() {
        started = false;
        Session.removeChangeListener(sessionUpdates);
        debounce.removeCallbacksAndMessages(null);
        ++requestGeneration;
        if (locationPicker != null) locationPicker.dismiss();
        if (filterDialog != null) filterDialog.dismiss();
        super.onStop();
    }

    private void onSessionChanged() {
        long current = Session.generation();
        if (!started || current == sessionGeneration) return;
        sessionGeneration = current;
        debounce.removeCallbacksAndMessages(null);
        ++requestGeneration;
        if (locationPicker != null) locationPicker.dismiss();
        if (filterDialog != null) filterDialog.dismiss();
        resetPage();
        String query = input.getText().toString().trim();
        showEmpty(query.isEmpty() ? R.string.search_empty_query : R.string.search_failed);
        if (!query.isEmpty() && Session.isAuthorized(this)) search(query);
    }

    private boolean isCurrent(int generation, long session) {
        return started && !isFinishing() && !isDestroyed()
                && generation == requestGeneration && session == Session.generation();
    }

    private void showEmpty(int res) {
        clearResults();
        resetPage();
        state.setText(res);
        state.setVisibility(View.VISIBLE);
        loading.setVisibility(View.GONE);
    }

    private void search(String query) {
        resetPage();
        searchPage(query, false);
    }

    private void resetPage() {
        peopleOffset = 0;
        hasMore = false;
        loadingPage = false;
        if (moreButton != null) moreButton.setVisibility(View.GONE);
    }

    private void searchPage(String query, boolean append) {
        if (!started) return;
        if (append && (tab != 1 || loadingPage || !hasMore)) return;
        final int generation = ++requestGeneration;
        if (query.isEmpty()) {
            showEmpty(R.string.search_empty_query);
            return;
        }
        if (!Session.isAuthorized(this)) {
            showEmpty(R.string.search_failed);
            return;
        }
        final long requestSession = Session.generation();
        final int requestTab = tab;
        final String encoded = android.net.Uri.encode(query);
        String method;
        String params;
        if (requestTab == 0) {
            method = "search.getHints";
            params = "q=" + encoded
                    + "&fields=photo_100,screen_name&filters=users,groups&count=30";
        } else if (requestTab == 1) {
            method = "users.search";
            params = peopleFilters.appendTo("q=" + encoded
                    + "&count=30&offset=" + (append ? peopleOffset : 0) + "&fields=photo_100,online,last_seen");
        } else {
            method = "groups.search";
            params = "q=" + encoded
                    + "&count=30&fields=photo_100,members_count";
        }
        final boolean hints = requestTab == 0;
        if (!append) clearResults();
        loadingPage = true;
        moreButton.setVisibility(View.GONE);
        loading.setVisibility(View.VISIBLE);
        state.setVisibility(View.GONE);
        VKApi.get(this, method, params, new VKApi.Callback() {
            @Override public void success(JSONObject response) {
                if (!isCurrent(generation, requestSession)) return;
                JSONObject data = response == null ? null : response.optJSONObject("response");
                JSONArray items;
                if (hints) {
                    JSONObject hintsData = data == null ? null : data.optJSONObject("hints");
                    items = hintsData == null ? null : hintsData.optJSONArray("items");
                } else {
                    items = data == null ? null : data.optJSONArray("items");
                }
                if (items == null) {
                    error(new IllegalStateException("Invalid search response"));
                    return;
                }
                final int rawCount = items.length();
                final int count = data == null ? 0 : data.optInt("count", 0);
                List<Result> parsed = new ArrayList<>();
                if (items != null) for (int i = 0; i < items.length(); i++) {
                    JSONObject row = items.optJSONObject(i);
                    if (row == null) continue;
                    if (hints) {
                        String type = row.optString("type", "");
                        JSONObject value = row.optJSONObject(type);
                        if (value == null) continue;
                        if ("profile".equals(type) || "user".equals(type)) {
                            parsed.add(new Result(value.optLong("id", 0),
                                    value.optString("first_name", "") + " " + value.optString("last_name", ""),
                                    getString(R.string.search_type_user),
                                    value.optString("photo_100", ""), false));
                        } else if ("group".equals(type)) {
                            parsed.add(new Result(-Math.abs(value.optLong("id", 0)),
                                    value.optString("name", "Сообщество"),
                                    getString(R.string.search_type_group),
                                    value.optString("photo_100", ""), true));
                        }
                    } else if (requestTab == 1) {
                        parsed.add(new Result(row.optLong("id", 0),
                                row.optString("first_name", "") + " " + row.optString("last_name", ""),
                                getString(R.string.search_type_user),
                                row.optString("photo_100", ""), false));
                    } else {
                        parsed.add(new Result(-Math.abs(row.optLong("id", 0)),
                                row.optString("name", "Сообщество"),
                                getString(R.string.search_group_members,
                                        String.valueOf(row.optLong("members_count", 0))),
                                row.optString("photo_100", ""), true));
                    }
                }
                runOnUiThread(() -> {
                    if (!isCurrent(generation, requestSession)) return;
                    loading.setVisibility(View.GONE);
                    loadingPage = false;
                    if (!append) clearResults();
                    int oldCount = results.size();
                    results.addAll(parsed);
                    if (!parsed.isEmpty()) list.getAdapter().notifyItemRangeInserted(oldCount, parsed.size());
                    if (requestTab == 1) {
                        peopleOffset = (append ? peopleOffset : 0) + rawCount;
                        hasMore = rawCount > 0 && peopleOffset < count;
                        moreButton.setVisibility(hasMore ? View.VISIBLE : View.GONE);
                    }
                    if (results.isEmpty()) showEmpty(R.string.search_nothing);
                });
            }

            @Override public void error(Exception e) {
                if (!isCurrent(generation, requestSession)) return;
                runOnUiThread(() -> {
                    if (!isCurrent(generation, requestSession)) return;
                    loadingPage = false;
                    if (append) {
                        loading.setVisibility(View.GONE);
                        moreButton.setVisibility(View.VISIBLE);
                        android.widget.Toast.makeText(SearchActivity.this, R.string.search_more_failed, android.widget.Toast.LENGTH_SHORT).show();
                    } else showEmpty(R.string.search_failed);
                });
            }
        });
    }

    private void updateFilterButton() {
        filterButton.setVisibility(tab == 1 ? View.VISIBLE : View.GONE);
        filterButton.setText(peopleFilters.sex != 0 || peopleFilters.ageFrom != null || peopleFilters.ageTo != null || peopleFilters.countryId != 0
                ? R.string.search_people_filters_active : R.string.search_people_filters);
    }

    private void showPeopleFilters() {
        if (!started || tab != 1) return;
        View view = getLayoutInflater().inflate(R.layout.dialog_people_filters, null);
        Spinner sex = view.findViewById(R.id.search_filter_sex);
        String[] options = {getString(R.string.search_filter_any), getString(R.string.search_filter_female), getString(R.string.search_filter_male)};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sex.setAdapter(adapter);
        sex.setSelection(peopleFilters.sex);
        EditText from = view.findViewById(R.id.search_filter_age_from);
        EditText to = view.findViewById(R.id.search_filter_age_to);
        if (peopleFilters.ageFrom != null) from.setText(String.valueOf(peopleFilters.ageFrom));
        if (peopleFilters.ageTo != null) to.setText(String.valueOf(peopleFilters.ageTo));
        final PeopleSearchFilters[] draft = {peopleFilters};
        TextView country = view.findViewById(R.id.search_filter_country);
        TextView city = view.findViewById(R.id.search_filter_city);
        Runnable renderLocation = () -> {
            country.setText(draft[0].countryId == 0 ? getString(R.string.search_filter_any_country) : draft[0].countryName);
            city.setText(draft[0].cityId == 0 ? getString(R.string.search_filter_any_city) : draft[0].cityName);
        };
        renderLocation.run();
        country.setOnClickListener(v -> {
            locationPicker = new LocationPicker(this, true, 0, selected -> {
                long id = selected == null ? 0 : selected.id;
                String name = selected == null ? "" : selected.title;
                boolean same = id == draft[0].countryId;
                draft[0] = draft[0].withLocation(id, name, same ? draft[0].cityId : 0, same ? draft[0].cityName : "");
                renderLocation.run();
            });
            locationPicker.show();
        });
        city.setOnClickListener(v -> {
            if (draft[0].countryId == 0) {
                android.widget.Toast.makeText(this, R.string.search_filter_choose_country_first, android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            locationPicker = new LocationPicker(this, false, draft[0].countryId, selected -> {
                String name = selected == null ? "" : selected.title + (selected.detail.isEmpty() ? "" : " — " + selected.detail);
                draft[0] = draft[0].withLocation(draft[0].countryId, draft[0].countryName, selected == null ? 0 : selected.id, name);
                renderLocation.run();
            });
            locationPicker.show();
        });
        filterDialog = new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.search_people_filters).setView(view)
                .setPositiveButton(R.string.search_filter_apply, null)
                .setNeutralButton(R.string.search_filter_reset, null)
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> dialog.dismiss()).create();
        filterDialog.setOnShowListener(ignored -> {
            filterDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                try {
                    peopleFilters = PeopleSearchFilters.validate(sex.getSelectedItemPosition(), from.getText().toString(), to.getText().toString())
                            .withLocation(draft[0].countryId, draft[0].countryName, draft[0].cityId, draft[0].cityName);
                    applyPeopleFilters();
                } catch (IllegalArgumentException invalid) {
                    view.findViewById(R.id.search_filter_error).setVisibility(View.VISIBLE);
                }
            });
            filterDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                peopleFilters = PeopleSearchFilters.defaults();
                applyPeopleFilters();
            });
        });
        filterDialog.show();
    }

    private void applyPeopleFilters() {
        filterDialog.dismiss();
        updateFilterButton();
        debounce.removeCallbacksAndMessages(null);
        search(input.getText().toString().trim());
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        out.putInt("filter_sex", peopleFilters.sex);
        out.putString("filter_from", peopleFilters.ageFrom == null ? "" : peopleFilters.ageFrom.toString());
        out.putString("filter_to", peopleFilters.ageTo == null ? "" : peopleFilters.ageTo.toString());
        out.putLong("filter_country", peopleFilters.countryId);
        out.putString("filter_country_name", peopleFilters.countryName);
        out.putLong("filter_city", peopleFilters.cityId);
        out.putString("filter_city_name", peopleFilters.cityName);
        super.onSaveInstanceState(out);
    }

    private void clearResults() {
        int oldCount = results.size();
        results.clear();
        if (oldCount > 0) list.getAdapter().notifyItemRangeRemoved(0, oldCount);
    }

    private void open(Result result) {
        if (result.id == 0 || !started || sessionGeneration != Session.generation()) return;
        startActivity(new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_OPEN_PROFILE, result.id));
    }

    private int dpStyleB(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {
        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View item = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_search_row, parent, false);
            if (com.vktea.ui.AppearanceSettings.isStyleB(parent.getContext())) {
                com.vktea.ui.StyleBCards.card(item, true, 12, 4);
                ((TextView) item.findViewById(R.id.search_title)).setTextColor(
                        com.vktea.ui.TeaColors.get(parent.getContext(), R.color.almost_black));
                ((TextView) item.findViewById(R.id.search_subtitle)).setTextColor(
                        com.vktea.ui.TeaColors.get(parent.getContext(), R.color.post_time));
            }
            return new Holder(item);
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            Result result = results.get(position);
            holder.title.setText(result.title);
            holder.subtitle.setText(result.subtitle);
            Glide.with(holder.avatar).load(result.avatar)
                    .circleCrop()
                    .placeholder(R.drawable.chat_avatar_placeholder)
                    .into(holder.avatar);
            holder.itemView.setOnClickListener(v -> open(result));
        }

        @Override public int getItemCount() { return results.size(); }

        final class Holder extends RecyclerView.ViewHolder {
            final ImageView avatar;
            final TextView title, subtitle;
            Holder(@NonNull View itemView) {
                super(itemView);
                avatar = itemView.findViewById(R.id.search_avatar);
                title = itemView.findViewById(R.id.search_title);
                subtitle = itemView.findViewById(R.id.search_subtitle);
            }
        }
    }
}
