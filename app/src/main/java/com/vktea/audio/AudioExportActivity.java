package com.vktea.audio;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;

import com.vktea.R;
import com.vktea.auth.Session;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** User chooses an output document; the original audio document is never modified. */
public class AudioExportActivity extends com.vktea.ui.TeaActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Uri source;
    private Uri pendingOutput;
    private long pendingGeneration;
    private long sessionGeneration;
    private boolean foreground;
    private final Runnable unlockListener = this::resumePendingOutput;
    private final ActivityResultLauncher<Intent> destination = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                Uri output = result.getData() == null ? null : result.getData().getData();
                if (result.getResultCode() != RESULT_OK || output == null) { finish(); return; }
                if (Session.generation() != sessionGeneration) { complete(false); return; }
                if (com.vktea.pin.PinGuard.isLocked(this)) {
                    pendingOutput = output; pendingGeneration = sessionGeneration;
                    com.vktea.pin.PinGuard.addUnlockListener(unlockListener);
                    return;
                }
                copyOutput(output, sessionGeneration);
            });

    private void resumePendingOutput() {
        if (!foreground || pendingOutput == null || isFinishing() || isDestroyed() || com.vktea.pin.PinGuard.isLocked(this)) return;
        Uri output = pendingOutput; long generation = pendingGeneration; pendingOutput = null;
        com.vktea.pin.PinGuard.removeUnlockListener(unlockListener);
        if (!"content".equalsIgnoreCase(output.getScheme()) || checkUriPermission(output,
                android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) { complete(false); return; }
        copyOutput(output, generation);
    }
    private void copyOutput(Uri output, long generation) {
                if (com.vktea.pin.PinGuard.isLocked(this) || generation != Session.generation()) { complete(false); return; }
                final long epoch = com.vktea.pin.PinGuard.operationEpoch();
                if (source == null || sameDocument(source, output) || !Session.isAuthorized(this)) {
                    complete(false); return;
                }
                copying = true;
                worker.execute(() -> {
                    boolean success = false;
                    boolean touched = false;
                    try {
                        if (!com.vktea.pin.PinGuard.operationAllowed(this, epoch) || generation != Session.generation()) throw new java.io.IOException();
                        try (InputStream in = getContentResolver().openInputStream(source)) {
                        if (in == null) throw new java.io.IOException();
                        if (!com.vktea.pin.PinGuard.operationAllowed(this, epoch) || generation != Session.generation()) throw new java.io.IOException();
                        // Open without truncation, then require an empty, seekable output.
                        // Different provider URIs can name the same underlying file.
                        try (ParcelFileDescriptor descriptor = getContentResolver().openFileDescriptor(output, "rw")) {
                            if (descriptor == null || descriptor.getStatSize() != 0) throw new java.io.IOException();
                            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(descriptor)) {
                                byte[] buffer = new byte[64 * 1024];
                                int length;
                                while (true) {
                                    if (!com.vktea.pin.PinGuard.operationAllowed(this, epoch) || generation != Session.generation()) throw new java.io.IOException();
                                    length = in.read(buffer);
                                    if (length == -1) break;
                                    if (!com.vktea.pin.PinGuard.operationAllowed(this, epoch) || generation != Session.generation()) throw new java.io.IOException();
                                    touched = true;
                                    out.write(buffer, 0, length);
                                }
                                out.flush();
                                success = true;
                            }
                        }
                        }
                    } catch (Exception ignored) { /* Providers may include private URIs in errors. */ }
                    if (!success && touched) {
                        // The document was verified empty before our first write. Do not delete it:
                        // some document providers may return an existing empty document.
                        try (ParcelFileDescriptor reset = getContentResolver().openFileDescriptor(output, "rwt")) {
                            if (reset != null) { /* Opening in rwt requests truncation. */ }
                        } catch (Exception ignored) { /* Provider may refuse cleanup. */ }
                    }
                    boolean copied = success;
                    runOnUiThread(() -> complete(copied));
                });
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (com.vktea.pin.PinGuard.interceptExternal(this, getIntent())) return;
        if (savedInstanceState != null && savedInstanceState.getBoolean("pin_pending_output")) {
            Toast.makeText(this, R.string.pin_result_cancelled, Toast.LENGTH_LONG).show(); finish(); return;
        }
        if (!Session.isAuthorized(this)) { finish(); return; }
        sessionGeneration = savedInstanceState == null ? Session.generation()
                : savedInstanceState.getLong("export_session_generation", -1);
        if (sessionGeneration != Session.generation()) { complete(false); return; }
        MediaItem item = AudioSources.find(getIntent().getStringExtra("media_id"));
        if (item == null || item.localConfiguration == null) { complete(false); return; }
        source = item.localConfiguration.uri;
        if (savedInstanceState != null && savedInstanceState.getBoolean("copying")) { finish(); return; }
        pickerLaunched = savedInstanceState != null && savedInstanceState.getBoolean("picker_launched");
        if (pickerLaunched) return;
        final long preparingEpoch = com.vktea.pin.PinGuard.operationEpoch();
        worker.execute(() -> {
            String name = "audio";
            String mime = "audio/*";
            try {
                if (!com.vktea.pin.PinGuard.operationAllowed(this, preparingEpoch) || sessionGeneration != Session.generation()) throw new java.io.IOException();
                String type = getContentResolver().getType(source);
                if (type != null) mime = type;
                try (Cursor cursor = getContentResolver().query(source,
                        new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0);
                }
            } catch (Exception ignored) { }
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(mime).putExtra(Intent.EXTRA_TITLE, name);
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) {
                if (!com.vktea.pin.PinGuard.operationAllowed(this, preparingEpoch) || sessionGeneration != Session.generation()) { complete(false); return; }
                pickerLaunched = true;
                destination.launch(create);
            } });
        });
    }

    private boolean pickerLaunched;
    private boolean copying;

    @Override protected void onResume() { super.onResume(); foreground = true; resumePendingOutput(); }
    @Override protected void onPause() { foreground = false; super.onPause(); }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("picker_launched", pickerLaunched);
        state.putBoolean("copying", copying);
        state.putBoolean("pin_pending_output", pendingOutput != null);
        state.putLong("export_session_generation", sessionGeneration);
        super.onSaveInstanceState(state);
    }

    private static boolean sameDocument(Uri left, Uri right) {
        if (left.equals(right)) return true;
        try {
            return java.util.Objects.equals(left.getAuthority(), right.getAuthority())
                    && android.provider.DocumentsContract.getDocumentId(left)
                    .equals(android.provider.DocumentsContract.getDocumentId(right));
        } catch (IllegalArgumentException ignored) { return false; }
    }

    private void complete(boolean success) {
        Toast.makeText(this, success ? R.string.audio_export_done : R.string.audio_export_failed,
                Toast.LENGTH_SHORT).show();
        finish();
    }

    @Override protected void onDestroy() {
        com.vktea.pin.PinGuard.removeUnlockListener(unlockListener);
        pendingOutput = null;
        worker.shutdown(); super.onDestroy();
    }
}
