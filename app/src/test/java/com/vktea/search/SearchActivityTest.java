package com.vktea.search;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.tabs.TabLayout;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = SearchActivityTest.Api.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SearchActivityTest {
    private ActivityController<SearchActivity> controller;
    private SearchActivity activity;

    @Before public void setUp() {
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-search-token", "1");
        Api.calls.clear();
        controller = Robolectric.buildActivity(SearchActivity.class).setup();
        activity = controller.get();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After public void tearDown() {
        if (controller != null) controller.pause().stop().destroy();
        RuntimeEnvironment.getApplication().getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }

    private EditText input() { return activity.findViewById(R.id.search_input); }
    private RecyclerView list() { return activity.findViewById(R.id.search_list); }
    private void advance() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(401)); }
    private JSONObject user(long id, String first) throws Exception {
        return new JSONObject("{response:{items:[{id:" + id + ",first_name:'" + first + "',last_name:'Test'}]}}");
    }
    private String resultTitle() {
        List<SearchActivity.Result> data = ReflectionHelpers.getField(activity, "results");
        return data.get(0).title;
    }

    @Test public void newQueryReplacesInFlightRequestAndLateResponseCannotOverwrite() throws Exception {
        TabLayout tabs = activity.findViewById(R.id.search_tabs);
        tabs.getTabAt(1).select();
        input().setText("first"); advance();
        input().setText("second"); advance();
        assertEquals(2, Api.calls.size());
        assertTrue(Api.calls.get(1).params.contains("q=second"));
        Api.calls.get(1).callback.success(user(2, "Second"));
        Api.calls.get(0).callback.success(user(1, "First"));
        assertEquals(1, list().getAdapter().getItemCount());
        assertEquals("Second Test", resultTitle());
    }

    @Test public void clearingInputInvalidatesOutstandingResultImmediately() throws Exception {
        TabLayout tabs = activity.findViewById(R.id.search_tabs);
        tabs.getTabAt(1).select(); input().setText("name"); advance();
        input().setText("");
        Api.calls.get(0).callback.success(user(1, "Old"));
        assertEquals(0, list().getAdapter().getItemCount());
        TextView state = activity.findViewById(R.id.search_state);
        assertEquals(View.VISIBLE, state.getVisibility());
        assertEquals(activity.getString(R.string.search_empty_query), state.getText().toString());
    }

    @Test public void switchingTabSendsNewRequestAndIgnoresPreviousResponse() throws Exception {
        TabLayout tabs = activity.findViewById(R.id.search_tabs);
        tabs.getTabAt(1).select(); input().setText("term"); advance();
        tabs.getTabAt(2).select();
        assertEquals(2, Api.calls.size());
        assertEquals("groups.search", Api.calls.get(1).method);
        Api.calls.get(1).callback.success(new JSONObject("{response:{items:[{id:9,name:'Group'}]}}"));
        Api.calls.get(0).callback.success(user(1, "Old"));
        assertEquals("Group", resultTitle());
    }

    @Test public void sessionChangeClearsOldResultsAndStartsFreshRequest() throws Exception {
        TabLayout tabs = activity.findViewById(R.id.search_tabs);
        tabs.getTabAt(1).select(); input().setText("term"); advance();
        Api.calls.get(0).callback.success(user(1, "Before"));
        assertEquals("Before Test", resultTitle());
        Session.save(activity, "synthetic-search-token-2", "2");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, list().getAdapter().getItemCount());
        assertEquals(2, Api.calls.size());
        Api.calls.get(0).callback.success(user(3, "Stale"));
        assertEquals(0, list().getAdapter().getItemCount());
        Api.calls.get(1).callback.success(user(2, "After"));
        assertEquals("After Test", resultTitle());
    }

    @Test public void callbacksAfterStopAreIgnoredAndSearchRestartsOnStart() throws Exception {
        TabLayout tabs = activity.findViewById(R.id.search_tabs);
        tabs.getTabAt(1).select(); input().setText("term"); advance();
        assertEquals("initial request", 1, Api.calls.size());
        controller.pause().stop();
        Api.calls.get(0).callback.success(user(1, "Old"));
        assertEquals(0, list().getAdapter().getItemCount());
        controller.start().resume();
        assertEquals(2, Api.calls.size());
        Api.calls.get(1).callback.success(user(2, "New"));
        assertEquals("New Test", resultTitle());
    }

    private androidx.appcompat.app.AlertDialog filters() {
        activity.findViewById(R.id.search_people_filters).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        return (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
    }

    @Test public void filtersApplyOnlyToPeopleAndInvalidateOldResponses() throws Exception {
        TabLayout tabs = activity.findViewById(R.id.search_tabs);
        tabs.getTabAt(1).select(); input().setText("name & city"); advance();
        androidx.appcompat.app.AlertDialog dialog = filters();
        ((android.widget.Spinner) dialog.findViewById(R.id.search_filter_sex)).setSelection(2);
        ((EditText) dialog.findViewById(R.id.search_filter_age_from)).setText("21");
        ((EditText) dialog.findViewById(R.id.search_filter_age_to)).setText("35");
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals(2, Api.calls.size());
        assertTrue(Api.calls.get(1).params.contains("sex=2&age_from=21&age_to=35"));
        assertTrue(Api.calls.get(1).params.contains("offset=0"));
        Api.calls.get(0).callback.success(user(1, "Stale"));
        assertEquals(0, list().getAdapter().getItemCount());
        tabs.getTabAt(2).select();
        assertEquals(View.GONE, activity.findViewById(R.id.search_people_filters).getVisibility());
        assertEquals("groups.search", Api.calls.get(2).method);
        assertFalse(Api.calls.get(2).params.contains("age_"));
        assertFalse(Api.calls.get(2).params.contains("sex="));
        tabs.getTabAt(0).select();
        assertEquals("search.getHints", Api.calls.get(3).method);
        assertFalse(Api.calls.get(3).params.contains("age_"));
        assertFalse(Api.calls.get(3).params.contains("sex="));
    }

    @Test public void invalidRangeKeepsDialogOpenAndDoesNotSearch() {
        ((TabLayout) activity.findViewById(R.id.search_tabs)).getTabAt(1).select();
        input().setText("term"); advance();
        androidx.appcompat.app.AlertDialog dialog = filters();
        ((EditText) dialog.findViewById(R.id.search_filter_age_from)).setText("60");
        ((EditText) dialog.findViewById(R.id.search_filter_age_to)).setText("20");
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(dialog.isShowing());
        assertEquals(View.VISIBLE, dialog.findViewById(R.id.search_filter_error).getVisibility());
        assertEquals(1, Api.calls.size());
    }

    @Test public void nextPageIsResetByFilterAndAccountChanges() throws Exception {
        ((TabLayout) activity.findViewById(R.id.search_tabs)).getTabAt(1).select();
        input().setText("term"); advance();
        Api.calls.get(0).callback.success(new JSONObject("{response:{count:3,items:[{id:1,first_name:'First'}]}}"));
        activity.findViewById(R.id.search_more).performClick();
        assertTrue(Api.calls.get(1).params.contains("offset=1"));
        androidx.appcompat.app.AlertDialog dialog = filters();
        ((EditText) dialog.findViewById(R.id.search_filter_age_from)).setText("18");
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(Api.calls.get(2).params.contains("offset=0"));
        assertTrue(Api.calls.get(2).params.contains("age_from=18"));
        Api.calls.get(1).callback.success(user(2, "Late"));
        assertEquals(0, list().getAdapter().getItemCount());
        Session.save(activity, "another-synthetic-token", "2");
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(Api.calls.get(3).params.contains("offset=0"));
        Api.calls.get(2).callback.success(user(3, "OldAccount"));
        assertEquals(0, list().getAdapter().getItemCount());
        Api.calls.get(3).callback.success(user(4, "NewAccount"));
        assertEquals("NewAccount Test", resultTitle());
    }

    @Test public void resetRestoresUnfilteredRequest() {
        ((TabLayout) activity.findViewById(R.id.search_tabs)).getTabAt(1).select();
        input().setText("term"); advance();
        androidx.appcompat.app.AlertDialog dialog = filters();
        ((android.widget.Spinner) dialog.findViewById(R.id.search_filter_sex)).setSelection(1);
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(Api.calls.get(1).params.contains("sex=1"));
        filters().getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).performClick();
        assertFalse(Api.calls.get(2).params.contains("sex="));
        assertTrue(Api.calls.get(2).params.contains("offset=0"));
    }

    @Test public void cancelDialogLeavesAppliedFiltersAndResultsUntouched() throws Exception {
        ((TabLayout) activity.findViewById(R.id.search_tabs)).getTabAt(1).select();
        input().setText("term"); advance();
        Api.calls.get(0).callback.success(user(1, "First"));
        androidx.appcompat.app.AlertDialog dialog = filters();
        ((EditText) dialog.findViewById(R.id.search_filter_age_from)).setText("25");
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).performClick();
        assertEquals(1, Api.calls.size());
        assertEquals("First Test", resultTitle());
        dialog = filters();
        assertEquals("", ((EditText) dialog.findViewById(R.id.search_filter_age_from)).getText().toString());
    }

    @Test public void filtersSurviveRecreation() {
        ((TabLayout) activity.findViewById(R.id.search_tabs)).getTabAt(1).select();
        input().setText("term"); advance();
        androidx.appcompat.app.AlertDialog dialog = filters();
        ((android.widget.Spinner) dialog.findViewById(R.id.search_filter_sex)).setSelection(2);
        ((EditText) dialog.findViewById(R.id.search_filter_age_from)).setText("22");
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick();
        controller.recreate();
        activity = controller.get();
        shadowOf(Looper.getMainLooper()).idle();
        ((TabLayout) activity.findViewById(R.id.search_tabs)).getTabAt(1).select();
        dialog = filters();
        assertEquals(2, ((android.widget.Spinner) dialog.findViewById(R.id.search_filter_sex)).getSelectedItemPosition());
        assertEquals("22", ((EditText) dialog.findViewById(R.id.search_filter_age_from)).getText().toString());
    }

    @Test public void countryAndCityAreSelectedFromDirectoryAndResetTogether() throws Exception {
        ((TabLayout) activity.findViewById(R.id.search_tabs)).getTabAt(1).select();
        input().setText("name"); advance();
        androidx.appcompat.app.AlertDialog filters = filters();
        filters.findViewById(R.id.search_filter_country).performClick();
        assertEquals("database.getCountries", Api.calls.get(1).method);
        Api.calls.get(1).callback.success(new JSONObject("{response:{count:2,items:[{id:1,title:'Russia'},{id:2,title:'France'}]}}"));
        androidx.appcompat.app.AlertDialog picker = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        android.widget.ListView list = picker.findViewById(R.id.location_list);
        list.performItemClick(null, 1, 1);
        filters.findViewById(R.id.search_filter_city).performClick();
        assertEquals("database.getCities", Api.calls.get(2).method);
        assertTrue(Api.calls.get(2).params.contains("country_id=1"));
        Api.calls.get(2).callback.success(new JSONObject("{response:{count:1,items:[{id:8,title:'Moscow',region:'Region'}]}}"));
        picker = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        list = picker.findViewById(R.id.location_list);
        list.performItemClick(null, 1, 1);
        filters.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(Api.calls.get(3).params.contains("&country=1&city=8"));
        assertTrue(Api.calls.get(3).params.contains("offset=0"));
        filters = filters();
        filters.findViewById(R.id.search_filter_country).performClick();
        Api.calls.get(4).callback.success(new JSONObject("{response:{count:2,items:[{id:1,title:'Russia'},{id:2,title:'France'}]}}"));
        picker = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        list = picker.findViewById(R.id.location_list);
        list.performItemClick(null, 2, 2);
        assertEquals(activity.getString(R.string.search_filter_any_city), ((TextView) filters.findViewById(R.id.search_filter_city)).getText().toString());
        filters.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(Api.calls.get(5).params.contains("&country=2"));
        assertFalse(Api.calls.get(5).params.contains("&city="));
    }

    @Test public void dismissedPickerIgnoresOldResponse() throws Exception {
        ((TabLayout) activity.findViewById(R.id.search_tabs)).getTabAt(1).select();
        androidx.appcompat.app.AlertDialog filters = filters();
        filters.findViewById(R.id.search_filter_country).performClick();
        androidx.appcompat.app.AlertDialog picker = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        picker.dismiss();
        Api.calls.get(0).callback.success(new JSONObject("{response:{count:1,items:[{id:1,title:'Russia'}]}}"));
        assertEquals(activity.getString(R.string.search_filter_any_country), ((TextView) filters.findViewById(R.id.search_filter_country)).getText().toString());
    }

    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class Api {
        static final List<Call> calls = new ArrayList<>();
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback) {
            calls.add(new Call(method, params, callback));
        }
    }
    private static final class Call {
        final String method, params;
        final VKApi.Callback callback;
        Call(String method, String params, VKApi.Callback callback) {
            this.method = method; this.params = params; this.callback = callback;
        }
    }
}
