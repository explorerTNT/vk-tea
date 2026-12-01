package com.vktea.ui.icon;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.vktea.R;

/** Adds an accessible, previewable launcher-icon choice to the settings screen. */
public final class IconSettingsBinder {
    interface Store { String selected(); boolean select(String id); }
    private static final String[] IDS = {IconManager.DEFAULT, IconManager.TEA, IconManager.NIGHT, IconManager.MINT};
    private static final int[] LABELS = {R.string.launcher_icon_default, R.string.launcher_icon_tea,
            R.string.launcher_icon_night, R.string.launcher_icon_mint};
    private static final int[] ICONS = {R.mipmap.ic_launcher, R.mipmap.tea_icon_sunset,
            R.mipmap.tea_icon_midnight, R.mipmap.tea_icon_matcha};
    private static final int[] BUTTONS = {R.id.launcher_icon_option_default, R.id.launcher_icon_option_tea,
            R.id.launcher_icon_option_night, R.id.launcher_icon_option_mint};

    private IconSettingsBinder() { }

    public static void bind(TextView row) {
        IconManager manager = new IconManager(row.getContext().getApplicationContext());
        Store store = new Store() {
            @Override public String selected() { return manager.selected(); }
            @Override public boolean select(String id) { return manager.select(id); }
        };
        updateSummary(row, store);
        row.setOnClickListener(v -> show(row.getContext(), store, () -> updateSummary(row, store)));
    }

    private static void updateSummary(TextView row, Store store) {
        int index = indexOf(store.selected());
        row.setText(row.getContext().getString(R.string.launcher_icon_settings_summary,
                row.getContext().getString(LABELS[index])));
    }

    static AlertDialog show(Context context, Store store, Runnable onApplied) {
        RadioGroup group = new RadioGroup(context);
        group.setId(R.id.launcher_icon_options);
        group.setOrientation(RadioGroup.VERTICAL);
        int horizontal = dp(context, 20);
        group.setPadding(horizontal, dp(context, 4), horizontal, dp(context, 4));
        for (int i = 0; i < IDS.length; i++) {
            RadioButton button = new RadioButton(context);
            button.setId(BUTTONS[i]);
            button.setText(LABELS[i]);
            button.setTextSize(16);
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setMinHeight(dp(context, 64));
            Drawable preview = androidx.core.content.ContextCompat.getDrawable(context, ICONS[i]);
            if (preview != null) {
                preview = preview.mutate();
                preview.setBounds(0, 0, dp(context, 48), dp(context, 48));
                button.setCompoundDrawablesRelative(null, null, preview, null);
                button.setCompoundDrawablePadding(dp(context, 12));
            }
            group.addView(button, new RadioGroup.LayoutParams(-1, -2));
        }
        group.check(BUTTONS[indexOf(store.selected())]);
        ScrollView scroll = new ScrollView(context); scroll.addView(group);
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.launcher_icon_settings_title).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.launcher_icon_apply, (ignored, which) -> {
                    int selected = group.getCheckedRadioButtonId();
                    for (int i = 0; i < BUTTONS.length; i++) if (BUTTONS[i] == selected) {
                        boolean applied = store.select(IDS[i]);
                        // The OS may have partially applied a failed change; always reflect actual state.
                        if (onApplied != null) onApplied.run();
                        Toast.makeText(context, applied ? R.string.launcher_icon_launcher_delay
                                : R.string.launcher_icon_error, Toast.LENGTH_LONG).show();
                        return;
                    }
                }).create();
        dialog.show();
        return dialog;
    }

    private static int indexOf(String value) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(value)) return i;
        return 0;
    }
    private static int dp(Context context, int value) { return (int) (context.getResources().getDisplayMetrics().density * value + .5f); }
}
