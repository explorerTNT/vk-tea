package com.vktea.photos;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class PhotoAlbumMutationsTest {
    private Context context;
    private final List<PhotoAlbumMutations.Result> results = new ArrayList<>();
    private final List<VKApi.Callback> callbacks = new ArrayList<>();
    private final List<String> methods = new ArrayList<>(), params = new ArrayList<>();
    private final List<BooleanSupplier> guards = new ArrayList<>();

    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("photo_album_mutation_guard", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic", "42");
        PhotoAlbumMutations.transport = (app, method, param, cb, guard) -> {
            methods.add(method); params.add(param); callbacks.add(cb); guards.add(guard);
        };
    }
    @After public void cleanup() {
        // Resolve active calls so the process-wide single-flight set remains clean between tests.
        for (VKApi.Callback callback : callbacks) callback.error(new Exception("synthetic"));
        shadowOf(Looper.getMainLooper()).idle();
        PhotoAlbumMutations.transport = VKApi::mutateGuarded;
        context.getSharedPreferences("photo_album_mutation_guard", Context.MODE_PRIVATE).edit().clear().commit();
        Session.clear(context);
        shadowOf(Looper.getMainLooper()).idle();
    }
    private void idle() { shadowOf(Looper.getMainLooper()).idle(); }
    private static JSONObject response(String json) throws Exception { return new JSONObject(json); }

    @Test public void createEncodesArgumentsAndRequiresAlbumIdentity() throws Exception {
        PhotoAlbumMutations.create(context, "  A & Б  ", "x=y&z", results::add);
        assertEquals("photos.createAlbum", methods.get(0));
        assertTrue(params.get(0).contains("title=A+%26+%D0%91"));
        assertTrue(params.get(0).contains("description=x%3Dy%26z"));
        assertEquals(PhotoAlbumMutations.State.IN_FLIGHT, PhotoAlbumMutations.state(context, 0));
        assertFalse(PhotoAlbumMutations.acknowledge(context, 0));
        callbacks.get(0).success(response("{\"response\":{\"id\":7,\"owner_id\":42}}"));
        assertTrue(results.isEmpty()); idle();
        assertEquals(PhotoAlbumMutations.Result.SUCCESS, results.get(0));
        assertEquals(PhotoAlbumMutations.State.READY, PhotoAlbumMutations.state(context, 0));
    }

    @Test public void busyThenUnknownBlocksUntilExplicitReconciliation() throws Exception {
        PhotoAlbumMutations.edit(context, 9, "Title", "description", results::add);
        PhotoAlbumMutations.delete(context, 9, results::add); idle();
        assertEquals(PhotoAlbumMutations.Result.BUSY, results.get(0));
        assertEquals(1, callbacks.size());
        assertTrue(params.get(0).contains("owner_id=42"));
        callbacks.get(0).error(new java.io.IOException()); idle();
        assertEquals(PhotoAlbumMutations.Result.UNKNOWN, results.get(1));
        assertEquals(PhotoAlbumMutations.State.UNKNOWN, PhotoAlbumMutations.state(context, 9));
        PhotoAlbumMutations.delete(context, 9, results::add); idle();
        assertEquals(PhotoAlbumMutations.Result.BLOCKED_UNKNOWN, results.get(2));
        assertTrue(PhotoAlbumMutations.acknowledge(context, 9));
        PhotoAlbumMutations.delete(context, 9, results::add);
        assertEquals("photos.deleteAlbum", methods.get(1));
        callbacks.get(1).success(response("{\"response\":1}")); idle();
        assertEquals(PhotoAlbumMutations.Result.SUCCESS, results.get(3));
        assertEquals(PhotoAlbumMutations.State.READY, PhotoAlbumMutations.state(context, 9));
    }

    @Test public void malformedResponsesCannotBeTreatedAsSuccess() throws Exception {
        PhotoAlbumMutations.create(context, "Album", "", results::add);
        callbacks.get(0).success(response("{\"response\":{\"id\":7,\"owner_id\":43}}")); idle();
        assertEquals(PhotoAlbumMutations.Result.UNKNOWN, results.get(0));
        PhotoAlbumMutations.edit(context, 11, "Album", "", results::add);
        callbacks.get(1).success(response("{\"response\":1.5}")); idle();
        assertEquals(PhotoAlbumMutations.Result.UNKNOWN, results.get(1));
        PhotoAlbumMutations.delete(context, 14, results::add);
        callbacks.get(2).success(response("{\"response\":1.0}")); idle();
        assertEquals(PhotoAlbumMutations.Result.UNKNOWN, results.get(2));
    }

    @Test public void accountSwitchSuppressesDispatchAndCannotClearOldMarker() throws Exception {
        PhotoAlbumMutations.delete(context, 12, results::add);
        assertTrue(guards.get(0).getAsBoolean());
        Session.save(context, "other-synthetic", "43");
        assertFalse(guards.get(0).getAsBoolean());
        callbacks.get(0).error(new VKApi.SessionChangedException()); idle();
        assertEquals(PhotoAlbumMutations.Result.SESSION_CHANGED, results.get(0));
        assertEquals(PhotoAlbumMutations.State.READY, PhotoAlbumMutations.state(context, 12));
        Session.save(context, "synthetic", "42");
        assertEquals(PhotoAlbumMutations.State.UNKNOWN, PhotoAlbumMutations.state(context, 12));
    }

    @Test public void invalidInputNeverDispatches() {
        PhotoAlbumMutations.create(context, "  ", "", results::add);
        PhotoAlbumMutations.create(context, "Album", null, results::add);
        PhotoAlbumMutations.edit(context, -1, "Album", "", results::add);
        PhotoAlbumMutations.delete(context, 0, results::add); idle();
        assertEquals(0, methods.size());
        assertEquals(4, results.size());
        for (PhotoAlbumMutations.Result value : results) assertEquals(PhotoAlbumMutations.Result.INVALID, value);
    }

    @Test public void editWithoutKnownDescriptionOmitsItFromRequest() throws Exception {
        PhotoAlbumMutations.edit(context, 13, "Renamed", null, results::add);
        assertEquals("photos.editAlbum", methods.get(0));
        assertTrue(params.get(0).contains("title=Renamed"));
        assertFalse(params.get(0).contains("description="));
        callbacks.get(0).success(response("{\"response\":1}")); idle();
        assertEquals(PhotoAlbumMutations.Result.SUCCESS, results.get(0));
    }
}
