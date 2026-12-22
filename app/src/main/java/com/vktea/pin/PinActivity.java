package com.vktea.pin;

import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import com.vktea.R;

/** Local unlock screen. No PIN text is retained across activity lifecycles. */
public class PinActivity extends AppCompatActivity {
    private EditText pin;
    private TextView status;
    private Button submit;
    private long revision;
    private boolean resumed, pending;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(com.vktea.ui.AppearanceSettings.wrapSensitiveBase(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        com.vktea.ui.AppearanceSettings.applySensitivePalette(this);
        LinearLayout root = PinUi.root(this);
        TextView title = PinUi.label(this, R.string.pin_lock_title); title.setTextSize(24);
        root.addView(title);
        pin = PinUi.input(this, R.string.pin_current); root.addView(pin, PinUi.inputLayout(this));
        status = PinUi.label(this, R.string.pin_description); root.addView(status);
        submit = new Button(this); submit.setText(R.string.pin_submit); PinUi.addAction(root, submit);
        submit.setOnClickListener(v -> verify());
        if (PinUi.isStyleB(this)) {
            android.widget.ScrollView scroll = new android.widget.ScrollView(this);
            scroll.setFillViewport(true);
            scroll.addView(root);
            setContentView(scroll);
        } else setContentView(root);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { moveTaskToBack(true); }
        });
    }

    @Override protected void onResume() {
        super.onResume(); resumed = true; pending = false; submit.setEnabled(true);
    }

    @Override protected void onPause() {
        resumed = false; revision++; pending = false;
        if (pin != null) pin.setText("");
        super.onPause();
    }

    private void verify() {
        if (pending || !resumed) return;
        char[] input = PinUi.take(pin);
        if (!PinUi.valid(input)) { PinUi.wipe(input); status.setText(R.string.pin_invalid); return; }
        pending = true; submit.setEnabled(false); status.setText(R.string.pin_working);
        long operation = ++revision;
        PinUi.executor.execute(() -> {
            PinStore.Result result;
            try { result = PinUi.open(getApplicationContext()).verify(input); }
            catch (RuntimeException error) { result = null; }
            finally { PinUi.wipe(input); }
            PinStore.Result delivered = result;
            runOnUiThread(() -> {
                if (!resumed || isFinishing() || isDestroyed() || revision != operation) return;
                pending = false; submit.setEnabled(true);
                if (delivered != null && delivered.code == PinStore.Code.OK) {
                    if (PinGuard.unlock()) { PinGuard.resumePending(this, getIntent()); finish(); }
                    else status.setText(R.string.pin_lock_title);
                } else if (delivered == null) status.setText(R.string.pin_error);
                else status.setText(PinUi.resultText(this, delivered));
            });
        });
    }
}
