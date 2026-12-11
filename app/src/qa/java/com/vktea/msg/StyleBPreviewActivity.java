package com.vktea.msg;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.vktea.R;
import com.vktea.ui.AppearanceSettings;
import com.vktea.ui.StyleBMiniPlayerPreview;
import com.vktea.ui.StyleBBottomBar;
import com.vktea.ui.TeaActivity;
import com.vktea.ui.TeaColors;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

/** Offline QA preview of real B components; never connects to VK or opens account data. */
public final class StyleBPreviewActivity extends TeaActivity {
    private StyleBMiniPlayerPreview mini;

    @Override protected void attachBaseContext(Context base) {
        // Override only this context's read; no SharedPreferences are written, even on crash.
        super.attachBaseContext(new ContextWrapper(base) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences real = super.getSharedPreferences(name, mode);
                if (!"appearance".equals(name)) return real;
                return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                        new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                            if ("getBoolean".equals(method.getName()) && args != null
                                    && "style_b".equals(args[0])) return true;
                            try { return method.invoke(real, args); }
                            catch (InvocationTargetException failure) { throw failure.getCause(); }
                        });
            }
        });
    }

    @Override protected void onCreate(Bundle state) {
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        super.onCreate(state);
        if (!AppearanceSettings.isStyleB(this)) throw new IllegalStateException("Style B context was lost");
        String preview = getIntent().getStringExtra("preview");
        if ("player".equals(preview)) showPlayer();
        else if ("video".equals(preview)) showVideo();
        else showDialogs();
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void showDialogs() {
        releaseMini();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(TeaColors.get(this, R.color.page_background));
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(8), dp(12), dp(8));
        TextView title = new TextView(this);
        title.setText("Сообщения · QA");
        title.setTextColor(TeaColors.get(this, R.color.almost_black));
        title.setTextSize(20);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button player = new Button(this);
        player.setText("Плеер");
        player.setOnClickListener(v -> showPlayer());
        header.addView(player);
        page.addView(header);

        RecyclerView list = new RecyclerView(this);
        if (!AppearanceSettings.isStyleB(list.getContext()))
            throw new IllegalStateException("Style B not visible to adapter context");
        list.setLayoutManager(new LinearLayoutManager(this));
        DialogsAdapter adapter = new DialogsAdapter(new MessageAvatars.Images() {
            @Override public void clear(ImageView target) { target.setImageDrawable(null); }
            @Override public void load(ImageView target, String url, int placeholder) {
                throw new AssertionError("QA must not load avatar URLs");
            }
        }) {
            @Override public void onBindViewHolder(DialogViewHolder holder, int position) {
                super.onBindViewHolder(holder, position);
                // The normal adapter opens a real chat; QA must remain offline.
                holder.itemView.setOnClickListener(v -> {});
                holder.itemView.setOnLongClickListener(null);
            }
        };
        long now = System.currentTimeMillis() / 1000;
        adapter.add(new Dialog(41, "Алина Соколова", "", "Привет! Как прошёл день?", now - 60, true, 2));
        adapter.add(new Dialog(42, "Дмитрий Волков", "", "Отправил тебе фотографии", now - 3600, false));
        adapter.add(new Dialog(43, "София Романова", "", "Спасибо, до встречи!", now - 7200, false));
        adapter.add(new Dialog(44, "Александр Морозов", "", "Давай обсудим завтра", now - 86400, true, 1));
        list.setAdapter(adapter);
        page.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        mini = new StyleBMiniPlayerPreview(this);
        mini.view().findViewById(R.id.audio_mini_open).setOnClickListener(v -> showPlayer());
        page.addView(mini.view(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        StyleBBottomBar bar = new StyleBBottomBar(this, ignored -> { });
        bar.setSelectedSection(R.id.menu_messages);
        page.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(page);
    }

    private void showPlayer() {
        releaseMini();
        View player = getLayoutInflater().inflate(R.layout.activity_audio_player_b, null, false);
        ((TextView) player.findViewById(R.id.audio_player_title)).setText("Golden Hour");
        ((TextView) player.findViewById(R.id.audio_player_artist)).setText("Luna Hayes");
        ((TextView) player.findViewById(R.id.audio_player_elapsed)).setText("1:42");
        ((TextView) player.findViewById(R.id.audio_player_duration)).setText("4:18");
        ((SeekBar) player.findViewById(R.id.audio_player_seek)).setProgress(400);
        player.findViewById(R.id.audio_player_b_art_frame).setClipToOutline(true);
        player.findViewById(R.id.audio_player_collapse).setOnClickListener(v -> showDialogs());
        player.findViewById(R.id.audio_player_queue).setOnClickListener(v ->
                ((TextView) v).setText("Очередь · QA"));
        // XML-only preview: the production Activity and MediaSession are deliberately not started.
        setContentView(player);
    }

    private void showVideo() {
        releaseMini();
        View page = getLayoutInflater().inflate(R.layout.activity_video_player_style_b, null, false);
        ((TextView) page.findViewById(R.id.video_b_title)).setText("Утро в горах. Поход, день 2");
        TextView meta = page.findViewById(R.id.video_b_meta);
        meta.setText("12,4K просмотров · 3 дня назад"); meta.setVisibility(View.VISIBLE);
        TextView description = page.findViewById(R.id.video_b_description);
        description.setText("Продолжаем наш поход. Делимся маршрутом и впечатлениями.");
        description.setVisibility(View.VISIBLE);
        // Layout preview only: no video source, account or network is used.
        setContentView(page);
    }

    private void releaseMini() {
        if (mini != null) { mini.release(); mini = null; }
    }

    @Override protected void onDestroy() {
        releaseMini();
        super.onDestroy();
    }
}
