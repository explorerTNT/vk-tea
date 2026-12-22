package com.vktea.ui;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.vktea.audio.catalog.VkAudioPage;
import com.vktea.audio.catalog.VkAudioPlaylist;
import com.vktea.audio.catalog.VkAudioPlaylistPage;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;
import com.vktea.audio.catalog.VkAudioViewModel;
import com.vktea.auth.Session;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Offline-only view of the real music fragment using a synthetic repository. */
public final class SyntheticMusicActivity extends TeaActivity {
    private static final int CONTAINER = 0x7f0f3311;
    private StyleBMiniPlayerPreview mini;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(new ContextWrapper(base) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences real = super.getSharedPreferences(name, mode);
                if (!"appearance".equals(name)) return real;
                return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                        new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                            if ("getBoolean".equals(method.getName()) && args != null && "style_b".equals(args[0])) return true;
                            try { return method.invoke(real, args); }
                            catch (InvocationTargetException failure) { throw failure.getCause(); }
                        });
            }
        });
    }

    @Override protected void onCreate(Bundle state) {
        if (state == null) {
            getSharedPreferences("audio_queue", MODE_PRIVATE).edit().clear().commit();
            Session.save(this, "synthetic-only", "1");
        }
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setFitsSystemWindows(true);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = new LinearLayout(this);
        TextView title = new TextView(this); title.setText("Музыка · QA"); title.setTextSize(20);
        title.setTextColor(TeaColors.get(this, com.vktea.R.color.almost_black));
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button search = new Button(this); search.setText("Поиск");
        header.addView(search); root.addView(header);
        FrameLayout container = new FrameLayout(this); container.setId(CONTAINER);
        root.addView(container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        mini = new StyleBMiniPlayerPreview(this);
        root.addView(mini.view(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        StyleBBottomBar bar = new StyleBBottomBar(this, ignored -> { });
        bar.setSelectedSection(com.vktea.R.id.menu_audios);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        if (state == null) getSupportFragmentManager().beginTransaction().replace(CONTAINER, new SyntheticFragment()).commitNow();
        search.setOnClickListener(v -> {
            androidx.fragment.app.Fragment fragment = getSupportFragmentManager().findFragmentById(CONTAINER);
            if (fragment instanceof AudioFragment) ((AudioFragment) fragment).showAudioSearch();
        });
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    @Override protected void onDestroy() { if (mini != null) mini.release(); super.onDestroy(); }

    public static final class SyntheticFragment extends AudioFragment {
        @Override protected ViewModelProvider.Factory createCatalogFactory() {
            return new ViewModelProvider.Factory() {
                @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
                    return type.cast(new VkAudioViewModel(new SyntheticRepository()));
                }
            };
        }
    }

    private static final class SyntheticRepository implements VkAudioRepository {
        private final Handler main = new Handler(Looper.getMainLooper());
        private final List<VkAudioTrack> tracks = new ArrayList<>();
        private static final class Pending implements Request {
            boolean cancelled;
            @Override public void cancel() { cancelled = true; }
            @Override public boolean isCanceled() { return cancelled; }
        }
        SyntheticRepository() {
            tracks.add(new VkAudioTrack(1, 42, "Luna Hayes", "Golden Hour", 258, "", "", true));
            tracks.add(new VkAudioTrack(2, 42, "Артём Летов", "Вершины", 236, "", "", true));
            tracks.add(new VkAudioTrack(3, 42, "Майя Ривер", "Тишина в пути", 247, "", "", true));
            tracks.add(new VkAudioTrack(4, 42, "Кирилл Норд", "Ритм дождя", 229, "", "", true));
            tracks.add(new VkAudioTrack(5, 42, "Luna Hayes", "Свет в окне", 217, "", "", true));
        }
        private Request page(String query, Callback<VkAudioPage> callback) {
            Pending request = new Pending();
            main.post(() -> {
                if (request.cancelled) return;
                List<VkAudioTrack> result = new ArrayList<>();
                String needle = query.toLowerCase(Locale.ROOT);
                for (VkAudioTrack track : tracks)
                    if ((track.title + " " + track.artist).toLowerCase(Locale.ROOT).contains(needle)) result.add(track);
                callback.onSuccess(new VkAudioPage(result.size(), result, result.size()));
            });
            return request;
        }
        @Override public Request getMyAudio(int offset, int count, Callback<VkAudioPage> callback) { return page("", callback); }
        @Override public Request search(String query, int offset, int count, Callback<VkAudioPage> callback) { return page(query, callback); }
        @Override public Request getPersonalRecommendations(Callback<VkAudioPage> callback) { return page("", callback); }
        @Override public Request getPlaylistAudio(VkAudioPlaylist playlist, int offset, int count, Callback<VkAudioPage> callback) {
            return page("", callback);
        }
        @Override public Request getPlaylistsPage(int offset, int count, Callback<VkAudioPlaylistPage> callback) {
            Pending request = new Pending();
            main.post(() -> {
                if (!request.cancelled) callback.onSuccess(new VkAudioPlaylistPage(1, 1,
                        Collections.singletonList(new VkAudioPlaylist(42, 1, "Закат в городе", "",
                                "Подборка для проверки интерфейса", false, false))));
            });
            return request;
        }
        @Override public Request getById(List<String> ids, Callback<List<VkAudioTrack>> callback) {
            throw new UnsupportedOperationException("No network in synthetic preview");
        }
        @Override public void close() { }
    }
}
