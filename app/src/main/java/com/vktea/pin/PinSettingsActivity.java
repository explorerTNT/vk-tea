package com.vktea.pin;

import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.vktea.R;
import java.util.Arrays;

/** Local PIN setup; failed or interrupted writes never clear the old credential. */
public class PinSettingsActivity extends AppCompatActivity {
    private EditText current, next, confirm;
    private Button save, disable;
    private TextView status;
    private PinStore.State storeState = PinStore.State.ERROR;
    private boolean resumed, pending;
    private long revision;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(com.vktea.ui.AppearanceSettings.wrapSensitiveBase(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state); getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        com.vktea.ui.AppearanceSettings.applySensitivePalette(this);
        LinearLayout root = PinUi.root(this);
        TextView title = PinUi.label(this, R.string.pin_settings_title); title.setTextSize(24); root.addView(title);
        root.addView(PinUi.label(this, R.string.pin_description));
        current = PinUi.input(this, R.string.pin_current); root.addView(current, new LinearLayout.LayoutParams(-1, -2));
        next = PinUi.input(this, R.string.pin_new); root.addView(next, new LinearLayout.LayoutParams(-1, -2));
        confirm = PinUi.input(this, R.string.pin_confirm); root.addView(confirm, new LinearLayout.LayoutParams(-1, -2));
        status = PinUi.label(this, R.string.pin_working); root.addView(status);
        save = new Button(this); root.addView(save); save.setOnClickListener(v -> save());
        disable = new Button(this); disable.setText(R.string.pin_disable); root.addView(disable); disable.setOnClickListener(v -> disable());
        ScrollView scroll = new ScrollView(this); scroll.addView(root); setContentView(scroll);
        configure(PinStore.State.ERROR, true);
    }

    @Override protected void onResume() {
        super.onResume(); resumed = true; loadState();
    }

    @Override protected void onPause() {
        resumed = false; pending = false; revision++; clearFields(); super.onPause();
    }

    private void clearFields() { current.setText(""); next.setText(""); confirm.setText(""); }
    private void configure(PinStore.State value, boolean loading) {
        storeState = value; boolean enabled = value == PinStore.State.ENABLED;
        current.setVisibility(enabled ? View.VISIBLE : View.GONE);
        next.setEnabled(!loading && value != PinStore.State.ERROR); confirm.setEnabled(!loading && value != PinStore.State.ERROR);
        current.setEnabled(!loading && enabled); save.setEnabled(!loading && value != PinStore.State.ERROR);
        save.setText(enabled ? R.string.pin_change : R.string.pin_set);
        disable.setVisibility(enabled ? View.VISIBLE : View.GONE); disable.setEnabled(!loading && enabled);
        if (loading) status.setText(R.string.pin_working);
        else if (value == PinStore.State.ERROR) status.setText(R.string.pin_error);
        else status.setText("");
    }
    private void loadState() {
        pending = true; long operation = ++revision; configure(PinStore.State.ERROR, true);
        PinUi.executor.execute(() -> {
            PinStore.State result;
            try { result = PinUi.open(getApplicationContext()).state(); }
            catch (RuntimeException error) { result = PinStore.State.ERROR; }
            PinStore.State delivered = result;
            runOnUiThread(() -> {
                if (!resumed || isFinishing() || isDestroyed() || revision != operation) return;
                pending = false; configure(delivered, false);
            });
        });
    }
    private void save() {
        if (pending || storeState == PinStore.State.ERROR) return;
        final boolean changing = storeState == PinStore.State.ENABLED;
        char[] old = PinUi.take(current), code = PinUi.take(next), repeated = PinUi.take(confirm);
        if (!PinUi.valid(code) || (changing && !PinUi.valid(old))) {
            Arrays.fill(old, '\0'); Arrays.fill(code, '\0'); Arrays.fill(repeated, '\0'); status.setText(R.string.pin_invalid); return;
        }
        if (!Arrays.equals(code, repeated)) {
            Arrays.fill(old, '\0'); Arrays.fill(code, '\0'); Arrays.fill(repeated, '\0'); status.setText(R.string.pin_mismatch); return;
        }
        Arrays.fill(repeated, '\0');
        runOperation(old, code, changing ? 1 : 0);
    }
    private void disable() {
        if (pending || storeState != PinStore.State.ENABLED) return;
        char[] old = PinUi.take(current); next.setText(""); confirm.setText("");
        if (!PinUi.valid(old)) { Arrays.fill(old, '\0'); status.setText(R.string.pin_invalid); return; }
        runOperation(old, null, 2);
    }
    private void runOperation(char[] old, char[] code, int mode) {
        pending = true; long operation = ++revision; save.setEnabled(false); disable.setEnabled(false); status.setText(R.string.pin_working);
        if (mode == 0) PinGuard.beginPinCreation();
        PinUi.executor.execute(() -> {
            PinStore.Result result;
            try {
                PinStore store = PinUi.open(getApplicationContext());
                result = mode == 0 ? store.create(code) : mode == 1 ? store.change(old, code) : store.disable(old);
            } catch (RuntimeException error) { result = null; }
            finally { Arrays.fill(old, '\0'); if (code != null) Arrays.fill(code, '\0'); }
            PinStore.Result delivered = result;
            runOnUiThread(() -> {
                boolean active = resumed && !isFinishing() && !isDestroyed() && revision == operation;
                if (delivered != null && delivered.code == PinStore.Code.OK) {
                    if (mode == 0) PinGuard.onPinEnabled(active);
                    if (mode == 2) PinGuard.onPinDisabled();
                } else PinGuard.reconcileAfterFailure(getApplicationContext());
                if (!active) return;
                pending = false;
                if (delivered != null && delivered.code == PinStore.Code.OK) {
                    configure(mode == 2 ? PinStore.State.DISABLED : PinStore.State.ENABLED, false);
                    status.setText(mode == 0 ? R.string.pin_enabled : mode == 1 ? R.string.pin_changed : R.string.pin_disabled);
                } else {
                    if (delivered == null || delivered.code == PinStore.Code.ERROR) {
                        configure(PinStore.State.ERROR, false);
                    } else {
                        save.setEnabled(true); disable.setEnabled(storeState == PinStore.State.ENABLED);
                        status.setText(PinUi.resultText(this, delivered));
                    }
                }
            });
        });
    }
}
