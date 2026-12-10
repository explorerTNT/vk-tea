package com.vktea.pin;

import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.vktea.R;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Executor;

/** Shared transient PIN controls. Never persist text in Android view state or autofill. */
final class PinUi {
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "vk-tea-pin-ui"); thread.setDaemon(true); return thread;
    });
    interface StoreFactory { PinStore open(Context context); }
    private static volatile StoreFactory factory = PinStore::open;
    static volatile Executor executor = WORKER;
    static PinStore open(Context context) { return factory.open(context); }
    static void setFactoryForTests(StoreFactory value) { factory = value == null ? PinStore::open : value; }
    static void setExecutorForTests(Executor value) { executor = value == null ? WORKER : value; }
    private PinUi() { }
    // A damaged appearance preference must never stop the user from unlocking.
    static boolean isStyleB(Context context) {
        try { return com.vktea.ui.AppearanceSettings.isStyleB(context); }
        catch (RuntimeException ignored) { return false; }
    }
    static void styleAction(android.widget.Button button) {
        if (!isStyleB(button.getContext())) return;
        button.setAllCaps(false);
        button.setMinHeight(dp(button.getContext(), 48));
        button.setTextColor(androidx.core.content.ContextCompat.getColorStateList(button.getContext(), R.color.style_b_auth_button_text));
        button.setBackgroundResource(R.drawable.style_b_auth_button);
    }
    static LinearLayout.LayoutParams inputLayout(Context context) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        if (isStyleB(context)) { params.topMargin = dp(context, 8); params.bottomMargin = dp(context, 8); }
        return params;
    }
    static void addAction(LinearLayout parent, android.widget.Button button) {
        styleAction(button);
        if (isStyleB(parent.getContext())) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(parent.getContext(), 12);
            parent.addView(button, params);
        } else parent.addView(button);
    }
    static int dp(Context context, int value) { return (int) (context.getResources().getDisplayMetrics().density * value + .5f); }
    static LinearLayout root(Context context) {
        LinearLayout root = new LinearLayout(context); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(context, 24), dp(context, 24), dp(context, 24), dp(context, 24));
        root.setGravity(Gravity.CENTER_HORIZONTAL); return root;
    }
    static TextView label(Context context, int text) {
        TextView view = new TextView(context); view.setText(text); view.setTextSize(16);
        if (isStyleB(context)) view.setTextColor(com.vktea.ui.TeaColors.get(context, R.color.almost_black));
        return view;
    }
    static EditText input(Context context, int hint) {
        EditText field = new EditText(context); field.setHint(hint); field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        field.setFilters(new InputFilter[] { new InputFilter.LengthFilter(8) });
        field.setSaveEnabled(false); field.setLongClickable(false); field.setTextIsSelectable(false);
        if (isStyleB(context)) {
            field.setBackgroundResource(R.drawable.style_b_pin_field);
            field.setTextColor(com.vktea.ui.TeaColors.get(context, R.color.almost_black));
            field.setHintTextColor(com.vktea.ui.TeaColors.get(context, R.color.post_time));
            field.setMinHeight(dp(context, 52));
            field.setPaddingRelative(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 8));
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        }
        return field;
    }
    static char[] take(EditText field) {
        char[] result = new char[field.length()]; field.getText().getChars(0, field.length(), result, 0);
        field.setText(""); return result;
    }
    static boolean valid(char[] value) {
        if (value.length < 4 || value.length > 8) return false;
        for (char c : value) if (c < '0' || c > '9') return false;
        return true;
    }
    static void wipe(char[]... values) { for (char[] value : values) if (value != null) Arrays.fill(value, '\0'); }
    static int error(PinStore.Result result) {
        switch (result.code) {
            case WRONG: return R.string.pin_wrong;
            case INVALID: return R.string.pin_invalid;
            default: return R.string.pin_error;
        }
    }
    static CharSequence resultText(Context context, PinStore.Result result) {
        if (result.code == PinStore.Code.THROTTLED) {
            long seconds = Math.max(1, (result.retryAfterMillis + 999) / 1000);
            return context.getString(R.string.pin_throttled, seconds);
        }
        return context.getString(error(result));
    }
}
