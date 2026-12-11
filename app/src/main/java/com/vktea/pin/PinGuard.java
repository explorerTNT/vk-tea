package com.vktea.pin;

import android.app.Activity;
import android.app.Application;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.os.Build;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.WeakHashMap;
import java.lang.ref.WeakReference;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** Process-local gate. A new process starts locked when a PIN is configured. */
public final class PinGuard implements Application.ActivityLifecycleCallbacks {
    private static final String PENDING = "com.vktea.pin.pending_entry";
    private static final PinGuard INSTANCE = new PinGuard();
    private static boolean installed, promptShowing;
    private static volatile boolean unlocked, screenOff;
    private static volatile PinStore.State cachedState;
    private static volatile boolean mutationPending, forcedError;
    private static final AtomicLong LOCK_EPOCH = new AtomicLong();
    private static final Object LOCK_EVENT = new Object();
    private static boolean lockNotified;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<WeakReference<Runnable>> lockListeners = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<Runnable> unlockListeners = new CopyOnWriteArrayList<>();
    private static int started;
    private static WeakReference<Activity> resumed = new WeakReference<>(null);
    private static final WeakHashMap<Activity, View> covers = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> secureAdded = new WeakHashMap<>();
    private static final WeakHashMap<Activity, Boolean> activities = new WeakHashMap<>();
    interface StateReader { PinStore.State read(Context context); }
    private static StateReader stateReader = context -> PinStore.open(context).state();
    private PinGuard() { }

    static void setStateReaderForTests(StateReader reader) { stateReader = reader; cachedState = null; }
    static PinGuard callbacksForTests() { return INSTANCE; }
    static void resetForTests() {
        clearCovers();
        for (Activity activity : new ArrayList<>(secureAdded.keySet())) if (activity != null) releaseSecure(activity);
        activities.clear(); secureAdded.clear(); resumed.clear();
        unlocked = false; screenOff = false; cachedState = null; mutationPending = forcedError = false; promptShowing = false; started = 0;
        unlockListeners.clear(); lockListeners.clear(); lockNotified = false; LOCK_EPOCH.set(0);
        stateReader = context -> PinStore.open(context).state();
    }

    public static void install(Application app) {
        if (installed) return;
        installed = true;
        refreshProtection(app);
        app.registerActivityLifecycleCallbacks(INSTANCE);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        BroadcastReceiver screen = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) screenOff(context);
                else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                    screenOff = false;
                    Activity current = resumed.get();
                    if (current != null) present(current);
                }
            }
        };
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(screen, filter);
    }
    private static boolean protectedApp(Context context) {
        if (mutationPending || forcedError) return true;
        PinStore.State state = cachedState;
        if (state == null) state = refreshProtection(context);
        return state != PinStore.State.DISABLED;
    }
    private static PinStore.State refreshProtection(Context context) {
        if (forcedError) return PinStore.State.ERROR;
        PinStore.State before = cachedState;
        PinStore.State value;
        try { value = stateReader.read(context); }
        catch (RuntimeException ignored) { value = PinStore.State.ERROR; }
        if (value == null) value = PinStore.State.ERROR;
        if (unlocked && (value == PinStore.State.ERROR || before == PinStore.State.DISABLED && value == PinStore.State.ENABLED))
            lockNow();
        cachedState = value;
        return value;
    }
    public static boolean isLocked(Context context) { return (!unlocked || screenOff) && protectedApp(context); }
    public static long operationEpoch() { return LOCK_EPOCH.get(); }
    public static boolean operationAllowed(Context context, long epoch) {
        if (epoch != LOCK_EPOCH.get() || isLocked(context)) return false;
        return epoch == LOCK_EPOCH.get();
    }
    @FunctionalInterface public interface GuardedOperation { void run() throws Exception; }
    /** Serialize a final private-data commit against a concurrent lock event. */
    public static boolean commitIfAllowed(Context context, long epoch, GuardedOperation action) throws Exception {
        synchronized (LOCK_EVENT) {
            if (!operationAllowed(context, epoch)) return false;
            action.run();
            return true;
        }
    }
    private static void lockNow() {
        boolean notify;
        synchronized (LOCK_EVENT) {
            unlocked = false;
            LOCK_EPOCH.incrementAndGet();
            notify = !lockNotified;
            lockNotified = true;
        }
        if (!notify) return;
        // Snapshot weak registrations, not listeners: removing a registration before
        // this reaches main suppresses its stale notification, even if re-added.
        ArrayList<WeakReference<Runnable>> snapshot = new ArrayList<>(lockListeners);
        Runnable dispatch = () -> {
            for (WeakReference<Runnable> reference : snapshot) {
                Runnable listener = reference.get();
                if (listener == null) lockListeners.remove(reference);
                else if (lockListeners.contains(reference)) {
                    try { listener.run(); } catch (RuntimeException ignored) { }
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) dispatch.run(); else MAIN.post(dispatch);
    }
    /** Callers retain the listener while subscribed and remove it when finished. */
    public static void addLockListener(Runnable listener) {
        if (listener == null) return;
        synchronized (LOCK_EVENT) {
            for (WeakReference<Runnable> reference : lockListeners) {
                Runnable current = reference.get();
                if (current == null) lockListeners.remove(reference);
                else if (current == listener) return;
            }
            lockListeners.add(new WeakReference<>(listener));
        }
    }
    public static void removeLockListener(Runnable listener) {
        synchronized (LOCK_EVENT) {
            for (WeakReference<Runnable> reference : lockListeners)
                if (reference.get() == null || reference.get() == listener) lockListeners.remove(reference);
        }
    }
    /** Drop returned picker data before any read or write while the app is locked. */
    public static boolean rejectResultIfLocked(Activity activity) {
        if (!isLocked(activity)) return false;
        Toast.makeText(activity, com.vktea.R.string.pin_result_cancelled, Toast.LENGTH_LONG).show();
        return true;
    }

    /** Called only after successful PIN verification. */
    public static boolean unlock() {
        if (screenOff) return false;
        synchronized (LOCK_EVENT) { if (screenOff) return false; unlocked = true; lockNotified = false; }
        promptShowing = false; clearCovers();
        for (Runnable listener : unlockListeners) try { listener.run(); } catch (RuntimeException ignored) { }
        return true;
    }
    public static void addUnlockListener(Runnable listener) { if (listener != null) unlockListeners.addIfAbsent(listener); }
    public static void removeUnlockListener(Runnable listener) { unlockListeners.remove(listener); }
    public static void beginPinCreation() {
        mutationPending = true;
        if (resumed.get() != null && !screenOff) synchronized (LOCK_EVENT) { unlocked = true; lockNotified = false; }
        for (Activity activity : new ArrayList<>(activities.keySet())) if (activity != null) secure(activity);
    }
    public static void reconcileAfterFailure(Context context) {
        PinStore.State before = cachedState;
        mutationPending = false;
        PinStore.State after = refreshProtection(context);
        if (before == PinStore.State.ENABLED && after == PinStore.State.DISABLED) forcedError = true;
        if (forcedError || after == PinStore.State.ERROR) {
            lockNow();
            for (Activity activity : new ArrayList<>(activities.keySet())) if (activity != null) cover(activity);
            Activity current = resumed.get();
            if (!screenOff && current != null) present(current);
        } else if (after == PinStore.State.DISABLED) {
            onPinDisabled();
        }
    }
    /** Initial PIN creation happens in an already unlocked foreground session. */
    public static void onPinEnabled(boolean ownerStillResumed) {
        mutationPending = false; forcedError = false;
        if (!ownerStillResumed || screenOff) lockNow();
        cachedState = PinStore.State.ENABLED;
        synchronized (LOCK_EVENT) {
            unlocked = ownerStillResumed && !screenOff;
            if (unlocked) lockNotified = false;
        }
        for (Activity activity : new ArrayList<>(activities.keySet())) if (activity != null) {
            secure(activity);
            if (!unlocked) cover(activity);
        }
        Activity current = resumed.get();
        if (!unlocked && !screenOff && current != null) present(current);
    }
    public static void onPinDisabled() {
        mutationPending = false; forcedError = false;
        cachedState = PinStore.State.DISABLED;
        synchronized (LOCK_EVENT) { unlocked = true; lockNotified = false; }
        promptShowing = false; clearCovers();
        for (Activity activity : new ArrayList<>(secureAdded.keySet())) if (activity != null) releaseSecure(activity);
    }

    /** Exported activities call before handling their input or starting private work. */
    public static boolean interceptExternal(Activity activity, Intent original) {
        if (!isLocked(activity)) return false;
        Intent target = new Intent(original);
        target.setComponent(new ComponentName(activity, activity.getClass()));
        Intent prompt = new Intent(activity, PinActivity.class);
        prompt.putExtra(PENDING, target);
        // Keep URI grants alive while the entry activity is finished behind the lock.
        prompt.addFlags(original.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION));
        ClipData clips = original.getClipData();
        if (clips == null) clips = streamClips(original);
        if (clips != null) {
            prompt.setClipData(clips);
            if (target.getClipData() == null) target.setClipData(clips);
        }
        activity.startActivity(prompt);
        activity.finish();
        promptShowing = true;
        return true;
    }

    @SuppressWarnings("deprecation")
    private static ClipData streamClips(Intent intent) {
        try {
            ArrayList<Uri> uris = new ArrayList<>();
            if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
                ArrayList<Uri> values = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (values != null) uris.addAll(values);
            } else {
                Uri value = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (value != null) uris.add(value);
            }
            ClipData result = null;
            for (Uri uri : uris) if (uri != null && "content".equalsIgnoreCase(uri.getScheme())) {
                if (result == null) result = ClipData.newRawUri("shared", uri);
                else result.addItem(new ClipData.Item(uri));
            }
            return result;
        } catch (RuntimeException ignored) { return null; }
    }

    /** Resume only the explicitly captured, same-app entry after successful verification. */
    @SuppressWarnings("deprecation")
    public static void resumePending(Activity activity, Intent prompt) {
        if (!unlocked || prompt == null) return;
        Intent pending = prompt.getParcelableExtra(PENDING);
        if (pending == null || pending.getComponent() == null
                || !activity.getPackageName().equals(pending.getComponent().getPackageName())) return;
        activity.startActivity(pending);
    }

    private static void secure(Activity activity) {
        if (!protectedApp(activity)) { releaseSecure(activity); return; }
        if (!secureAdded.containsKey(activity)) {
            boolean already = (activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
            secureAdded.put(activity, !already);
        }
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private static void releaseSecure(Activity activity) {
        if (Boolean.TRUE.equals(secureAdded.remove(activity)))
            activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private static void cover(Activity activity) {
        if (activity instanceof PinActivity || activity.isFinishing() || covers.containsKey(activity)) return;
        if (!(activity.getWindow().getDecorView() instanceof ViewGroup)) return;
        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        TextView view = new TextView(activity);
        view.setBackgroundColor(Color.rgb(245, 246, 247));
        view.setGravity(Gravity.CENTER);
        view.setFocusable(true); view.setFocusableInTouchMode(true); view.setClickable(true);
        decor.addView(view, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        covers.put(activity, view);
    }
    private static void uncover(Activity activity) {
        View view = covers.remove(activity);
        if (view != null && view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
    }
    private static void clearCovers() {
        for (Activity activity : new ArrayList<>(covers.keySet())) if (activity != null) uncover(activity);
    }
    private static void present(Activity activity) {
        if (screenOff || activity instanceof PinActivity || activity.isFinishing() || !isLocked(activity)) return;
        cover(activity);
        if (!promptShowing) {
            promptShowing = true;
            activity.startActivity(new Intent(activity, PinActivity.class));
        }
    }
    private static void screenOff(Context context) {
        screenOff = true;
        refreshProtection(context);
        if (!protectedApp(context)) return;
        lockNow();
        for (Activity activity : new ArrayList<>(activities.keySet())) if (activity != null) cover(activity);
    }
    static void screenOffForTests(Context context) { screenOff(context); }
    static void screenOnForTests() { screenOff = false; }
    @Override public void onActivityCreated(Activity activity, Bundle state) { refreshProtection(activity); activities.put(activity, true); secure(activity); if (isLocked(activity)) cover(activity); }
    @Override public void onActivityStarted(Activity activity) { started++; secure(activity); if (isLocked(activity)) cover(activity); }
    @Override public void onActivityResumed(Activity activity) {
        refreshProtection(activity);
        resumed = new WeakReference<>(activity);
        secure(activity);
        if (isLocked(activity)) present(activity); else uncover(activity);
    }
    @Override public void onActivityPaused(Activity activity) {
        if (resumed.get() == activity) resumed.clear();
        if (protectedApp(activity)) cover(activity);
    }
    @Override public void onActivityStopped(Activity activity) {
        if (started > 0) started--;
        if (started == 0 && protectedApp(activity)) lockNow();
    }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) {
        uncover(activity); secureAdded.remove(activity); activities.remove(activity);
        if (activity instanceof PinActivity) promptShowing = false;
    }
}
