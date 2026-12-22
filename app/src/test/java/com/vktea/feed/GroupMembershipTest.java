package com.vktea.feed;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class GroupMembershipTest {
    private ActivityController<Host> controller;
    private OfflineProfile profile;

    @Before public void open() {
        controller = Robolectric.buildActivity(Host.class).setup();
        profile = controller.get().profile;
    }
    @After public void close() {
        controller.get().getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
                .edit().remove("style_b").commit();
        controller.close();
    }

    @Test public void joinRequiresConfirmationAndReloadsMembership() throws Exception {
        complete(0, true);
        ProfileFragment.HeadHolder holder = head();
        assertEquals(View.VISIBLE, holder.buttons.getVisibility());
        assertEquals(View.GONE, holder.messageBtn.getVisibility());
        holder.friendBtn.performClick();
        assertEquals(0, profile.actions.size());
        latestDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, profile.actions.size());
        assertTrue(profile.join);
        profile.actions.get(0).success(new JSONObject("{\"response\":1}"));
        assertEquals(2, profile.profiles.size());
        assertEquals(2, profile.walls.size());
        assertEquals(View.GONE, head().buttons.getVisibility());
        profile.profiles.get(1).success(group(1, true));
        profile.walls.get(1).success(wall());
        assertEquals(controller.get().getString(R.string.group_leave), head().friendBtn.getText().toString());
    }

    @Test public void styleBGroupKeepsTheMembershipConfirmation() throws Exception {
        controller.get().getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("style_b", true).commit();
        complete(0, true);
        ProfileFragment.HeadHolder holder = head();
        assertTrue(holder.itemView.findViewById(R.id.cover_frame).getClipToOutline());
        assertEquals(View.GONE, holder.messageBtn.getVisibility());
        assertEquals(View.VISIBLE, holder.friendBtn.getVisibility());
        holder.friendBtn.performClick();
        assertTrue(profile.actions.isEmpty());
        latestDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, profile.actions.size());
        assertTrue(profile.join);
    }

    @Test public void unknownOrUnavailableMembershipDoesNotOfferJoin() throws Exception {
        profile.profiles.get(0).success(new JSONObject("{\"response\":[{\"id\":42,\"name\":\"Test\"}]}"));
        profile.walls.get(0).success(wall());
        assertEquals(View.GONE, head().buttons.getVisibility());
    }

    @Test public void pendingRequestIsVisibleAndCannotBeResent() throws Exception {
        JSONObject pending = new JSONObject().put("id", 42).put("name", "Test")
                .put("is_member", 0).put("member_status", 4);
        profile.profiles.get(0).success(new JSONObject().put("response", new org.json.JSONArray().put(pending)));
        profile.walls.get(0).success(wall());
        ProfileFragment.HeadHolder holder = head();
        assertEquals(View.VISIBLE, holder.buttons.getVisibility());
        assertEquals(controller.get().getString(R.string.group_request_pending), holder.friendBtn.getText().toString());
        assertFalse(holder.friendBtn.isEnabled());
        assertTrue(profile.actions.isEmpty());
    }

    @Test public void errorDoesNotPretendTheRequestSucceeded() throws Exception {
        complete(1, true);
        head().friendBtn.performClick();
        latestDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(profile.join);
        profile.actions.get(0).success(new JSONObject("{\"response\":0}"));
        assertEquals(1, profile.profiles.size());
        assertEquals(controller.get().getString(R.string.group_leave), head().friendBtn.getText().toString());
    }

    @Test public void staleDialogCannotMutateAnotherSession() throws Exception {
        complete(0, true);
        head().friendBtn.performClick();
        AlertDialog dialog = latestDialog();
        Session.save(controller.get(), "synthetic-token", "10");
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(profile.actions.isEmpty());
    }

    @Test public void staleDialogCannotMutateAfterProfileRefresh() throws Exception {
        complete(0, true);
        head().friendBtn.performClick();
        AlertDialog dialog = latestDialog();
        profile.refreshContent();
        profile.profiles.get(1).success(group(1, true));
        profile.walls.get(1).success(wall());
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(profile.actions.isEmpty());
    }

    private void complete(int member, boolean canJoin) throws Exception {
        profile.profiles.get(0).success(group(member, canJoin));
        profile.walls.get(0).success(wall());
    }
    private static JSONObject group(int member, boolean canJoin) throws Exception {
        return new JSONObject().put("response", new org.json.JSONArray().put(new JSONObject().put("id", 42)
                .put("name", "Test").put("is_member", member).put("can_join", canJoin ? 1 : 0)));
    }
    private static JSONObject wall() throws Exception {
        return new JSONObject("{\"response\":{\"items\":[]}}");
    }
    private ProfileFragment.HeadHolder head() {
        RecyclerView list = profile.requireView().findViewById(R.id.profile_wall);
        ProfileFragment.ProfileAdapter adapter = (ProfileFragment.ProfileAdapter) list.getAdapter();
        ProfileFragment.HeadHolder holder = (ProfileFragment.HeadHolder) adapter.onCreateViewHolder(list, 0);
        adapter.onBindViewHolder(holder, 0);
        return holder;
    }
    private static AlertDialog latestDialog() {
        Dialog dialog = ShadowAlertDialog.getLatestDialog();
        assertTrue(dialog instanceof AlertDialog);
        return (AlertDialog) dialog;
    }
    public static class Host extends AppCompatActivity {
        OfflineProfile profile;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            Session.save(this, "synthetic-token", "9");
            FrameLayout frame = new FrameLayout(this); frame.setId(R.id.content); setContentView(frame);
            profile = new OfflineProfile(); Bundle args = new Bundle(); args.putLong("user_id", -42); profile.setArguments(args);
            getSupportFragmentManager().beginTransaction().replace(R.id.content, profile).commitNow();
        }
    }
    public static class OfflineProfile extends ProfileFragment {
        final List<VKApi.Callback> profiles = new ArrayList<>(), walls = new ArrayList<>(), actions = new ArrayList<>();
        boolean join;
        @Override protected void requestProfile(VKApi.Callback callback) { profiles.add(callback); }
        @Override protected void requestWall(VKApi.Callback callback) { walls.add(callback); }
        @Override protected void requestMembership(boolean join, VKApi.Callback callback) { this.join = join; actions.add(callback); }
    }
}
