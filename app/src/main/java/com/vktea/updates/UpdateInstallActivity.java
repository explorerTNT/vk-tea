package com.vktea.updates;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;
import android.widget.Toast;

import com.vktea.R;

import java.lang.ref.WeakReference;

/**
 * Экран «Установка»: система ставит скачанное обновление, и это занимает несколько секунд.
 * Экран живёт, пока приложение не будет заменено новой версией; если установка сорвалась,
 * установщик закрывает его сам, а страховка по времени закрывает его в любом случае.
 */
public final class UpdateInstallActivity extends Activity {
    /** Установка длиннее трёх минут означает, что процесс завис или его забыли закрыть. */
    static final long TIMEOUT_MILLIS = 180_000;

    private static WeakReference<UpdateInstallActivity> showing;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable giveUp = this::finishWithNotice;
    private InstallSteamView steam;

    /** Показывает экран; безопасно вызывать с любого потока. */
    public static void show(Context context) {
        main().post(() -> {
            if (isShowing()) return;
            Context app = context.getApplicationContext();
            Intent intent = new Intent(app, UpdateInstallActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            try { app.startActivity(intent); } catch (RuntimeException ignored) { }
        });
    }

    /** Закрывает экран, если он был показан. */
    public static void hide() {
        main().post(() -> {
            Activity screen = showing == null ? null : showing.get();
            if (screen != null && !screen.isFinishing()) screen.finish();
        });
    }

    static boolean isShowing() {
        Activity screen = showing == null ? null : showing.get();
        return screen != null && !screen.isFinishing();
    }

    private static Handler main() { return new Handler(Looper.getMainLooper()); }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isShowing()) {
            // Повторный запрос во время установки не нужен: один экран на процесс.
            finish();
            return;
        }
        setContentView(R.layout.activity_update_install);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        steam = findViewById(R.id.update_install_steam);
        showing = new WeakReference<>(this);
        main.postDelayed(giveUp, TIMEOUT_MILLIS);
    }

    @Override protected void onResume() {
        super.onResume();
        if (steam != null) steam.start();
    }

    @Override protected void onPause() {
        if (steam != null) steam.stop();
        super.onPause();
    }

    @Override protected void onDestroy() {
        main.removeCallbacks(giveUp);
        if (showing != null && showing.get() == this) showing = null;
        super.onDestroy();
    }

    private void finishWithNotice() {
        Toast.makeText(this, R.string.update_installing_stuck, Toast.LENGTH_LONG).show();
        finish();
    }
}
