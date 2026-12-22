package com.vktea.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.vktea.MainActivity;
import com.vktea.R;
import com.vktea.api.VKApi;
import com.vktea.audio.AudioPlaybackService;
import com.vktea.audio.ArtistSearchRequest;
import com.vktea.audio.SimilarTracksRequest;
import androidx.media3.common.MediaItem;
import com.vktea.audio.catalog.VkAudioError;
import com.vktea.audio.catalog.VkAudioPage;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.audio.catalog.VkAudioViewModel;
import com.vktea.auth.AuthActivity;
import com.vktea.auth.Session;
import com.vktea.menu.MenuEntry;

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
import org.robolectric.shadows.ShadowDialog;

import java.util.List;

/** Regression checks for navigation and rotation without VK authentication or media files. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = {AudioNavigationTest.ShadowVKApi.class,
        AudioNavigationTest.ShadowAudioCatalogFactory.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class AudioNavigationTest {
    private static final String OPEN_AUDIO = "com.vktea.action.OPEN_AUDIO";

    private ActivityController<MainActivity> activityController;

    @Before
    public void authorizeSyntheticSession() {
        ShadowVKApi.calls = 0;
        OfflineCatalogRepository.searchCalls = 0;
        OfflineCatalogRepository.lastQuery = null;
        OfflineCatalogRepository.deferSearch = false;
        OfflineCatalogRepository.libraryCalls = 0;
        OfflineCatalogRepository.deferredCallback = null;
        OfflineCatalogRepository.deferredRequest = null;
        OfflineCatalogRepository.similarCalls = 0;
        OfflineCatalogRepository.lastTarget = null;
        OfflineCatalogRepository.deferSimilar = false;
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().commit();
        Session.save(context, "synthetic-navigation-test-token", "1");
        // These tests exercise UI lifecycle rather than Android service binding.
        // Robolectric's default successful bind has no component or session binder.
        shadowOf(RuntimeEnvironment.getApplication()).declareComponentUnbindable(
                new ComponentName(context, AudioPlaybackService.class));
    }

    @After
    public void destroyActivity() {
        if (activityController != null) {
            activityController.close();
        }
        RuntimeEnvironment.getApplication().getSharedPreferences("session", Context.MODE_PRIVATE)
                .edit().clear().commit();
    }

    @Test
    public void selectedAudioSectionSurvivesActivityRecreation() {
        launch(null);
        select(R.id.menu_audios, R.drawable.ic_menu_music, R.string.section_audios);
        assertTrue(currentFragment() instanceof AudioFragment);

        activityController.recreate();
        executeNavigation();

        assertTrue(currentFragment() instanceof AudioFragment);
        assertEquals(activity().getString(R.string.audio_list_my_audio),
                toolbarTitle());
    }

    @Test
    public void consumedNotificationActionDoesNotOverrideLaterSectionOnRecreation() {
        launch(OPEN_AUDIO);
        assertTrue(currentFragment() instanceof AudioFragment);
        assertNull(activity().getIntent().getAction());
        select(R.id.menu_settings, R.drawable.ic_menu_settings, R.string.section_settings);

        activityController.recreate();
        executeNavigation();

        assertTrue(currentFragment() instanceof SettingsFragment);
        assertEquals(activity().getString(R.string.section_settings),
                toolbarTitle());
    }

    @Test
    public void notificationDeliveredToExistingActivityOpensAudioAndIsConsumed() {
        launch(null);
        Intent notification = new Intent(activity(), MainActivity.class).setAction(OPEN_AUDIO);

        activityController.newIntent(notification);
        executeNavigation();

        assertTrue(currentFragment() instanceof AudioFragment);
        assertNull(activity().getIntent().getAction());

        select(R.id.menu_settings, R.drawable.ic_menu_settings, R.string.section_settings);
        activityController.recreate();
        executeNavigation();
        assertTrue(currentFragment() instanceof SettingsFragment);
    }

    @Test public void artistSearchIsOneTimeAndSurvivesRotationWithoutAnotherRequest() {
        launch(null);
        Intent intent = ArtistSearchRequest.create(activity(), " Synthetic Artist ", Session.generation());
        assertNotNull(intent);
        Intent replay = new Intent(intent);
        assertFalse(intent.toString().contains("Synthetic Artist"));
        activityController.newIntent(intent);
        executeNavigation();
        assertTrue(currentFragment() instanceof AudioFragment);
        assertEquals(1, OfflineCatalogRepository.searchCalls);
        assertEquals("Synthetic Artist", OfflineCatalogRepository.lastQuery);
        Bundle saved = new Bundle();
        currentFragment().onSaveInstanceState(saved);
        assertFalse(saved.containsKey("audio_search_query"));
        activityController.recreate();
        executeNavigation();
        assertTrue(currentFragment() instanceof AudioFragment);
        assertEquals(1, OfflineCatalogRepository.searchCalls);
        activityController.newIntent(replay);
        executeNavigation();
        assertEquals(1, OfflineCatalogRepository.searchCalls);
    }

    @Test public void styleBArtistAndSimilarHandoffsKeepTheirOneTimeBehavior() {
        android.content.SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("appearance", Context.MODE_PRIVATE);
        boolean existed = prefs.contains("style_b"), previous = prefs.getBoolean("style_b", false);
        prefs.edit().putBoolean("style_b", true).commit();
        try {
            launch(null);
            Intent artist = ArtistSearchRequest.create(activity(), "Synthetic Artist", Session.generation());
            Intent replay = new Intent(artist);
            activityController.newIntent(artist);
            shadowOf(android.os.Looper.getMainLooper()).idle();
            executeNavigation();
            assertTrue(currentFragment() instanceof AudioFragment);
            assertEquals(1, OfflineCatalogRepository.searchCalls);
            assertEquals("Synthetic Artist", OfflineCatalogRepository.lastQuery);
            activityController.newIntent(replay);
            shadowOf(android.os.Looper.getMainLooper()).idle();
            executeNavigation();
            assertEquals(1, OfflineCatalogRepository.searchCalls);

            Intent similar = SimilarTracksRequest.create(activity(),
                    new MediaItem.Builder().setMediaId("vk-audio:-42_9").build(), Session.generation());
            activityController.newIntent(similar);
            shadowOf(android.os.Looper.getMainLooper()).idle();
            executeNavigation();
            assertTrue(currentFragment() instanceof AudioFragment);
            assertEquals(1, OfflineCatalogRepository.similarCalls);
            assertEquals("-42_9", OfflineCatalogRepository.lastTarget);
        } finally {
            android.content.SharedPreferences.Editor restore = prefs.edit();
            if (existed) restore.putBoolean("style_b", previous); else restore.remove("style_b");
            restore.commit();
        }
    }

    @Test public void styleBBottomShortcutAlwaysOpensMusicAndVideosRemainAccessible() {
        android.content.SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("appearance", Context.MODE_PRIVATE);
        boolean existed = prefs.contains("style_b"), previous = prefs.getBoolean("style_b", false);
        prefs.edit().putBoolean("style_b", true).commit();
        try {
            launch(null);
            View music = activity().findViewById(R.id.style_b_nav_media);
            assertNotNull(music);
            assertEquals(activity().getString(R.string.style_b_nav_music), music.getContentDescription());
            assertTrue(music.performClick());
            shadowOf(android.os.Looper.getMainLooper()).idle();
            executeNavigation();
            assertTrue(currentFragment() instanceof AudioFragment);
            assertTrue(music.isSelected());

            select(R.id.menu_videos, R.drawable.ic_menu_videos, R.string.section_videos);
            shadowOf(android.os.Looper.getMainLooper()).idle();
            executeNavigation();
            assertTrue(currentFragment() instanceof com.vktea.videos.VideosFragment);
            assertEquals(activity().getString(R.string.style_b_nav_music), music.getContentDescription());
            assertFalse(music.isSelected());
            assertTrue(music.performClick());
            shadowOf(android.os.Looper.getMainLooper()).idle();
            executeNavigation();
            assertTrue(currentFragment() instanceof AudioFragment);
            assertTrue(music.isSelected());
        } finally {
            android.content.SharedPreferences.Editor restore = prefs.edit();
            if (existed) restore.putBoolean("style_b", previous); else restore.remove("style_b");
            restore.commit();
        }
    }

    @Test public void similarHandoffIsOneTimePrivateAndSurvivesRotation() {
        launch(null);
        Intent intent = SimilarTracksRequest.create(activity(),
                new MediaItem.Builder().setMediaId("vk-audio:-42_9").build(), Session.generation());
        assertNotNull(intent);
        Intent replay = new Intent(intent);
        assertFalse(intent.getExtras().toString().contains("-42_9"));
        activityController.newIntent(intent);
        executeNavigation();
        assertTrue(currentFragment() instanceof AudioFragment);
        assertEquals(1, OfflineCatalogRepository.similarCalls);
        assertEquals("-42_9", OfflineCatalogRepository.lastTarget);
        assertEquals(0, OfflineCatalogRepository.libraryCalls);
        Bundle saved = new Bundle();
        currentFragment().onSaveInstanceState(saved);
        assertFalse(saved.toString().contains("-42_9"));
        activityController.recreate();
        executeNavigation();
        assertEquals(1, OfflineCatalogRepository.similarCalls);
        activityController.newIntent(replay);
        executeNavigation();
        assertEquals(1, OfflineCatalogRepository.similarCalls);
    }

    @Test public void staleSimilarHandoffAndLateResultNeverUseNewAccount() {
        OfflineCatalogRepository.deferSimilar = true;
        launch(null);
        Intent intent = SimilarTracksRequest.create(activity(),
                new MediaItem.Builder().setMediaId("vk-audio:41_9").build(), Session.generation());
        activityController.newIntent(intent);
        executeNavigation();
        AudioFragment fragment = (AudioFragment) currentFragment();
        VkAudioViewModel model = new ViewModelProvider(fragment).get(VkAudioViewModel.class);
        assertTrue(model.isRecommendations());
        int libraryCalls = OfflineCatalogRepository.libraryCalls;
        Session.save(activity(), "synthetic-new-token", "2");
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(OfflineCatalogRepository.deferredRequest.isCanceled());
        assertFalse(model.isRecommendations());
        assertTrue(model.getCurrentState().items.isEmpty());
        OfflineCatalogRepository.deferredCallback.onSuccess(new VkAudioPage(1,
                java.util.Collections.singletonList(new VkAudioTrack(1, 1, "Old", "Old", 1, "", "", true)), 1));
        assertTrue(model.getCurrentState().items.isEmpty());
        assertEquals(libraryCalls, OfflineCatalogRepository.libraryCalls);
        assertEquals(1, OfflineCatalogRepository.similarCalls);
    }

    @Test public void forgedAndPreSessionChangeSimilarTicketsAreRejected() {
        launch(null);
        Intent forged = new Intent(activity(), MainActivity.class)
                .setAction("com.vktea.action.SIMILAR_TRACKS")
                .putExtra("com.vktea.extra.SIMILAR_TICKET", "forged");
        activityController.newIntent(forged);
        executeNavigation();
        assertEquals(0, OfflineCatalogRepository.similarCalls);
        Intent stale = SimilarTracksRequest.create(activity(),
                new MediaItem.Builder().setMediaId("vk-audio:41_9").build(), Session.generation());
        Session.save(activity(), "synthetic-next-token", "2");
        activityController.newIntent(stale);
        executeNavigation();
        assertEquals(0, OfflineCatalogRepository.similarCalls);
    }

    @Test public void artistSearchColdStartConsumesTicketOnce() {
        Intent intent = ArtistSearchRequest.create(RuntimeEnvironment.getApplication(),
                "Synthetic Artist", Session.generation());
        assertNotNull(intent);
        activityController = Robolectric.buildActivity(MainActivity.class, intent).setup();
        executeNavigation();
        assertTrue(currentFragment() instanceof AudioFragment);
        assertEquals(1, OfflineCatalogRepository.searchCalls);
        assertNull(activity().getIntent().getAction());
        activityController.recreate();
        executeNavigation();
        assertEquals(1, OfflineCatalogRepository.searchCalls);
    }

    @Test public void changingSessionCancelsAndClearsArtistSearchWithoutNewRequest() {
        OfflineCatalogRepository.deferSearch = true;
        launch(null);
        Intent intent = ArtistSearchRequest.create(activity(), "Synthetic Artist", Session.generation());
        activityController.newIntent(intent);
        executeNavigation();
        AudioFragment fragment = (AudioFragment) currentFragment();
        VkAudioViewModel model = new ViewModelProvider(fragment).get(VkAudioViewModel.class);
        assertTrue(model.isSearch());
        assertTrue(model.getCurrentState().loading);
        int libraryCalls = OfflineCatalogRepository.libraryCalls;
        Session.save(activity(), "synthetic-new-token", "2");
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse(model.isSearch());
        assertTrue(model.getCurrentState().items.isEmpty());
        assertFalse(model.getCurrentState().loading);
        assertTrue(OfflineCatalogRepository.deferredRequest.isCanceled());
        assertEquals(libraryCalls, OfflineCatalogRepository.libraryCalls);
        OfflineCatalogRepository.deferredCallback.onSuccess(new VkAudioPage(1,
                java.util.Collections.singletonList(new VkAudioTrack(1, 1, "Old", "Old", 1, "", "", true)), 1));
        assertTrue(model.getCurrentState().items.isEmpty());
        assertEquals(1, OfflineCatalogRepository.searchCalls);
        activityController.recreate();
        executeNavigation();
        assertEquals(libraryCalls, OfflineCatalogRepository.libraryCalls);
        assertEquals(1, OfflineCatalogRepository.searchCalls);
    }

    @Test public void editingThenCancellingArtistSearchKeepsSessionProtectionAndPrivateSavedState() {
        OfflineCatalogRepository.deferSearch = true;
        launch(null);
        Intent intent = ArtistSearchRequest.create(activity(), "Synthetic Artist", Session.generation());
        activityController.newIntent(intent);
        executeNavigation();
        AudioFragment fragment = (AudioFragment) currentFragment();
        VkAudioViewModel model = new ViewModelProvider(fragment).get(VkAudioViewModel.class);
        fragment.showAudioSearch();
        EditText input = fragment.requireView().findViewById(R.id.audio_inline_search_input);
        assertNotNull(input);
        input.setText("Edited synthetic text");
        shadowOf(android.os.Looper.getMainLooper()).idle();
        Bundle saved = new Bundle();
        fragment.onSaveInstanceState(saved);
        assertFalse(saved.containsKey("audio_search_query"));
        assertFalse(model.isSearch()); // Editing immediately cancels the previous request.
        int libraryCalls = OfflineCatalogRepository.libraryCalls;
        Session.save(activity(), "synthetic-new-token", "2");
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse(model.isSearch());
        assertTrue(OfflineCatalogRepository.deferredRequest.isCanceled());
        activityController.recreate();
        executeNavigation();
        assertEquals(libraryCalls, OfflineCatalogRepository.libraryCalls);
        assertEquals(1, OfflineCatalogRepository.searchCalls);
    }

    private static EditText findInput(View root) {
        if (root instanceof EditText) return (EditText) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findInput(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test public void forgedOrStaleArtistSearchNeverRequestsVk() {
        launch(null);
        Intent forged = new Intent(activity(), MainActivity.class)
                .setAction("com.vktea.action.SEARCH_ARTIST")
                .putExtra("com.vktea.extra.SEARCH_TICKET", "forged");
        activityController.newIntent(forged);
        executeNavigation();
        assertEquals(0, OfflineCatalogRepository.searchCalls);
        Intent stale = ArtistSearchRequest.create(activity(), "Synthetic Artist", Session.generation());
        assertNotNull(stale);
        Session.save(activity(), "synthetic-another-token", "2");
        activityController.newIntent(stale);
        executeNavigation();
        assertEquals(0, OfflineCatalogRepository.searchCalls);
    }

    @Test public void invalidArtistDoesNotCreateSearchHandoff() {
        launch(null);
        assertNull(ArtistSearchRequest.create(activity(), "  ", Session.generation()));
        assertNull(ArtistSearchRequest.create(activity(), activity().getString(R.string.audio_unknown_artist), Session.generation()));
        char[] chars = new char[257];
        java.util.Arrays.fill(chars, 'a');
        assertNull(ArtistSearchRequest.create(activity(), new String(chars), Session.generation()));
        assertEquals(0, OfflineCatalogRepository.searchCalls);
    }

    @Test
    public void failedSessionDisablesShuffleAndCatalogErrorOffersManualRetry() {
        launch(OPEN_AUDIO);
        View root = currentFragment().getView();
        assertNotNull(root);

        // Catalog transport is injected independently from the playback connection.
        assertFalse(root.findViewById(R.id.audio_list_shuffle).isEnabled());
        assertEquals(View.VISIBLE, root.findViewById(R.id.audio_list_retry).getVisibility());
        assertEquals(activity().getString(R.string.audio_list_error_network),
                ((TextView) root.findViewById(R.id.audio_status)).getText().toString());
    }

    @Test
    public void unauthorizedLaunchRedirectsBeforeProfileOrFeedRequest() {
        RuntimeEnvironment.getApplication().getSharedPreferences("session", Context.MODE_PRIVATE)
                .edit().clear().commit();
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), MainActivity.class)
                .setAction(OPEN_AUDIO);
        activityController = Robolectric.buildActivity(MainActivity.class, intent).create();

        Intent redirect = shadowOf(activity()).getNextStartedActivity();
        assertNotNull(redirect);
        assertNotNull(redirect.getComponent());
        assertEquals(AuthActivity.class.getName(), redirect.getComponent().getClassName());
        assertTrue(activity().isFinishing());
        assertEquals(0, ShadowVKApi.calls);
    }

    private void launch(String action) {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), MainActivity.class);
        intent.setAction(action);
        activityController = Robolectric.buildActivity(MainActivity.class, intent).setup();
        executeNavigation();
        assertTrue("Profile/feed requests must use the offline API shadow", ShadowVKApi.calls > 0);
    }

    private void select(int id, int icon, int title) {
        activity().onMenuClick(new MenuEntry(id, icon, title));
        executeNavigation();
    }

    private void executeNavigation() {
        activity().getSupportFragmentManager().executePendingTransactions();
    }

    private Fragment currentFragment() {
        return activity().getSupportFragmentManager().findFragmentById(R.id.content);
    }

    private MainActivity activity() {
        return activityController.get();
    }

    private String toolbarTitle() {
        return ((TextView) activity().findViewById(R.id.toolbar_title)).getText().toString();
    }

    /** Completes profile/feed loading locally; no transport or image URL is used. */
    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class ShadowVKApi {
        static int calls;

        @Implementation
        protected static void get(Context context, String method, String params,
                                  VKApi.Callback callback) {
            calls++;
            callback.error(new Exception("Synthetic offline navigation test response"));
        }
    }

    /** MainActivity constructs AudioFragment directly, so intercept only its factory seam. */
    @Implements(value = AudioFragment.class, isInAndroidSdk = false)
    public static class ShadowAudioCatalogFactory {
        @Implementation
        protected ViewModelProvider.Factory createCatalogFactory() {
            return new ViewModelProvider.Factory() {
                @Override public <T extends ViewModel> T create(Class<T> type) {
                    return type.cast(new VkAudioViewModel(new OfflineCatalogRepository()));
                }
            };
        }
    }

    static class OfflineCatalogRepository implements VkAudioRepository {
        static int searchCalls;
        static String lastQuery;
        static int libraryCalls;
        static boolean deferSearch;
        static int similarCalls;
        static String lastTarget;
        static boolean deferSimilar;
        static Callback<VkAudioPage> deferredCallback;
        static Request deferredRequest;
        @Override public Request getRecommendations(String target, Callback<VkAudioPage> callback) {
            similarCalls++;
            lastTarget = target;
            if (deferSimilar) {
                deferredCallback = callback;
                deferredRequest = new Request() {
                    private boolean canceled;
                    @Override public void cancel() { canceled = true; }
                    @Override public boolean isCanceled() { return canceled; }
                };
                return deferredRequest;
            }
            callback.onError(new VkAudioError(VkAudioError.Kind.NETWORK));
            return new Request() {
                private boolean canceled;
                @Override public void cancel() { canceled = true; }
                @Override public boolean isCanceled() { return canceled; }
            };
        }
        @Override public Request search(String query, int offset, int count, Callback<VkAudioPage> callback) {
            searchCalls++;
            lastQuery = query;
            if (deferSearch) {
                deferredCallback = callback;
                deferredRequest = new Request() {
                    private boolean canceled;
                    @Override public void cancel() { canceled = true; }
                    @Override public boolean isCanceled() { return canceled; }
                };
                return deferredRequest;
            }
            callback.onError(new VkAudioError(VkAudioError.Kind.NETWORK));
            return new Request() {
                private boolean canceled;
                @Override public void cancel() { canceled = true; }
                @Override public boolean isCanceled() { return canceled; }
            };
        }
        @Override public Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback) {
            libraryCalls++;
            callback.onError(new VkAudioError(VkAudioError.Kind.NETWORK));
            return new Request() {
                private boolean canceled;
                @Override public void cancel() { canceled = true; }
                @Override public boolean isCanceled() { return canceled; }
            };
        }
        @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> callback) {
            throw new AssertionError("Navigation must never request VK play URLs");
        }
        @Override public void close() {}
    }
}
