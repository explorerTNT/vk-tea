package com.vktea.stories;

import android.os.Handler;
import android.os.SystemClock;

/**
 * Часы одной истории. Снимок показывается заданное время; видео сообщает, сколько уже прошло.
 * Удержание пальца ставит часы на паузу, отпускание продолжает с того же места.
 */
final class StoryTicker {
    interface Host {
        void onProgress(float fraction);

        /** Время истории вышло. */
        void onFinished();
    }

    static final long STEP_MILLIS = 50;

    private final Handler handler;
    private final Host host;
    private final Runnable tick = this::advance;
    private long durationMillis;
    private long elapsedMillis;
    private long resumeAt;
    private boolean running;

    StoryTicker(Handler handler, Host host) {
        this.handler = handler;
        this.host = host;
    }

    /** Начинает отсчёт заново. */
    void start(long durationMillis) {
        stop();
        this.durationMillis = Math.max(1, durationMillis);
        elapsedMillis = 0;
        resumeAt = SystemClock.uptimeMillis();
        running = true;
        handler.post(tick);
    }

    void pause() {
        if (!running) return;
        elapsedMillis += SystemClock.uptimeMillis() - resumeAt;
        running = false;
        handler.removeCallbacks(tick);
    }

    void resume() {
        if (running || durationMillis <= 0 || elapsedMillis >= durationMillis) return;
        running = true;
        resumeAt = SystemClock.uptimeMillis();
        handler.post(tick);
    }

    void stop() {
        running = false;
        handler.removeCallbacks(tick);
    }

    /** Показывает чужой прогресс (позицию видео), не заканчивая историю самостоятельно. */
    void externally(long positionMillis, long durationMillis) {
        stop();
        this.durationMillis = Math.max(1, durationMillis);
        elapsedMillis = Math.max(0, Math.min(positionMillis, this.durationMillis));
        host.onProgress(fraction());
    }

    float fraction() {
        return durationMillis <= 0 ? 0f : Math.min(1f, elapsedMillis / (float) durationMillis);
    }

    private void advance() {
        if (!running) return;
        long now = SystemClock.uptimeMillis();
        elapsedMillis += now - resumeAt;
        resumeAt = now;
        if (elapsedMillis >= durationMillis) {
            running = false;
            host.onProgress(1f);
            host.onFinished();
            return;
        }
        host.onProgress(fraction());
        handler.postDelayed(tick, STEP_MILLIS);
    }
}
