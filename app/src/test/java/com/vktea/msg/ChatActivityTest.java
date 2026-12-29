package com.vktea.msg;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.lifecycle.ViewModelProvider;

import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.feed.ViewerPhoto;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

import java.util.Collections;

/** Every transport seam is replaced; these tests never open a real conversation. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class ChatActivityTest {
    private ActivityController<OfflineChat> controller;
    private OfflineChat activity;

    @After public void close() { if (controller != null) controller.close(); }

    private void open(long peerId) {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), OfflineChat.class)
                .putExtra(ChatActivity.EXTRA_PEER_ID, peerId)
                .putExtra(ChatActivity.EXTRA_TITLE, "Synthetic peer");
        controller = Robolectric.buildActivity(OfflineChat.class, intent).setup();
        activity = controller.get();
    }

    private void deliver(String json) throws Exception {
        activity.pending.success(new JSONObject(json));
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void historyBindsPeerAndEveryAttachmentThroughProductionAdapter() throws Exception {
        open(42);
        assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_loading).getVisibility());
        deliver("{\"response\":{\"profiles\":[{\"id\":42,\"first_name\":\"Test\","
                + "\"last_name\":\"Peer\",\"online\":1}],\"items\":[{\"id\":5,\"from_id\":42,"
                + "\"date\":1234,\"text\":\"Synthetic message\",\"attachments\":["
                + "{\"type\":\"video\",\"video\":{\"id\":9,\"owner_id\":42,\"title\":\"Video\"}},"
                + "{\"type\":\"doc\",\"doc\":{\"title\":\"Synthetic document\"}}]}]}}");
        assertEquals("Test Peer", ((TextView) activity.findViewById(R.id.chat_peer_name)).getText().toString());
        assertEquals(activity.getString(R.string.online_now),
                ((TextView) activity.findViewById(R.id.chat_peer_status)).getText().toString());
        RecyclerView list = activity.findViewById(R.id.chat_list);
        assertTrue(list.getAdapter() instanceof ChatMessagesAdapter);
        assertEquals(1, list.getAdapter().getItemCount());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_loading).getVisibility());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_state).getVisibility());
        // The test has not laid out or displayed a message row yet.
        assertEquals(0, activity.readCalls);
    }

    @Test public void chatPhotoViewerRetainsResponsePhotoIdentityAccessKeyAndCounts() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[{\"id\":999,\"from_id\":42,\"date\":1234,\"attachments\":["
                + "{\"type\":\"photo\",\"photo\":{\"id\":73,\"owner_id\":-91,\"access_key\":\"synthetic-chat-key\","
                + "\"likes\":{\"count\":4,\"user_likes\":1},\"photo_604\":\"file:///synthetic-chat-photo.png\"}}]}]}}");
        RecyclerView list = activity.findViewById(R.id.chat_list);
        ChatMessagesAdapter adapter = (ChatMessagesAdapter) list.getAdapter();
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.attachments.getChildAt(0).performClick());
        Intent opened = shadowOf(activity).getNextStartedActivity();
        java.util.ArrayList<ViewerPhoto> metadata = opened.getParcelableArrayListExtra(ViewerPhoto.EXTRA_PHOTOS);
        assertEquals(73, metadata.get(0).id);
        assertEquals(-91, metadata.get(0).ownerId);
        assertEquals("synthetic-chat-key", metadata.get(0).accessKey);
        assertEquals(4, metadata.get(0).likes);
        assertTrue(metadata.get(0).liked);
        assertEquals(metadata.get(0).url, opened.getStringArrayListExtra("photos").get(0));
    }

    @Test public void sharedPostPhotoClickOpensFullGalleryAtSelectedPhoto() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[{\"id\":1,\"from_id\":42,\"date\":1234,\"attachments\":["
                + "{\"type\":\"wall\",\"wall\":{\"id\":73,\"owner_id\":-91,\"attachments\":["
                + "{\"type\":\"photo\",\"photo\":{\"id\":11,\"owner_id\":-91,\"photo_604\":\"https://images.invalid/a\"}},"
                + "{\"type\":\"photo\",\"photo\":{\"id\":12,\"owner_id\":-91,\"access_key\":\"synthetic-key\",\"photo_604\":\"https://images.invalid/b\"}}"
                + "]}}]}]}}");
        RecyclerView list = activity.findViewById(R.id.chat_list);
        ChatMessagesAdapter adapter = (ChatMessagesAdapter) list.getAdapter();
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(holder, 0);
        assertEquals(3, holder.attachments.getChildCount());
        assertTrue(holder.attachments.getChildAt(2).performClick());
        Intent opened = shadowOf(activity).getNextStartedActivity();
        assertEquals(com.vktea.feed.PhotoViewerActivity.class.getName(), opened.getComponent().getClassName());
        assertEquals(1, opened.getIntExtra("index", -1));
        assertEquals(java.util.Arrays.asList("https://images.invalid/a", "https://images.invalid/b"),
                opened.getStringArrayListExtra("photos"));
        java.util.ArrayList<ViewerPhoto> details = opened.getParcelableArrayListExtra(ViewerPhoto.EXTRA_PHOTOS);
        assertEquals(11, details.get(0).id);
        assertEquals(12, details.get(1).id);
        assertEquals("synthetic-key", details.get(1).accessKey);
    }

    @Test public void wallAndStoryKeepExistingNativeAndWebNavigationAfterVoiceIntegration() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[{\"id\":9,\"from_id\":42,\"date\":1234,\"attachments\":["
                + "{\"type\":\"wall\",\"wall\":{\"id\":73,\"owner_id\":-91,\"text\":\"Synthetic\"}},"
                + "{\"type\":\"story\",\"story\":{\"id\":7,\"owner_id\":42,\"url\":\"https://vk.com/story42_7\"}}]}]}}");
        RecyclerView list = activity.findViewById(R.id.chat_list);
        ChatMessagesAdapter adapter = (ChatMessagesAdapter) list.getAdapter();
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.attachments.getChildAt(0).performClick());
        Intent post = shadowOf(activity).getNextStartedActivity();
        assertEquals(com.vktea.feed.PostActivity.class.getName(), post.getComponent().getClassName());
        assertEquals(-91, post.getLongExtra("owner_id", 0));
        assertEquals(73, post.getLongExtra("post_id", 0));
        assertTrue(holder.attachments.getChildAt(1).performClick());
        Intent story = shadowOf(activity).getNextStartedActivity();
        assertEquals(com.vktea.auth.AuthWebViewActivity.class.getName(), story.getComponent().getClassName());
        assertEquals("https://vk.com/story42_7", story.getDataString());
    }

    @Test public void failedAndMalformedHistoryOfferSingleExplicitRetryAndEmptyIsDifferent() throws Exception {
        open(42);
        activity.pending.error(new Exception("Synthetic private transport detail"));
        assertEquals(activity.getString(R.string.chat_load_failed),
                ((TextView) activity.findViewById(R.id.chat_state_text)).getText().toString());
        assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_retry).getVisibility());
        activity.findViewById(R.id.chat_retry).performClick();
        activity.findViewById(R.id.chat_retry).performClick();
        assertEquals(2, activity.requests);
        deliver("{\"response\":{}}");
        assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_retry).getVisibility());
        activity.findViewById(R.id.chat_retry).performClick();
        deliver("{\"response\":{\"items\":[]}}");
        assertEquals(activity.getString(R.string.chat_empty),
                ((TextView) activity.findViewById(R.id.chat_state_text)).getText().toString());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_retry).getVisibility());
        assertEquals(3, activity.requests);
    }

    @Test public void composerOnlySubmitsNonblankTextThroughExplicitClick() {
        open(42);
        EditText input = activity.findViewById(R.id.chat_input);
        View send = activity.findViewById(R.id.chat_send);
        assertFalse(send.isEnabled());
        input.setText("  \n  ");
        assertFalse(send.isEnabled());
        input.setText("  Local synthetic draft  ");
        assertTrue(send.isEnabled());
        assertEquals(0, activity.sendCalls);
        send.performClick();
        assertEquals(1, activity.sendCalls);
        assertEquals("Local synthetic draft", activity.sent);
        assertEquals("", input.getText().toString());
        assertFalse(send.isEnabled());
        assertNull(input.getBackground());
    }

    private ChatMessage syntheticMessage(long id, String text) {
        return new ChatMessage(id, false, 42, "Synthetic peer", "", text,
                System.currentTimeMillis() / 1000L, Collections.emptyList());
    }

    private void attach(String method, ChatMessage message) {
        ReflectionHelpers.callInstanceMethod(activity, method,
                ReflectionHelpers.ClassParameter.from(ChatMessage.class, message));
    }

    @Test public void forwardOnlyCanBeSentAndRetainsItsContentOnUnconfirmedResult() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[]}}");
        activity.useRealSend = true;
        attach("attachForwardToBar", syntheticMessage(15, "Synthetic forwarded text"));
        View send = activity.findViewById(R.id.chat_send);
        assertTrue(send.isEnabled());
        send.performClick();
        assertEquals(1, activity.requestSendCalls);
        assertEquals("", activity.requestText);
        assertEquals(Collections.singletonList(15L), activity.requestForwardIds);
        assertFalse(send.isEnabled());
        RecyclerView list = activity.findViewById(R.id.chat_list);
        ChatMessagesAdapter adapter = (ChatMessagesAdapter) list.getAdapter();
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.time.getContentDescription().toString().contains("Отправка…"));
        assertEquals("Synthetic forwarded text",
                ((TextView) holder.header.findViewById(R.id.fwd_text)).getText().toString());
        activity.sending.error(new Exception("Synthetic failure"));
        assertTrue(localStatus().contains("Отправка не подтверждена"));
        assertEquals(1, activity.requestSendCalls);
    }

    @Test public void cancellingReplyOrForwardKeepsTheDraft() {
        open(42);
        EditText input = activity.findViewById(R.id.chat_input);
        input.setText("Synthetic unsent draft");
        attach("attachReply", syntheticMessage(15, "Reply"));
        activity.findViewById(R.id.chat_context_cancel).performClick();
        assertEquals("Synthetic unsent draft", input.getText().toString());
        attach("attachForwardToBar", syntheticMessage(16, "Forward"));
        activity.findViewById(R.id.chat_context_cancel).performClick();
        assertEquals("Synthetic unsent draft", input.getText().toString());
        assertTrue(activity.findViewById(R.id.chat_send).isEnabled());
    }

    @Test public void stickerButtonPreservesDraftAndDisablesWhenReplyOrEditContextIsActive() {
        open(42);
        EditText input = activity.findViewById(R.id.chat_input);
        input.setText("Synthetic draft");
        View stickers = activity.findViewById(R.id.chat_stickers);
        assertTrue(stickers.isEnabled());
        stickers.performClick();
        assertEquals(1, activity.stickerPanelCalls);
        assertEquals("Synthetic draft", input.getText().toString());
        attach("attachReply", syntheticMessage(15, "Reply"));
        assertFalse(stickers.isEnabled());
        activity.findViewById(R.id.chat_context_cancel).performClick();
        assertTrue(stickers.isEnabled());
        attach("startEditing", syntheticMessage(16, "Edit"));
        assertFalse(stickers.isEnabled());
        activity.findViewById(R.id.chat_context_cancel).performClick();
        assertTrue(stickers.isEnabled());
    }

    @Test public void styleBComposerRetainsEveryActionAndPreservesDraftInStickerPicker() {
        android.content.SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE);
        boolean old = prefs.getBoolean("style_b", false);
        prefs.edit().putBoolean("style_b", true).commit();
        try {
            open(42);
            android.widget.LinearLayout composer = activity.findViewById(R.id.chat_composer);
            View input = activity.findViewById(R.id.chat_input);
            View stickers = activity.findViewById(R.id.chat_stickers);
            assertTrue(composer.indexOfChild(input) < composer.indexOfChild(stickers));
            for (int id : new int[]{R.id.chat_attach, R.id.chat_voice, R.id.chat_stickers, R.id.chat_send})
                assertEquals(View.VISIBLE, activity.findViewById(id).getVisibility());
            ((EditText) input).setText("Synthetic draft");
            assertTrue(activity.findViewById(R.id.chat_send).isEnabled());
            stickers.performClick();
            assertEquals(1, activity.stickerPanelCalls);
            assertEquals("Synthetic draft", ((EditText) input).getText().toString());
            attach("attachReply", syntheticMessage(15, "Reply"));
            assertFalse(stickers.isEnabled());
            activity.findViewById(R.id.chat_context_cancel).performClick();
            assertTrue(stickers.isEnabled());
        } finally {
            prefs.edit().putBoolean("style_b", old).commit();
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Test public void styleBInlineStickersSwitchAndRestoreWithoutResendingOrLosingDraft() {
        android.content.Context context = RuntimeEnvironment.getApplication();
        android.content.SharedPreferences prefs = context.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE);
        boolean old = prefs.getBoolean("style_b", false);
        prefs.edit().putBoolean("style_b", true).commit();
        Session.save(context, "synthetic-inline-token", "12");
        InlineStickerPanel.repository = new InlineStickerRepository();
        try {
            open(42);
            activity.useInlineStickers = true;
            EditText input = activity.findViewById(R.id.chat_input);
            input.setText("Synthetic draft");
            View toggle = activity.findViewById(R.id.chat_stickers);
            toggle.performClick();
            assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_sticker_panel).getVisibility());
            StickerPanelFragment panel = (StickerPanelFragment) activity.getSupportFragmentManager()
                    .findFragmentByTag(StickerPanelFragment.TAG);
            assertNotNull(panel);
            assertFalse(panel.getShowsDialog());
            assertNull(panel.getDialog());
            assertEquals(1, InlineStickerPanel.repository.loads);
            input.performClick();
            assertEquals(View.GONE, activity.findViewById(R.id.chat_sticker_panel).getVisibility());
            toggle.performClick();
            attach("attachReply", syntheticMessage(15, "Reply"));
            assertEquals(View.GONE, activity.findViewById(R.id.chat_sticker_panel).getVisibility());
            assertFalse(toggle.isEnabled());
            activity.findViewById(R.id.chat_context_cancel).performClick();
            toggle.performClick();
            StickerItem sticker = new StickerItem(17, "");
            InlineStickerPanel.repository.load.success(java.util.Arrays.asList(
                    new StickerPack(9, "Synthetic", Collections.singletonList(sticker)),
                    new StickerPack(10, "Another", Collections.singletonList(new StickerItem(18, "")))));
            panel.focusTarget(10, 18);
            assertEquals(1, (int) ReflectionHelpers.getField(panel, "selected"));
            panel.focusTarget(9, 17);
            assertEquals(0, (int) ReflectionHelpers.getField(panel, "selected"));
            StickerPanelViewModel model = new ViewModelProvider(panel, panel.stickerModelFactory())
                    .get(StickerPanelViewModel.class);
            RecyclerView.Adapter stickers = ReflectionHelpers.getField(panel, "adapter");
            RecyclerView parent = new RecyclerView(activity);
            RecyclerView.ViewHolder row = stickers.onCreateViewHolder(parent, 0);
            stickers.onBindViewHolder(row, 0);
            row.itemView.performClick();
            assertEquals(1, InlineStickerPanel.repository.sends);
            assertTrue(model.state().getValue().sending);
            toggle.performClick();
            assertEquals(View.GONE, activity.findViewById(R.id.chat_sticker_panel).getVisibility());
            toggle.performClick();
            assertEquals(1, InlineStickerPanel.repository.loads);
            assertEquals(1, InlineStickerPanel.repository.sends);
            assertEquals("Synthetic draft", input.getText().toString());

            controller.recreate();
            activity = controller.get();
            assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_sticker_panel).getVisibility());
            assertEquals(1, InlineStickerPanel.repository.loads);
            assertEquals(1, InlineStickerPanel.repository.sends);
            assertEquals("Synthetic draft", ((EditText) activity.findViewById(R.id.chat_input)).getText().toString());
            activity.getOnBackPressedDispatcher().onBackPressed();
            assertEquals(View.GONE, activity.findViewById(R.id.chat_sticker_panel).getVisibility());
            assertFalse(activity.isFinishing());
            InlineStickerPanel.repository.send.success(101L);
            assertEquals(1, InlineStickerPanel.repository.sends);
        } finally {
            prefs.edit().putBoolean("style_b", old).commit();
            Session.clear(context);
        }
    }

    @Test @Config(sdk = 35)
    public void styleBInlinePanelYieldsWhenKeyboardAppears() {
        android.content.Context context = RuntimeEnvironment.getApplication();
        android.content.SharedPreferences prefs = context.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE);
        boolean old = prefs.getBoolean("style_b", false);
        prefs.edit().putBoolean("style_b", true).commit();
        Session.save(context, "synthetic-inline-ime-token", "12");
        InlineStickerPanel.repository = new InlineStickerRepository();
        try {
            open(42);
            activity.useInlineStickers = true;
            activity.findViewById(R.id.chat_stickers).performClick();
            View root = activity.findViewById(R.id.chat_root);
            ViewCompat.dispatchApplyWindowInsets(root, new WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, 0, 24))
                    .setVisible(WindowInsetsCompat.Type.ime(), false).build());
            assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_sticker_panel).getVisibility());
            ViewCompat.dispatchApplyWindowInsets(root, new WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, 0, 24))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 300))
                    .setVisible(WindowInsetsCompat.Type.ime(), true).build());
            assertEquals(View.GONE, activity.findViewById(R.id.chat_sticker_panel).getVisibility());
            assertEquals(300, root.getPaddingBottom());
        } finally {
            prefs.edit().putBoolean("style_b", old).commit();
            Session.clear(context);
        }
    }

    @Test public void messageStickerOpensItsPackInsteadOfImageOrSending() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[{\"id\":999,\"from_id\":42,\"date\":1234,\"attachments\":["
                + "{\"type\":\"sticker\",\"sticker\":{\"sticker_id\":17,\"product_id\":9,"
                + "\"photo_128\":\"file:///synthetic-sticker.png\"}}]}]}}");
        RecyclerView list = activity.findViewById(R.id.chat_list);
        ChatMessagesAdapter adapter = (ChatMessagesAdapter) list.getAdapter();
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.attachments.getChildAt(0).performClick());
        assertEquals(1, activity.stickerPackCalls);
        assertEquals(9, activity.openedStickerPackId); assertEquals(17, activity.openedStickerId);
        assertEquals(0, activity.requestSendCalls);
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    @Test public void cancelledEditRestoresOriginalUnsentDraft() {
        open(42);
        EditText input = activity.findViewById(R.id.chat_input);
        input.setText("Earlier draft");
        attach("startEditing", syntheticMessage(15, "Old message"));
        input.setText("Edited message");
        activity.findViewById(R.id.chat_context_cancel).performClick();
        assertEquals("Earlier draft", input.getText().toString());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_context_bar).getVisibility());
    }

    @Test public void failedEditKeepsTextAndAllowsExplicitRetrySuccessfulEditRestoresDraft() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[]}}");
        activity.useRealSend = true;
        EditText input = activity.findViewById(R.id.chat_input);
        input.setText("Earlier draft");
        attach("startEditing", syntheticMessage(15, "Old message"));
        input.setText("Edited message");
        View send = activity.findViewById(R.id.chat_send);
        send.performClick();
        assertEquals(1, activity.editCalls);
        assertFalse(send.isEnabled());
        assertEquals("Edited message", input.getText().toString());
        activity.editing.failed();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Edited message", input.getText().toString());
        assertTrue(send.isEnabled());
        send.performClick();
        assertEquals(2, activity.editCalls);
        activity.editing.complete(new JSONObject("{\"response\":1}"));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Earlier draft", input.getText().toString());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_context_bar).getVisibility());
    }

    @Test public void vkEditErrorKeepsTheEditorAndShowsTheCode() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[]}}");
        activity.useRealSend = true;
        EditText input = activity.findViewById(R.id.chat_input);
        attach("startEditing", syntheticMessage(15, "Old message"));
        input.setText("Edited message");
        View send = activity.findViewById(R.id.chat_send);
        send.performClick();
        assertEquals(1, activity.editCalls);
        activity.editing.apiError(920);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Edited message", input.getText().toString());
        assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_context_bar).getVisibility());
        assertTrue(send.isEnabled());
        String toast = ShadowToast.getTextOfLatestToast();
        assertNotNull(toast);
        assertTrue(toast, toast.contains("920"));
    }

    @Test public void lateEditSuccessDoesNotEraseNewDraftOrNewContext() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[]}}");
        activity.useRealSend = true;
        EditText input = activity.findViewById(R.id.chat_input);
        input.setText("Earlier draft");
        attach("startEditing", syntheticMessage(15, "Old message"));
        input.setText("Edited message");
        activity.findViewById(R.id.chat_send).performClick();
        activity.findViewById(R.id.chat_context_cancel).performClick();
        input.setText("Newer draft");
        attach("attachReply", syntheticMessage(16, "Other message"));
        activity.editing.complete(new JSONObject("{\"response\":1}"));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Newer draft", input.getText().toString());
        assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_context_bar).getVisibility());
    }

    @Test public void tokenRefreshDoesNotLetAnOldEditResultEraseTheEditor() throws Exception {
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token-a", "42");
        shadowOf(Looper.getMainLooper()).idle();
        try {
            open(99);
            deliver("{\"response\":{\"items\":[]}}");
            activity.useRealSend = true;
            EditText input = activity.findViewById(R.id.chat_input);
            input.setText("Original draft");
            attach("startEditing", syntheticMessage(15, "Old message"));
            input.setText("Unconfirmed edit");
            activity.findViewById(R.id.chat_send).performClick();
            Session.save(activity, "synthetic-token-refreshed", "42");
            shadowOf(Looper.getMainLooper()).idle();
            activity.editing.complete(new JSONObject("{\"response\":1}"));
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(activity.isFinishing());
            assertEquals("Unconfirmed edit", input.getText().toString());
            assertTrue(activity.findViewById(R.id.chat_send).isEnabled());
            assertEquals(View.VISIBLE, activity.findViewById(R.id.chat_context_bar).getVisibility());
            activity.findViewById(R.id.chat_context_cancel).performClick();
            assertEquals("Original draft", input.getText().toString());
        } finally {
            Session.clear(RuntimeEnvironment.getApplication());
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test public void switchingAccountDuringEditClearsDraftAndIgnoresTheOldResult() throws Exception {
        Session.save(RuntimeEnvironment.getApplication(), "synthetic-token-a", "42");
        shadowOf(Looper.getMainLooper()).idle();
        try {
            open(99);
            deliver("{\"response\":{\"items\":[]}}");
            activity.useRealSend = true;
            EditText input = activity.findViewById(R.id.chat_input);
            input.setText("Private earlier draft");
            attach("startEditing", syntheticMessage(15, "Old message"));
            input.setText("Private edit");
            activity.findViewById(R.id.chat_send).performClick();
            Session.save(activity, "synthetic-token-b", "43");
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(activity.isFinishing());
            assertEquals("", input.getText().toString());
            activity.editing.complete(new JSONObject("{\"response\":1}"));
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("", input.getText().toString());
            assertEquals(View.GONE, activity.findViewById(R.id.chat_context_bar).getVisibility());
        } finally {
            Session.clear(RuntimeEnvironment.getApplication());
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test public void forwardingWithoutTextToSelfUsesRealForwardTransport() throws Exception {
        DialogsParser.setSelfId(42);
        try {
            open(42);
            deliver("{\"response\":{\"items\":[]}}");
            java.util.concurrent.atomic.AtomicReference<okhttp3.Request> captured =
                    new java.util.concurrent.atomic.AtomicReference<>();
            okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
                captured.set(chain.request());
                return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200).message("Synthetic").body(okhttp3.ResponseBody.create(
                                okhttp3.MediaType.get("application/json"), "{\"response\":99}")).build();
            }).build();
            activity.syntheticForwarder = new MessageForwarder(client,
                    okhttp3.HttpUrl.get("https://synthetic.invalid/"),
                    () -> new MessageForwarder.Credentials("synthetic-token", "", "42"));
            activity.useRealSend = true;
            activity.useRealTransport = true;
            attach("attachForwardToBar", syntheticMessage(15, "Synthetic self forward"));
            activity.findViewById(R.id.chat_send).performClick();
            for (int i = 0; i < 300 && captured.get() == null; i++) {
                Thread.sleep(10);
                shadowOf(Looper.getMainLooper()).idle();
            }
            assertNotNull(captured.get());
            assertEquals("/method/messages.send", captured.get().url().encodedPath());
            okhttp3.FormBody body = (okhttp3.FormBody) captured.get().body();
            java.util.Map<String, String> fields = new java.util.HashMap<>();
            for (int i = 0; i < body.size(); i++) fields.put(body.name(i), body.value(i));
            assertEquals("42", fields.get("peer_id"));
            assertEquals("15", fields.get("forward_messages"));
            assertFalse(fields.containsKey("message"));
        } finally {
            DialogsParser.setSelfId(0);
        }
    }

    @Test public void longPressServerMessageOffersForwardActionWithoutSending() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[{\"id\":15,\"from_id\":42,\"text\":\"Synthetic\"}]}}");
        RecyclerView list = activity.findViewById(R.id.chat_list);
        ChatMessagesAdapter adapter = (ChatMessagesAdapter) list.getAdapter();
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(holder, 0);
        assertTrue(holder.bubble.performLongClick());
        androidx.appcompat.app.AlertDialog dialog = (androidx.appcompat.app.AlertDialog)
                org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertNotNull(dialog);
        assertEquals(activity.getString(R.string.chat_action_reply), dialog.getListView().getItemAtPosition(0));
        assertEquals(activity.getString(R.string.chat_forward_action), dialog.getListView().getItemAtPosition(1));
        assertEquals(activity.getString(R.string.chat_action_copy), dialog.getListView().getItemAtPosition(2));
        assertEquals(activity.getString(R.string.chat_action_delete), dialog.getListView().getItemAtPosition(3));
        assertEquals(0, activity.sendCalls);
    }

    @Test public void invalidPeerNeverLoadsMarksReadOrSends() {
        open(0);
        assertEquals(0, activity.requests);
        assertEquals(0, activity.readCalls);
        assertFalse(activity.findViewById(R.id.chat_input).isEnabled());
        assertEquals(activity.getString(R.string.chat_unavailable),
                ((TextView) activity.findViewById(R.id.chat_state_text)).getText().toString());
    }

    @Test public void openingDialogPassesItsAvatarToChatHeader() {
        open(42);
        DialogsAdapter dialogs = new DialogsAdapter();
        dialogs.add(new Dialog(77, "Synthetic person", "file:///synthetic-avatar.png", "", 1234, false));
        RecyclerView parent = new RecyclerView(activity);
        parent.setLayoutManager(new LinearLayoutManager(activity));
        DialogsAdapter.DialogViewHolder holder = dialogs.onCreateViewHolder(parent, 0);
        dialogs.onBindViewHolder(holder, 0);
        holder.itemView.performClick();
        Intent opened = shadowOf(activity).getNextStartedActivity();
        assertEquals(77, opened.getLongExtra(ChatActivity.EXTRA_PEER_ID, 0));
        assertEquals("Synthetic person", opened.getStringExtra(ChatActivity.EXTRA_TITLE));
        assertEquals("file:///synthetic-avatar.png", opened.getStringExtra(ChatActivity.EXTRA_PHOTO));
    }

    @Test public void lateHistoryDoesNotChangeDestroyedActivity() throws Exception {
        open(42);
        VKApi.Callback old = activity.pending;
        controller.pause().stop().destroy();
        controller = null;
        old.success(new JSONObject("{\"response\":{\"items\":[{\"id\":1,\"text\":\"Late\"}]}}"));
        old.error(new Exception("Late synthetic error"));
        RecyclerView list = activity.findViewById(R.id.chat_list);
        assertEquals(0, list.getAdapter().getItemCount());
    }

    @Test public void historyArrivingAfterSendKeepsLocalMessage() throws Exception {
        open(42);
        activity.useRealSend = true;
        ((EditText) activity.findViewById(R.id.chat_input)).setText("Synthetic local message");
        activity.findViewById(R.id.chat_send).performClick();
        deliver("{\"response\":{\"items\":[]}}");
        RecyclerView list = activity.findViewById(R.id.chat_list);
        assertEquals(1, list.getAdapter().getItemCount());
        assertEquals(View.GONE, activity.findViewById(R.id.chat_state).getVisibility());
        activity.sending.success(new JSONObject("{\"response\":17}"));
        assertEquals(1, list.getAdapter().getItemCount());
    }

    @Test public void acceptedServerIdDeduplicatesLocalRowIfAlreadyLoadedInHistory() throws Exception {
        open(42);
        activity.useRealSend = true;
        ((EditText) activity.findViewById(R.id.chat_input)).setText("Synthetic local message");
        activity.findViewById(R.id.chat_send).performClick();
        deliver("{\"response\":{\"items\":[{\"id\":17,\"out\":1,\"text\":\"Synthetic local message\"}]}}");
        activity.sending.success(new JSONObject("{\"response\":17}"));
        RecyclerView list = activity.findViewById(R.id.chat_list);
        assertEquals(1, list.getAdapter().getItemCount());
    }

    @Test public void uncertainSendRemainsVisibleWithoutAutomaticRetry() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[]}}");
        activity.useRealSend = true;
        ((EditText) activity.findViewById(R.id.chat_input)).setText("Synthetic message");
        activity.findViewById(R.id.chat_send).performClick();
        assertTrue(localStatus().contains("Отправка…"));
        activity.sending.error(new Exception("Synthetic transport failure"));
        assertTrue(localStatus().contains("Отправка не подтверждена"));
        assertEquals(1, activity.requestSendCalls);
        activity.onLiveMessagesChanged();
        deliver("{\"response\":{\"items\":[]}}");
        assertTrue(localStatus().contains("Отправка не подтверждена"));
        assertEquals(1, activity.requestSendCalls);
    }

    @Test public void missingServerIdIsUnconfirmedAndAcceptedIdIsNotMarkedRead() throws Exception {
        open(42);
        deliver("{\"response\":{\"items\":[]}}");
        activity.useRealSend = true;
        ((EditText) activity.findViewById(R.id.chat_input)).setText("Synthetic message");
        activity.findViewById(R.id.chat_send).performClick();
        activity.sending.success(new JSONObject("{\"response\":0}"));
        assertTrue(localStatus().contains("Отправка не подтверждена"));
        ((EditText) activity.findViewById(R.id.chat_input)).setText("Another synthetic message");
        activity.findViewById(R.id.chat_send).performClick();
        activity.sending.success(new JSONObject("{\"response\":17}"));
        RecyclerView list = activity.findViewById(R.id.chat_list);
        ChatMessagesAdapter adapter = (ChatMessagesAdapter) list.getAdapter();
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(1));
        adapter.onBindViewHolder(holder, 1);
        String described = holder.time.getContentDescription() == null
                ? "" : holder.time.getContentDescription().toString();
        assertFalse(described.contains("✓"));
        assertFalse(described.contains("Отправка не подтверждена"));
        assertEquals(2, activity.requestSendCalls);
    }

    private String localStatus() {
        RecyclerView list = activity.findViewById(R.id.chat_list);
        ChatMessagesAdapter adapter = (ChatMessagesAdapter) list.getAdapter();
        ChatMessagesAdapter.Holder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        adapter.onBindViewHolder(holder, 0);
        return holder.time.getContentDescription() == null
                ? "" : holder.time.getContentDescription().toString();
    }

    @Test public void liveEventDuringHistoryLoadTriggersOneFollowUpAndMarksNewIncomingRead() throws Exception {
        open(42);
        activity.onLiveMessagesChanged();
        activity.onLiveMessagesChanged();
        assertEquals(1, activity.requests);
        deliver("{\"response\":{\"items\":[{\"id\":1,\"from_id\":42,\"text\":\"first\"}]}}");
        assertEquals(2, activity.requests);
        deliver("{\"response\":{\"items\":[{\"id\":2,\"from_id\":42,\"text\":\"new\"},{\"id\":1,\"from_id\":42,\"text\":\"first\"}]}}");
        assertEquals(2, ((RecyclerView) activity.findViewById(R.id.chat_list)).getAdapter().getItemCount());
        // No visible layout was supplied, so loading alone does not send read receipts.
        assertEquals(0, activity.readCalls);
    }

    @Test public void successfulAttachmentDuringHistoryLoadSchedulesRefresh() throws Exception {
        open(42);
        activity.fileSent.run();
        activity.voiceSent.run();
        assertEquals(1, activity.requests);
        deliver("{\"response\":{\"items\":[]}}");
        assertEquals(2, activity.requests);
        deliver("{\"response\":{\"items\":[{\"id\":9,\"text\":\"sent fixture\"}]}}");
        assertEquals(1, ((RecyclerView) activity.findViewById(R.id.chat_list)).getAdapter().getItemCount());
    }

    @Test @Config(sdk = 35)
    public void imeInsetReplacesNavigationInsetAndPreservesSideAndStatusInsets() {
        open(42);
        View root = activity.findViewById(R.id.chat_root);
        WindowInsetsCompat insets = new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(12, 24, 16, 32))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 300)).build();
        ViewCompat.dispatchApplyWindowInsets(root, insets);
        assertEquals(12, root.getPaddingLeft());
        assertEquals(24, root.getPaddingTop());
        assertEquals(16, root.getPaddingRight());
        assertEquals(300, root.getPaddingBottom());
    }

    public static class OfflineChat extends ChatActivity {
        @Override protected void prefetchStickers() { }
        int stickerPanelCalls;
        int stickerPackCalls;
        long openedStickerPackId, openedStickerId;
        boolean useInlineStickers;
        @Override protected void openStickerPanel() {
            stickerPanelCalls++;
            if (useInlineStickers) super.openStickerPanel();
        }
        @Override protected void openStickerPack(long packId, long stickerId) {
            stickerPackCalls++; openedStickerPackId = packId; openedStickerId = stickerId;
            if (useInlineStickers) super.openStickerPack(packId, stickerId);
        }
        @Override protected StickerPanelFragment createInlineStickerPanel(long packId, long stickerId) {
            if (!useInlineStickers) return super.createInlineStickerPanel(packId, stickerId);
            InlineStickerPanel panel = new InlineStickerPanel();
            android.os.Bundle args = new android.os.Bundle();
            args.putLong("peer", 42); args.putLong("target_pack", packId); args.putLong("target_sticker", stickerId);
            panel.setArguments(args);
            return panel;
        }
        @Override protected void subscribeLiveUpdates() { }
        @Override protected void unsubscribeLiveUpdates() { }
        Runnable fileSent;
        Runnable voiceSent;
        @Override protected VoiceMessageRecorder createVoiceRecorder(long peer, Runnable sent) {
            voiceSent = sent; return super.createVoiceRecorder(peer, sent);
        }
        @Override protected ChatFileSender createFileSender(long peer, Runnable sent) {
            fileSent = sent; return super.createFileSender(peer, sent);
        }
        VKApi.Callback pending;
        VKApi.Callback sending;
        boolean useRealSend;
        boolean useRealTransport;
        MessageForwarder syntheticForwarder;
        int requests;
        int readCalls;
        int sendCalls;
        int requestSendCalls;
        int editCalls;
        String sent;
        String requestText;
        java.util.List<Long> requestForwardIds;
        MessageForwarder.Callback editing;
        @Override protected void requestHistory(VKApi.Callback callback) { requests++; pending = callback; }
        @Override protected void markRead(java.util.List<Long> ids) { readCalls++; }
        @Override protected void sendMessage(String text) {
            if (useRealSend) super.sendMessage(text);
            else { sendCalls++; sent = text; }
        }
        @Override MessageForwarder createMessageForwarder() { return syntheticForwarder == null ? super.createMessageForwarder() : syntheticForwarder; }
        @Override protected void requestSend(String text, long replyTo, java.util.List<Long> forwardIds, VKApi.Callback callback) { requestSendCalls++; requestText = text; requestForwardIds = new java.util.ArrayList<>(forwardIds); sending = callback; if (useRealTransport) super.requestSend(text, replyTo, forwardIds, callback); }
        @Override protected void requestEdit(long target, String text, MessageForwarder.Callback callback) { editCalls++; editing = callback; }
    }

    public static class InlineStickerPanel extends StickerPanelFragment {
        static InlineStickerRepository repository;
        @androidx.annotation.NonNull @Override ViewModelProvider.Factory stickerModelFactory() {
            return new ViewModelProvider.Factory() {
                @androidx.annotation.NonNull @Override public <T extends androidx.lifecycle.ViewModel> T create(
                        @androidx.annotation.NonNull Class<T> type) {
                    return type.cast(new StickerPanelViewModel(RuntimeEnvironment.getApplication(), repository));
                }
            };
        }
    }
    private static class InlineStickerRepository implements StickerRepository {
        int loads, sends;
        Callback<java.util.List<StickerPack>> load;
        Callback<Long> send;
        @Override public Request load(Callback<java.util.List<StickerPack>> callback) { loads++; load = callback; return () -> { }; }
        @Override public Request send(long peerId, long stickerId, int randomId, Callback<Long> callback) { sends++; send = callback; return () -> { }; }
        @Override public void close() { }
    }
}
