package com.vktea.ui.icon;

import static org.junit.Assert.*;
import android.content.pm.PackageManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class IconManagerTest {
    private static final int DEFAULT = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
    private static final int ENABLED = PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    private static final int DISABLED = PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
    static final class Fake implements IconManager.Backend {
        int[] states = { DEFAULT, DEFAULT, DEFAULT, DEFAULT };
        final List<String> operations = new ArrayList<>();
        boolean atomic, failed, atomicFail;
        int failOn = -1, failReadOn = -1;
        @Override public int state(int i) { if (i == failReadOn) throw new IllegalStateException(); return states[i]; }
        @Override public void set(int i, int state) {
            operations.add(i + ":" + state);
            if (i == failOn && !failed) { failed = true; throw new IllegalStateException(); }
            states[i] = state;
            assertTrue("must retain a launcher", hasLauncher());
        }
        @Override public void setAll(int[] values) {
            operations.add("atomic");
            if (atomicFail) throw new IllegalStateException();
            states = values.clone();
        }
        @Override public boolean atomic() { return atomic; }
        boolean hasLauncher() { return states[0] == DEFAULT || Arrays.stream(states).anyMatch(v -> v == ENABLED); }
    }
    @Test public void initialDefaultAndLegacySwitchPersistInPackageState() {
        Fake b = new Fake(); IconManager manager = new IconManager(b);
        assertEquals(IconManager.DEFAULT, manager.selected());
        assertTrue(manager.select(IconManager.NIGHT));
        assertEquals("2:" + ENABLED, b.operations.get(0));
        assertArrayEquals(new int[]{ DISABLED, DISABLED, ENABLED, DISABLED }, b.states);
        assertEquals(IconManager.NIGHT, new IconManager(b).selected());
        assertTrue(manager.select(IconManager.DEFAULT));
        assertEquals(IconManager.DEFAULT, manager.selected());
    }
    @Test public void interruptedLegacySwitchKeepsLauncherAndNextSelectionRemovesDuplicate() {
        // Process death after enabling the new alias, before disabling the old one.
        Fake b = new Fake(); b.states = new int[] { DEFAULT, ENABLED, DEFAULT, DEFAULT };
        assertTrue(b.hasLauncher());
        assertEquals(IconManager.DEFAULT, new IconManager(b).selected());
        assertTrue(new IconManager(b).select(IconManager.TEA));
        assertArrayEquals(new int[] { DISABLED, ENABLED, DISABLED, DISABLED }, b.states);
        assertTrue(b.hasLauncher());
        // Recreated manager observes the persisted package component state, including after update.
        assertEquals(IconManager.TEA, new IconManager(b).selected());
    }
    @Test public void modernAndroidUsesOneAtomicChange() {
        Fake b = new Fake(); b.atomic = true;
        assertTrue(new IconManager(b).select(IconManager.MINT));
        assertEquals(Arrays.asList("atomic"), b.operations);
        assertArrayEquals(new int[]{ DISABLED, DISABLED, DISABLED, ENABLED }, b.states);
    }
    @Test public void failedLegacyChangeRestoresPreviousLauncher() {
        Fake b = new Fake(); b.failOn = 1;
        assertFalse(new IconManager(b).select(IconManager.NIGHT));
        assertEquals(IconManager.DEFAULT, new IconManager(b).selected());
        assertTrue(b.hasLauncher());
    }
    @Test public void failedAtomicChangePreservesExistingChoice() {
        Fake b = new Fake(); b.states = new int[] { DISABLED, ENABLED, DISABLED, DISABLED };
        b.atomic = true; b.atomicFail = true;
        assertFalse(new IconManager(b).select(IconManager.MINT));
        assertEquals(IconManager.TEA, new IconManager(b).selected());
        assertTrue(b.hasLauncher());
    }
    @Test public void cannotReadSnapshotNeverChangesComponents() {
        Fake b = new Fake(); b.failReadOn = 2;
        assertFalse(new IconManager(b).select(IconManager.MINT));
        assertTrue(b.operations.isEmpty());
        assertTrue(b.hasLauncher());
    }
    @Test public void unknownChoiceCannotMutate() {
        Fake b = new Fake(); assertFalse(new IconManager(b).select("unknown")); assertTrue(b.operations.isEmpty());
    }
    @Test public void stageAndProductionShareClassesButUseTheirOwnPackages() {
        android.content.ComponentName stage = IconManager.componentName("com.vktea.stage", 1);
        android.content.ComponentName prod = IconManager.componentName("com.vktea", 1);
        assertEquals("com.vktea.stage", stage.getPackageName());
        assertEquals("com.vktea", prod.getPackageName());
        assertEquals("com.vktea.icon.LauncherTea", stage.getClassName());
        assertEquals(stage.getClassName(), prod.getClassName());
    }
}
