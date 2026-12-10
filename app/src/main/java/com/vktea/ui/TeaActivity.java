package com.vktea.ui;

import android.content.Context;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import com.vktea.R;

/** Applies a saved palette before the activity inflates its content. */
public class TeaActivity extends AppCompatActivity {
    private long paletteRevision;
    private boolean refreshing;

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
        CoffeePalette palette = AppearanceSettings.isStyleB(this) ? null : AppearanceSettings.getPalette(this);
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
        if (!refreshing && paletteRevision != AppearanceSettings.paletteRevision(this)) {
            refreshing = true;
            recreate();
        }
    }
}
