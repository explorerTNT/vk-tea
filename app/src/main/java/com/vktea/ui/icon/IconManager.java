package com.vktea.ui.icon;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

/** Launcher component state is the persistent source of truth. MainActivity stays enabled. */
public final class IconManager {
    public static final String DEFAULT = "default", TEA = "tea", NIGHT = "night", MINT = "mint";
    private static final String[] IDS = { DEFAULT, TEA, NIGHT, MINT };
    private static final String[] CLASSES = { "com.vktea.icon.LauncherDefault", "com.vktea.icon.LauncherTea",
            "com.vktea.icon.LauncherNight", "com.vktea.icon.LauncherMint" };
    private static final Object LOCK = new Object();
    interface Backend {
        int state(int index);
        void set(int index, int state);
        void setAll(int[] states);
        boolean atomic();
    }
    private final Backend backend;
    public IconManager(Context context) { this(new PackageBackend(context.getApplicationContext())); }
    IconManager(Backend backend) { this.backend = backend; }

    /** Reports only components Android currently considers enabled, with a default fallback. */
    public String selected() {
        synchronized (LOCK) {
            try {
                for (int i = 0; i < IDS.length; i++) if (enabled(i, backend.state(i))) return IDS[i];
            } catch (RuntimeException ignored) { }
            return DEFAULT;
        }
    }

    /** One explicit user selection; returns false if the OS could not apply it. */
    public boolean select(String id) {
        final int target = index(id);
        if (target < 0) return false;
        synchronized (LOCK) {
            int[] previous = new int[IDS.length], next = new int[IDS.length];
            boolean snapshotReady = false;
            try {
                for (int i = 0; i < IDS.length; i++) {
                    previous[i] = backend.state(i);
                    next[i] = i == target ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
                }
                snapshotReady = true;
                if (backend.atomic()) backend.setAll(next);
                else {
                    // Keep the new launcher available before turning off any previous one.
                    backend.set(target, next[target]);
                    for (int i = 0; i < IDS.length; i++) if (i != target) backend.set(i, next[i]);
                }
                return true;
            } catch (RuntimeException failure) {
                if (!snapshotReady) return false;
                // Restore an earlier enabled icon first, then the remaining component states.
                // If restoration also fails, leaving the newly enabled icon is safer than disabling all.
                int restore = -1;
                for (int i = 0; i < IDS.length; i++) if (enabled(i, previous[i])) { restore = i; break; }
                if (restore < 0) restore = 0;
                try {
                    backend.set(restore, PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
                    for (int i = 0; i < IDS.length; i++) if (i != restore) backend.set(i, previous[i]);
                    if (enabled(restore, previous[restore]))
                        backend.set(restore, previous[restore]);
                } catch (RuntimeException ignored) { }
                return false;
            }
        }
    }
    private static int index(String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return i;
        return -1;
    }
    private static boolean enabled(int index, int state) {
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                || state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && index == 0;
    }
    static ComponentName componentName(String packageName, int index) { return new ComponentName(packageName, CLASSES[index]); }

    private static final class PackageBackend implements Backend {
        final PackageManager pm;
        final ComponentName[] components = new ComponentName[IDS.length];
        PackageBackend(Context context) {
            pm = context.getPackageManager();
            for (int i = 0; i < components.length; i++) components[i] = componentName(context.getPackageName(), i);
        }
        @Override public int state(int i) { return pm.getComponentEnabledSetting(components[i]); }
        @Override public void set(int i, int state) {
            pm.setComponentEnabledSetting(components[i], state, PackageManager.DONT_KILL_APP);
        }
        @Override public boolean atomic() { return Build.VERSION.SDK_INT >= 33; }
        @Override public void setAll(int[] states) {
            if (Build.VERSION.SDK_INT < 33) throw new IllegalStateException("Atomic update unavailable");
            applyAtomic(pm, components, states);
        }
    }
    @androidx.annotation.RequiresApi(33)
    private static void applyAtomic(PackageManager pm, ComponentName[] components, int[] states) {
        List<PackageManager.ComponentEnabledSetting> changes = new ArrayList<>();
        for (int i = 0; i < components.length; i++) changes.add(new PackageManager.ComponentEnabledSetting(
                components[i], states[i], PackageManager.DONT_KILL_APP));
        pm.setComponentEnabledSettings(changes);
    }
}
