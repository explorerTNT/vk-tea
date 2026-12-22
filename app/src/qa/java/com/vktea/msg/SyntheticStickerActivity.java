package com.vktea.msg;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.vktea.R;
import com.vktea.auth.Session;
import com.vktea.ui.TeaActivity;
import com.vktea.ui.TeaColors;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Offline-only preview of the real inline sticker panel with local synthetic icons. */
public final class SyntheticStickerActivity extends TeaActivity implements StickerPanelFragment.Listener {
    private static final int PANEL_ID = 0x7f0f3312;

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
        if (state == null) Session.save(this, "synthetic-only", "1");
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setFitsSystemWindows(true);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(TeaColors.get(this, R.color.page_background));
        TextView title = new TextView(this);
        title.setText("Стикеры · QA");
        title.setTextSize(20);
        title.setTextColor(TeaColors.get(this, R.color.almost_black));
        title.setPadding(dp(16), dp(12), dp(16), dp(12));
        root.addView(title);
        FrameLayout panel = new FrameLayout(this);
        panel.setId(PANEL_ID);
        root.addView(panel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        if (state == null) {
            PreviewPanel fragment = new PreviewPanel();
            Bundle args = new Bundle(); args.putLong("peer", 42); fragment.setArguments(args);
            fragment.setShowsDialog(false);
            getSupportFragmentManager().beginTransaction().add(PANEL_ID, fragment).commitNow();
        }
    }

    @Override public boolean canSendSticker() { return false; }
    @Override public void onStickerSent() { throw new AssertionError("Synthetic QA must not send stickers"); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    public static final class PreviewPanel extends StickerPanelFragment {
        @NonNull @Override ViewModelProvider.Factory stickerModelFactory() {
            return new ViewModelProvider.Factory() {
                @NonNull @Override public <T extends ViewModel> T create(@NonNull Class<T> type) {
                    return type.cast(new StickerPanelViewModel((android.app.Application) requireContext().getApplicationContext(),
                            new SyntheticRepository(requireContext())));
                }
            };
        }
    }

    private static final class SyntheticRepository implements StickerRepository {
        private final Handler main = new Handler(Looper.getMainLooper());
        private final List<StickerPack> packs = new ArrayList<>();
        SyntheticRepository(Context context) {
            add(context, 1, "Лисы", R.drawable.qa_sticker_cat);
            add(context, 2, "Космос", R.drawable.qa_sticker_space);
            add(context, 3, "Кофе", R.drawable.qa_sticker_coffee);
            packs.add(new StickerPack(4, "Без иконки", Collections.singletonList(new StickerItem(4, ""))));
        }
        private void add(Context context, long id, String name, int icon) {
            android.graphics.drawable.Drawable drawable = androidx.core.content.ContextCompat.getDrawable(context, icon);
            if (drawable == null) throw new IllegalStateException("Synthetic sticker icon is missing");
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888);
            java.io.File file = new java.io.File(context.getCacheDir(), "synthetic-sticker-icon-" + id + ".png");
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(file)) {
                drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
                drawable.draw(new android.graphics.Canvas(bitmap));
                if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output))
                    throw new java.io.IOException("Could not encode synthetic icon");
            } catch (java.io.IOException error) {
                throw new IllegalStateException("Could not prepare synthetic icon", error);
            } finally { bitmap.recycle(); }
            String local = android.net.Uri.fromFile(file).toString();
            packs.add(new StickerPack(id, name, Collections.singletonList(new StickerItem(id, local)), local));
        }
        @Override public Request load(Callback<List<StickerPack>> callback) {
            final boolean[] cancelled = {false};
            main.post(() -> { if (!cancelled[0]) callback.success(packs); });
            return () -> cancelled[0] = true;
        }
        @Override public Request send(long peerId, long stickerId, int randomId, Callback<Long> callback) {
            throw new AssertionError("Synthetic QA must not send stickers");
        }
        @Override public void close() { }
    }
}
