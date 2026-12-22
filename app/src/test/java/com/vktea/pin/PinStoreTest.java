package com.vktea.pin;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PinStoreTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private File path;
    private FakeKey key;
    private FakeClock clock;
    private PinStore store;
    private static char[] pin(String value) { return value.toCharArray(); }
    private PinStore make() {
        return new PinStore(path, key, (value, salt, algorithm, iterations) -> {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(salt);
            for (char c : value) digest.update((byte) c);
            return digest.digest();
        }, clock, new SecureRandom());
    }
    @Before public void setup() {
        path = new File(temp.getRoot(), "pin-lock.json"); key = new FakeKey(); clock = new FakeClock(); store = make();
    }
    @Test public void setupVerifyChangeAndDisableRequireCorrectPin() throws Exception {
        assertEquals(PinStore.State.DISABLED, store.state());
        assertEquals(PinStore.Code.INVALID, store.create(pin("12" )).code);
        assertEquals(PinStore.Code.OK, store.create(pin("1234")).code);
        assertEquals(PinStore.State.ENABLED, store.state());
        String text = new String(Files.readAllBytes(path.toPath()), StandardCharsets.UTF_8);
        assertFalse(text.contains("1234"));
        assertEquals(PinStore.Code.WRONG, store.change(pin("9999"), pin("3456")).code);
        assertEquals(PinStore.Code.WRONG, store.disable(pin("9999")).code);
        assertEquals(PinStore.Code.OK, store.change(pin("1234"), pin("3456")).code);
        assertEquals(PinStore.Code.WRONG, store.verify(pin("1234")).code);
        assertEquals(PinStore.Code.OK, store.verify(pin("3456")).code);
        assertEquals(PinStore.Code.OK, store.disable(pin("3456")).code);
        assertEquals(PinStore.State.DISABLED, store.state());
        assertFalse(key.present);
    }
    @Test public void throttlingPersistsOnNewStoreAndCannotBeBypassedByChangingWallClock() {
        assertEquals(PinStore.Code.OK, store.create(pin("1234")).code);
        for (int i = 0; i < 4; i++) assertEquals(PinStore.Code.WRONG, store.verify(pin("0000")).code);
        assertEquals(PinStore.Code.THROTTLED, store.verify(pin("0000")).code);
        clock.wall += 1_000_000;
        PinStore restarted = make();
        assertEquals(PinStore.Code.THROTTLED, restarted.verify(pin("1234")).code);
        clock.elapsed += 31_000;
        assertEquals(PinStore.Code.OK, restarted.verify(pin("1234")).code);
    }
    @Test public void brokenRecordOrMissingKeyNeverDisablesProtection() throws Exception {
        assertEquals(PinStore.Code.OK, store.create(pin("1234")).code);
        key.present = false;
        assertEquals(PinStore.State.ERROR, store.state());
        assertEquals(PinStore.Code.ERROR, store.verify(pin("1234")).code);
        key.present = true;
        Files.write(path.toPath(), "broken".getBytes(StandardCharsets.UTF_8));
        assertEquals(PinStore.State.ERROR, store.state());
        assertEquals(PinStore.Code.ERROR, store.create(pin("9876")).code);
    }
    @Test public void missingRecordOrInterruptedWriteWithKeyFailsClosed() throws Exception {
        assertEquals(PinStore.Code.OK, store.create(pin("1234")).code);
        assertTrue(path.delete());
        assertEquals(PinStore.State.ERROR, store.state());
        assertEquals(PinStore.Code.ERROR, store.verify(pin("1234")).code);
        assertEquals(PinStore.Code.ERROR, store.create(pin("9999")).code);
        key.present = false;
        assertTrue(new File(path.getPath() + ".new").createNewFile());
        assertEquals(PinStore.State.ERROR, store.state());
    }
    @Test public void interruptedDisableOrKeystoreFailureDoesNotSilentlyUnlock() {
        assertEquals(PinStore.Code.OK, store.create(pin("1234")).code);
        key.failDelete = true;
        assertEquals(PinStore.Code.ERROR, store.disable(pin("1234")).code);
        assertEquals(PinStore.State.ERROR, store.state());
        assertEquals(PinStore.Code.ERROR, store.create(pin("9876")).code);
    }
    @Test public void wrongPinDoesNotDeleteOrReplaceExistingCode() {
        assertEquals(PinStore.Code.OK, store.create(pin("1234")).code);
        assertEquals(PinStore.Code.WRONG, store.disable(pin("4321")).code);
        assertEquals(PinStore.Code.ERROR, store.create(pin("9876")).code);
        assertEquals(PinStore.Code.OK, store.verify(pin("1234")).code);
    }
    @Test public void productionPbkdf2DerivesAndVerifiesPinWithDifferentSalt() throws Exception {
        PinStore actual = new PinStore(path, key, PinStore::derive, clock, new SecureRandom());
        assertEquals(PinStore.Code.OK, actual.create(pin("1234")).code);
        assertEquals(PinStore.Code.WRONG, actual.verify(pin("1235")).code);
        assertEquals(PinStore.Code.OK, actual.verify(pin("1234")).code);
        byte[] saltA = new byte[32], saltB = new byte[32]; saltB[0] = 1;
        byte[] a = PinStore.derive(pin("1234"), saltA, "PBKDF2WithHmacSHA256", 210_000);
        byte[] b = PinStore.derive(pin("1234"), saltB, "PBKDF2WithHmacSHA256", 210_000);
        assertFalse(MessageDigest.isEqual(a, b));
    }
    private static final class FakeClock implements PinStore.Clock {
        long wall = 100_000, elapsed = 10_000;
        public long wall() { return wall; }
        public long elapsed() { return elapsed; }
    }
    private static final class FakeKey implements PinStore.KeyAccess {
        boolean present, failDelete;
        final SecretKeySpec secret = new SecretKeySpec(new byte[32], "HmacSHA256");
        public boolean exists() { return present; }
        public byte[] sign(byte[] data, boolean create) throws Exception {
            if (!present && create) present = true;
            if (!present) throw new IllegalStateException();
            Mac mac = Mac.getInstance("HmacSHA256"); mac.init(secret); return mac.doFinal(data);
        }
        public void delete() { if (failDelete) throw new IllegalStateException(); present = false; }
    }
}
