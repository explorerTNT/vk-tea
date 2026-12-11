package com.vktea.notifications;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import com.vktea.R;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Real fragment views with synthetic events and no account or network access. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w360dp-h800dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class NotificationsFragmentTest {
    static FakeRepository repository;
    private ActivityController<Host> host;

    @Before public void setup() {
        repository = new FakeRepository();
        host = Robolectric.buildActivity(Host.class).setup().visible();
        host.get().getSupportFragmentManager().beginTransaction().add(R.id.content, new TestFragment()).commitNow();
        settle();
    }
    @After public void close() { host.close(); repository = null; }

    @Test public void errorRetryAndEmptyResponseHaveDistinctVisibleStates() {
        assertEquals(1, repository.requests.size());
        assertEquals(View.VISIBLE, view(R.id.notifications_loading).getVisibility());
        repository.requests.get(0).error(NotificationsError.Kind.ACCESS); settle();
        assertEquals(View.GONE, view(R.id.notifications_loading).getVisibility());
        assertEquals(View.VISIBLE, view(R.id.notifications_notice_row).getVisibility());
        assertEquals(host.get().getString(R.string.notifications_error_access), text(R.id.notifications_notice));
        assertEquals(host.get().getString(R.string.notifications_load_failed), text(R.id.notifications_empty));
        view(R.id.notifications_retry).performClick();
        assertEquals(2, repository.requests.size());
        repository.requests.get(1).success(new EventPage(Collections.emptyList(), "", 0)); settle();
        assertEquals(View.GONE, view(R.id.notifications_notice_row).getVisibility());
        assertEquals(host.get().getString(R.string.notifications_empty), text(R.id.notifications_empty));
        assertEquals(0, list().getAdapter().getItemCount());
    }

    @Test public void paginationAndFailedRefreshKeepRowsAndAllowManualRetry() {
        repository.requests.get(0).success(page("Комментарий", "next")); settle();
        assertEquals(1, list().getAdapter().getItemCount());
        assertEquals(View.VISIBLE, view(R.id.notifications_more).getVisibility());
        view(R.id.notifications_more).performClick();
        assertEquals("next", repository.requests.get(1).cursor);
        repository.requests.get(1).success(page("Упоминание", "")); settle();
        assertEquals(2, list().getAdapter().getItemCount());
        assertEquals(View.GONE, view(R.id.notifications_more).getVisibility());
        new ViewModelProvider(fragment()).get(NotificationsViewModel.class).refresh();
        assertTrue(((SwipeRefreshLayout) view(R.id.notifications_refresh)).isRefreshing());
        repository.requests.get(2).error(NotificationsError.Kind.NETWORK); settle();
        assertFalse(((SwipeRefreshLayout) view(R.id.notifications_refresh)).isRefreshing());
        assertEquals(2, list().getAdapter().getItemCount());
        assertEquals(View.VISIBLE, view(R.id.notifications_notice_row).getVisibility());
        view(R.id.notifications_retry).performClick();
        assertEquals("", repository.requests.get(3).cursor);
        repository.requests.get(3).success(page("Новый ответ", "")); settle();
        assertEquals(1, list().getAdapter().getItemCount());
        assertEquals(View.GONE, view(R.id.notifications_notice_row).getVisibility());
    }

    @Test public void recreationKeepsPendingLoadAndOnlyNewViewReceivesResults() {
        RecyclerView old = list(); host.recreate(); settle();
        assertNull(old.getAdapter());
        assertNotSame(old, list());
        assertEquals(1, repository.requests.size());
        repository.requests.get(0).success(page("Ответ", "")); settle();
        assertEquals(1, list().getAdapter().getItemCount());
        assertEquals(View.GONE, view(R.id.notifications_loading).getVisibility());
    }

    @Test public void filterDialogFromPreviousSessionCannotStartRequest() {
        fragment().showFilterDialog();
        settle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        com.vktea.auth.Session.save(host.get(), "synthetic-token", "12345");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertFalse(dialog.isShowing());
        assertEquals(1, repository.requests.size());
        host.get().getSharedPreferences("session", 0).edit().clear().commit();
    }

    @Test public void filterDialogRequiresSelectionAndAppliesOnlyChosenCategories() {
        fragment().showFilterDialog();
        settle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(dialog.getListView().isItemChecked(0));
        dialog.getListView().performItemClick(null, 0, 0);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(dialog.isShowing());
        assertEquals(1, repository.requests.size());
        dialog.getListView().performItemClick(null, 4, 4);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertFalse(dialog.isShowing());
        assertEquals(2, repository.requests.size());
        assertEquals("likes", new ViewModelProvider(fragment()).get(NotificationsViewModel.class).getCurrentState().filters);
    }

    @Test public void selectingAllListedCategoriesIsNotVkDefault() {
        fragment().showFilterDialog(); settle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        for (int i = 1; i <= NotificationFilters.KEYS.length; i++) dialog.getListView().performItemClick(null, i, i);
        assertFalse(dialog.getListView().isItemChecked(0));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals(String.join(",", NotificationFilters.KEYS),
                new ViewModelProvider(fragment()).get(NotificationsViewModel.class).getCurrentState().filters);
        fragment().showFilterDialog(); settle();
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        dialog.getListView().performItemClick(null, 0, 0);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals("", new ViewModelProvider(fragment()).get(NotificationsViewModel.class).getCurrentState().filters);
    }

    @Test public void markingAllRequiresConfirmationAndDoesNotRunOnCancel() {
        fragment().showMarkViewedDialog(); settle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing()); assertTrue(repository.marks.isEmpty());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); settle();
        assertTrue(repository.marks.isEmpty());
        fragment().showMarkViewedDialog(); settle();
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); settle();
        assertEquals(1, repository.marks.size());
    }

    @Test public void confirmationFromPreviousSessionCannotSendMark() {
        fragment().showMarkViewedDialog(); settle();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        com.vktea.auth.Session.save(host.get(), "synthetic-token", "12345");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); settle();
        assertTrue(repository.marks.isEmpty());
        host.get().getSharedPreferences("session", 0).edit().clear().commit();
    }

    @Test public void recycledRowsDropPriorContentAndOnlySafeVkTargetsOpen() {
        NotificationsAdapter adapter = (NotificationsAdapter) list().getAdapter();
        NotificationsAdapter.Holder holder = adapter.onCreateViewHolder(list(), 0);
        NotificationEvent safe = event("Первый", "Контекст", "https://vk.com/wall1_2");
        adapter.submit(Collections.singletonList(safe)); adapter.onBindViewHolder(holder, 0);
        assertEquals("Контекст", holder.parent.getText().toString());
        assertEquals(View.VISIBLE, holder.parent.getVisibility());
        holder.itemView.performClick();
        Intent opened = shadowOf(host.get()).getNextStartedActivity();
        assertNotNull(opened);
        // wall-ссылки открываются нативным экраном поста
        assertEquals(com.vktea.feed.PostActivity.class.getName(),
                opened.getComponent() == null ? "" : opened.getComponent().getClassName());
        assertEquals(1L, opened.getLongExtra("owner_id", 0));
        assertEquals(2L, opened.getLongExtra("post_id", 0));
        NotificationEvent empty = event("Второй", "", "");
        adapter.submit(Collections.singletonList(empty)); adapter.onBindViewHolder(holder, 0);
        assertEquals("Второй", holder.text.getText().toString());
        assertEquals(View.GONE, holder.parent.getVisibility());
        assertTrue(holder.itemView.performClick());
        fragment().openEvent(event("Внешняя ссылка", "", "https://vk.com.evil.invalid/path"));
        fragment().openEvent(event("Небезопасная ссылка", "", "http://vk.com/wall1_2"));
        assertNull(shadowOf(host.get()).getNextStartedActivity());
    }

    @Test public void supportedObjectsOpenInsideTeaAndUnsupportedVkLinksStayInApp() {
        fragment().openEvent(event("Фото", "", "https://m.vk.com/photo-7_42_key"));
        Intent photoIntent = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(com.vktea.feed.PhotoDiscussionActivity.class.getName(), photoIntent.getComponent().getClassName());
        com.vktea.feed.ViewerPhoto photo = photoIntent.getParcelableExtra(com.vktea.feed.PhotoDiscussionActivity.EXTRA_PHOTO);
        assertEquals(-7, photo.ownerId); assertEquals(42, photo.id); assertEquals("key", photo.accessKey);

        fragment().openEvent(new NotificationEvent("like_video", 1, "", "", "", "", "https://vk.com/video-7_42"));
        Intent video = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(com.vktea.feed.VideoPlayerActivity.class.getName(), video.getComponent().getClassName());
        assertEquals(-7, video.getLongExtra("owner_id", 0)); assertEquals(42, video.getLongExtra("video_id", 0));

        fragment().openEvent(new NotificationEvent("comment_video", 1, "", "", "", "", "https://vk.com/video-7_42?reply=1"));
        Intent discussion = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(com.vktea.auth.AuthWebViewActivity.class.getName(), discussion.getComponent().getClassName());
        assertEquals("https://vk.com/video-7_42?reply=1", discussion.getDataString());
        assertNotEquals(Intent.ACTION_VIEW, discussion.getAction());

        fragment().openEvent(event("Профиль", "", "https://vk.com/club19"));
        Intent profile = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(com.vktea.MainActivity.class.getName(), profile.getComponent().getClassName());
        assertEquals(-19, profile.getLongExtra(com.vktea.MainActivity.EXTRA_OPEN_PROFILE, 0));

        fragment().openEvent(event("Обсуждение", "", "https://vk.com/topic-7_9"));
        Intent web = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(com.vktea.auth.AuthWebViewActivity.class.getName(), web.getComponent().getClassName());
        assertEquals("https://vk.com/topic-7_9", web.getDataString());
        assertNotEquals(Intent.ACTION_VIEW, web.getAction());
    }

    @Test public void queryObjectOpensPostInsteadOfSystemHandler() {
        fragment().openEvent(event("Ответ", "", "https://vk.com/feed?w=wall-7_42%2Fall"));
        Intent post = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(com.vktea.feed.PostActivity.class.getName(), post.getComponent().getClassName());
        assertEquals(-7, post.getLongExtra("owner_id", 0));
        assertEquals(42, post.getLongExtra("post_id", 0));
    }

    @Test public void targetedReplyOpensPostWithCommentAndPrivateKeyKeepsWebFallback() {
        fragment().openEvent(event("Ответ", "", "https://vk.com/wall-7_42?reply=99"));
        Intent post = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(com.vktea.feed.PostActivity.class.getName(), post.getComponent().getClassName());
        assertEquals(-7, post.getLongExtra("owner_id", 0));
        assertEquals(42, post.getLongExtra("post_id", 0));
        assertEquals(99, post.getLongExtra("target_comment_id", 0));
        fragment().openEvent(event("Ответ", "", "https://vk.com/wall-7_42_private"));
        Intent web = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(com.vktea.auth.AuthWebViewActivity.class.getName(), web.getComponent().getClassName());
        assertEquals("https://vk.com/wall-7_42_private", web.getDataString());
        assertNotEquals(Intent.ACTION_VIEW, web.getAction());
    }

    @Test public void legacyReplyCommentIdIsPassedToPost() {
        fragment().openEvent(new NotificationEvent("reply_comment", 1, "", "", "", "",
                "https://vk.com/wall-7_42", "", 13));
        Intent post = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(13, post.getLongExtra("target_comment_id", 0));
    }

    @Test public void legacyPhotoCommentPassesPhotoIdentityAndCommentId() {
        fragment().openEvent(new NotificationEvent("comment_photo", 1, "", "", "", "",
                "https://vk.com/photo-7_42", "legacy_key", 13));
        Intent photoIntent = shadowOf(host.get()).getNextStartedActivity();
        assertEquals(13, photoIntent.getLongExtra(com.vktea.feed.PhotoDiscussionActivity.EXTRA_TARGET_COMMENT_ID, 0));
        com.vktea.feed.ViewerPhoto photo = photoIntent.getParcelableExtra(com.vktea.feed.PhotoDiscussionActivity.EXTRA_PHOTO);
        assertEquals(-7, photo.ownerId);
        assertEquals(42, photo.id);
        assertEquals("legacy_key", photo.accessKey);
    }
    @Test public void legacyMediaKeyIsForwardedAndNeverBecomesAnUntrustedUrl() {
        fragment().openEvent(new NotificationEvent("comment_photo", 1, "", "", "", "",
                "https://vk.com/photo-7_42", "legacy_key"));
        Intent photoIntent = shadowOf(host.get()).getNextStartedActivity();
        com.vktea.feed.ViewerPhoto photo = photoIntent.getParcelableExtra(com.vktea.feed.PhotoDiscussionActivity.EXTRA_PHOTO);
        assertEquals("legacy_key", photo.accessKey);

        fragment().openEvent(new NotificationEvent("like_video", 1, "", "", "", "",
                "https://vk.com/video-7_42", "video_key"));
        Intent video = shadowOf(host.get()).getNextStartedActivity();
        assertEquals("video_key", video.getStringExtra("access_key"));

        fragment().openEvent(new NotificationEvent("comment_photo", 1, "", "", "", "",
                "https://vk.com/photo-7_42", "bad&key"));
        photoIntent = shadowOf(host.get()).getNextStartedActivity();
        photo = photoIntent.getParcelableExtra(com.vktea.feed.PhotoDiscussionActivity.EXTRA_PHOTO);
        assertEquals("", photo.accessKey);
    }

    private TestFragment fragment() { return (TestFragment) host.get().getSupportFragmentManager().findFragmentById(R.id.content); }
    private View view(int id) { return fragment().requireView().findViewById(id); }
    private RecyclerView list() { return (RecyclerView) view(R.id.notifications_list); }
    private String text(int id) { return ((TextView) view(id)).getText().toString(); }
    private void settle() { shadowOf(Looper.getMainLooper()).idle(); }
    private static NotificationEvent event(String text, String parent, String url) {
        return new NotificationEvent("comment_post", 1, "Автор", "", text, parent, url);
    }
    private static EventPage page(String text, String cursor) {
        return new EventPage(Collections.singletonList(event(text, "", "")), cursor, 0);
    }
    public static class Host extends AppCompatActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_VKTea); super.onCreate(state);
            FrameLayout content = new FrameLayout(this); content.setId(R.id.content); setContentView(content);
        }
    }
    public static class TestFragment extends NotificationsFragment {
        @Override protected ViewModelProvider.Factory createModelFactory() {
            return new ViewModelProvider.Factory() {
                @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
                    return type.cast(new NotificationsViewModel(repository));
                }
            };
        }
    }
    static final class FakeRepository implements NotificationsRepository {
        final List<Pending> requests = new ArrayList<>();
        final List<Callback<Boolean>> marks = new ArrayList<>();
        @Override public Request load(String cursor, Callback<EventPage> callback) {
            Pending pending = new Pending(cursor, callback); requests.add(pending); return pending;
        }
        @Override public Request markViewed(long session, Callback<Boolean> callback) { marks.add(callback); return () -> { }; }
        @Override public void close() { }
    }
    static final class Pending implements NotificationsRepository.Request {
        final String cursor; final NotificationsRepository.Callback<EventPage> callback;
        Pending(String cursor, NotificationsRepository.Callback<EventPage> callback) { this.cursor = cursor; this.callback = callback; }
        void success(EventPage page) { callback.success(page); }
        void error(NotificationsError.Kind kind) { callback.error(new NotificationsError(kind)); }
        @Override public void cancel() { }
    }
}
