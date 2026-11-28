package com.vktea.friends;

import static org.junit.Assert.*;
import android.content.Context;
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
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = FriendRequestsTransportTest.FakeApi.class)
public class FriendRequestsTransportTest {
    private Context context;
    private VkFriendRequestsRepository repository;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-token", "101");
        repository = new VkFriendRequestsRepository(context);
        FakeApi.callback = null; FakeApi.method = FakeApi.params = null;
    }
    @After public void cleanup() {
        repository.close(); context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
    }
    @Test public void usesCoffeeIncomingExecuteContractAndSuppressesCancelledOrStaleCallbacks() throws Exception {
        final int[] delivered = {0};
        FriendRequestsRepository.Callback callback = new FriendRequestsRepository.Callback() {
            @Override public void success(FriendRequestsRepository.Page page) { delivered[0]++; }
            @Override public void error(FriendsError failure) { delivered[0]++; }
        };
        FriendsRepository.Request operation = repository.load(20, callback);
        assertEquals("execute.getFriendRequestsMaterial", FakeApi.method);
        assertEquals("offset=20&func_v=3&count=20&fields=online,photo_50,photo_100,photo_200", FakeApi.params);
        operation.cancel();
        FakeApi.callback.success(new JSONObject("{response:{count:20,items:[]}}"));
        assertEquals(0, delivered[0]);
        repository.load(0, callback);
        VKApi.Callback old = FakeApi.callback;
        Session.save(context, "different-synthetic-token", "102");
        old.success(new JSONObject("{response:{count:0,items:[]}}"));
        assertEquals(0, delivered[0]);
    }
    @Test public void onlyCurrentIncomingRequestCanBeAcceptedOrDeclined() throws Exception {
        final int[] success = {0}, errors = {0};
        FriendRequestsRepository.ActionCallback result = new FriendRequestsRepository.ActionCallback() {
            @Override public void success() { success[0]++; }
            @Override public void error(FriendsError error) { errors[0]++; }
        };
        repository.respond(42, true, result);
        assertEquals("friends.areFriends", FakeApi.method);
        assertEquals("user_ids=42", FakeApi.params);
        FakeApi.callback.success(new JSONObject("{response:[{user_id:42,friend_status:2}]}"));
        assertEquals("friends.add", FakeApi.method);
        FakeApi.callback.success(new JSONObject("{response:2}"));
        assertEquals(1, success[0]);
        repository.respond(42, false, result);
        FakeApi.callback.success(new JSONObject("{response:[{user_id:42,friend_status:3}]}"));
        assertEquals("friends.areFriends", FakeApi.method);
        assertEquals(1, errors[0]);
        repository.respond(42, false, result);
        FakeApi.callback.success(new JSONObject("{response:[{user_id:42,friend_status:2}]}"));
        assertEquals("friends.delete", FakeApi.method);
        FakeApi.callback.success(new JSONObject("{response:{success:1}}"));
        assertEquals(2, success[0]);
    }
    @Test public void cancelledOrStalePreflightNeverMutatesAccount() throws Exception {
        FriendRequestsRepository.ActionCallback result = new FriendRequestsRepository.ActionCallback() {
            @Override public void success() { fail(); }
            @Override public void error(FriendsError error) { fail(); }
        };
        FriendsRepository.Request request = repository.respond(42, false, result);
        VKApi.Callback preflight = FakeApi.callback;
        request.cancel();
        preflight.success(new JSONObject("{response:[{user_id:42,friend_status:2}]}"));
        assertEquals("friends.areFriends", FakeApi.method);
        repository.respond(42, true, result); preflight = FakeApi.callback;
        Session.save(context, "different-synthetic-token", "102");
        preflight.success(new JSONObject("{response:[{user_id:42,friend_status:2}]}"));
        assertEquals("friends.areFriends", FakeApi.method);
    }
    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class FakeApi {
        static String method, params;
        static VKApi.Callback callback;
        @Implementation protected static void get(Context context, String name, String query, VKApi.Callback result) {
            method = name; params = query; callback = result;
        }
        @Implementation protected static void mutate(Context context, String name, String query, VKApi.Callback result) {
            method = name; params = query; callback = result;
        }
    }
}
