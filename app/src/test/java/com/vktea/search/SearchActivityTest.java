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
