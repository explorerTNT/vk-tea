package com.vktea;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.os.Bundle;
import android.os.Looper;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.fave.FaveFragment;
import com.vktea.videos.VideosFragment;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class MediaRequestLifecycleTest {
    private ActivityController<Host> controller;
    private final List<VKApi.Callback> callbacks = new ArrayList<>();
    private static List<VKApi.Callback> sink;

    @Before public void setup() {
        sink = callbacks;
        controller = Robolectric.buildActivity(Host.class).setup();
        Session.save(controller.get(), "synthetic-token", "101");
        shadowOf(Looper.getMainLooper()).idle();
    }

    @After public void cleanup() {
        controller.close();
        controller.get().getSharedPreferences("session", 0).edit().clear().commit();
        sink = null;
    }

    @Test public void videoSearchReplacesInFlightPageAndIgnoresOldResult() throws Exception {
        controller.get().getSupportFragmentManager().beginTransaction().add(R.id.content, new FakeVideos()).commitNow();
        assertEquals(1, callbacks.size());
        EditText search = controller.get().findViewById(R.id.videos_search);
        search.setText("cats");
        search.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
        assertEquals(2, callbacks.size());
        callbacks.get(1).success(new JSONObject("{\"response\":{\"count\":1,\"items\":[{\"id\":1,\"owner_id\":2,\"title\":\"New\"}]}}"));
        callbacks.get(0).success(new JSONObject("{\"response\":{\"count\":0,\"items\":[]}}"));
        shadowOf(Looper.getMainLooper()).idle();
        RecyclerView list = controller.get().findViewById(R.id.videos_list);
        assertEquals(1, list.getAdapter().getItemCount());
    }

    @Test public void detachedFavoritesIgnoreLateCallbacks() throws Exception {
        FakeFave fragment = new FakeFave();
        controller.get().getSupportFragmentManager().beginTransaction().add(R.id.content, fragment).commitNow();
        assertEquals(1, callbacks.size());
        controller.get().getSupportFragmentManager().beginTransaction().remove(fragment).commitNow();
        callbacks.get(0).success(new JSONObject("{\"response\":{\"items\":[]}}"));
        callbacks.get(0).error(new Exception("synthetic"));
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void switchingAccountClearsVisibleFavoritesAndRejectsOldResponse() throws Exception {
        controller.get().getSupportFragmentManager().beginTransaction().add(R.id.content, new FakeFave()).commitNow();
        callbacks.get(0).success(new JSONObject("{\"response\":{\"count\":1,\"items\":[{\"type\":\"post\",\"post\":{\"id\":1,\"from_id\":101}}]}}"));
        RecyclerView list = controller.get().findViewById(R.id.fave_list);
        assertEquals(1, list.getAdapter().getItemCount());
        Session.save(controller.get(), "synthetic-other", "202");
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, list.getAdapter().getItemCount());
        assertEquals(2, callbacks.size());
        callbacks.get(0).success(new JSONObject("{\"response\":{\"count\":1,\"items\":[{\"type\":\"post\",\"post\":{\"id\":1}}]}}"));
        assertEquals(0, list.getAdapter().getItemCount());
    }

    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_VKTea); super.onCreate(state);
            FrameLayout content = new FrameLayout(this); content.setId(R.id.content); setContentView(content);
        }
    }
    public static class FakeVideos extends VideosFragment {
        @Override protected void request(String method, String params, VKApi.Callback callback) { sink.add(callback); }
    }
    public static class FakeFave extends FaveFragment {
        @Override protected void request(String method, String params, VKApi.Callback callback) { sink.add(callback); }
    }
}
