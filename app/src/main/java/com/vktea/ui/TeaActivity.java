package com.vktea.ui;

import android.content.Context;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import com.vktea.R;

/** Applies a saved palette before the activity inflates its content. */
public class TeaActivity extends AppCompatActivity {
    private long paletteRevision;
    private boolean refreshing;
    private boolean mediaViewerStarted;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener appearanceListener =
            (preferences, key) -> {
                if (AppearanceSettings.isRevisionKey(key)) getWindow().getDecorView().post(this::refreshIfNeeded);
            };
    private final android.view.ViewTreeObserver.OnGlobalFocusChangeListener focusListener =
            (oldFocus, newFocus) -> {
                if (!(newFocus instanceof android.widget.EditText)) refreshIfNeeded();
            };

    @Override protected void attachBaseContext(Context base) {
        boolean viewer = this instanceof com.vktea.feed.PhotoViewerActivity
                || this instanceof com.vktea.feed.VideoPlayerActivity;
        super.attachBaseContext(viewer ? base : AppearanceSettings.wrapBaseContext(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        boolean viewer = this instanceof com.vktea.feed.PhotoViewerActivity
                || this instanceof com.vktea.feed.VideoPlayerActivity;
        if (!viewer && !AppearanceSettings.applyPalette(this)) {
            AppearanceSettings.recoverFailedPalette(this);
            android.widget.Toast.makeText(this, R.string.theme_catalog_apply_failed, android.widget.Toast.LENGTH_LONG).show();
            // The subclass continues onCreate after this method returns. Give it a complete,
            // safe theme now and recreate later with the restored resource context.
            getTheme().applyStyle(R.style.TeaPaletteDefault, true);
            boolean night = (getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            if (night) getTheme().applyStyle(R.style.TeaPaletteNight, true);
            refreshing = true;
            getWindow().getDecorView().post(() -> {
                if (!isFinishing() && !isDestroyed() && !isChangingConfigurations()) recreate();
            });
        }
        paletteRevision = AppearanceSettings.paletteRevision(this);
        CoffeePalette palette = AppearanceSettings.isStyleB(this) || AppearanceSettings.hasCoverPalette(this)
                ? null : AppearanceSettings.getPalette(this);
        // A translucent sheet must preserve the window beneath it. For ordinary screens,
        // the window was created before the palette overlay was applied, so update it
        // explicitly even when only DayNight (rather than a custom palette) is selected.
        android.util.TypedValue translucent = new android.util.TypedValue();
        boolean isTranslucent = getTheme().resolveAttribute(android.R.attr.windowIsTranslucent, translucent, true)
                && translucent.data != 0;
        if (!viewer && !isTranslucent) {
            getWindow().setStatusBarColor(palette == null
                    ? TeaColors.get(this, R.color.brand_bar) : palette.colors.get("statusbar"));
        }
    }

    @Override protected void onStart() {
        super.onStart();
        // Recreating an active fullscreen viewer can interrupt playback or gestures.
        if (isMediaViewer()) {
            mediaViewerStarted = true;
            AppearanceSettings.enterMediaViewer();
            return;
        }
        AppearanceSettings.appearancePreferences(this).registerOnSharedPreferenceChangeListener(appearanceListener);
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener(focusListener);
        refreshIfNeeded();
    }

    @Override protected void onStop() {
        if (isMediaViewer()) {
            if (mediaViewerStarted) { mediaViewerStarted = false; AppearanceSettings.leaveMediaViewer(this); }
            super.onStop();
            return;
        }
        AppearanceSettings.appearancePreferences(this).unregisterOnSharedPreferenceChangeListener(appearanceListener);
        android.view.ViewTreeObserver observer = getWindow().getDecorView().getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnGlobalFocusChangeListener(focusListener);
        super.onStop();
    }

    private boolean isMediaViewer() {
        return this instanceof com.vktea.feed.PhotoViewerActivity
                || this instanceof com.vktea.feed.VideoPlayerActivity;
    }

    private void refreshIfNeeded() {
        if (refreshing || isFinishing() || isDestroyed()
                || paletteRevision == AppearanceSettings.paletteRevision(this)) return;
        // Never interrupt a text draft just because the next track started.
        if (getCurrentFocus() instanceof android.widget.EditText) return;
        refreshing = true;
        recreate();
    }
}
