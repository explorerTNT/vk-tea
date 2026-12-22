package com.vktea.pin;

import android.content.Context;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Local app lock. Disk data never contains a PIN or an unkeyed PIN verifier. */
public final class PinStore {
    public enum State { DISABLED, ENABLED, ERROR }
    public enum Code { OK, WRONG, THROTTLED, INVALID, NOT_CONFIGURED, ERROR }
    public static final class Result {
        public final Code code;
        public final long retryAfterMillis;
        private Result(Code code, long retryAfterMillis) { this.code = code; this.retryAfterMillis = retryAfterMillis; }
    }
    private static final Object LOCK = new Object();
    private static final int ITERATIONS = 210_000;
    private static final String ALIAS = "vktea.pin.verifier.v1";
    private static final int MAX_FILE = 8192;
    private final AtomicFile file;
    private final File base;
    private final KeyAccess keys;
    private final Kdf kdf;
    private final Clock clock;
    private final SecureRandom random;

    interface KeyAccess { boolean exists() throws Exception; byte[] sign(byte[] input, boolean create) throws Exception; void delete() throws Exception; }
    interface Kdf { byte[] derive(char[] pin, byte[] salt, String algorithm, int iterations) throws Exception; }
    interface Clock { long wall(); long elapsed(); }

    public static PinStore open(Context context) {
        return new PinStore(new File(context.getApplicationContext().getNoBackupFilesDir(), "pin-lock.json"),
                new AndroidKey(), PinStore::derive, new Clock() {
                    public long wall() { return System.currentTimeMillis(); }
                    public long elapsed() { return SystemClock.elapsedRealtime(); }
                }, new SecureRandom());
    }

    PinStore(File base, KeyAccess keys, Kdf kdf, Clock clock, SecureRandom random) {
        this.base = base; this.file = new AtomicFile(base); this.keys = keys;
        this.kdf = kdf; this.clock = clock; this.random = random;
    }

    public State state() {
        synchronized (LOCK) {
            try {
                Record record = read();
                if (record == null) return keys.exists() || hasPendingFile() ? State.ERROR : State.DISABLED;
                return keys.exists() ? State.ENABLED : State.ERROR;
            } catch (Exception failure) { return State.ERROR; }
        }
    }

    public Result create(char[] pin) {
        synchronized (LOCK) {
            if (!valid(pin)) return result(Code.INVALID);
            try {
                if (read() != null || keys.exists() || hasPendingFile()) return result(Code.ERROR);
                Record record = make(pin);
                write(record);
                return result(Code.OK);
            } catch (Exception failure) { return result(Code.ERROR); }
        }
    }

    public Result verify(char[] pin) {
        synchronized (LOCK) { return verifyLocked(pin); }
    }

    public Result change(char[] oldPin, char[] newPin) {
        synchronized (LOCK) {
            if (!valid(newPin)) return result(Code.INVALID);
            Result verified = verifyLocked(oldPin);
            if (verified.code != Code.OK) return verified;
            try { write(make(newPin)); return result(Code.OK); }
            catch (Exception failure) { return result(Code.ERROR); }
        }
    }

    public Result disable(char[] pin) {
        synchronized (LOCK) {
            Result verified = verifyLocked(pin);
            if (verified.code != Code.OK) return verified;
            file.delete();
            if (hasFile() || hasPendingFile()) return result(Code.ERROR);
            try { keys.delete(); return keys.exists() ? result(Code.ERROR) : result(Code.OK); }
            catch (Exception failure) { return result(Code.ERROR); }
        }
    }

    private Result verifyLocked(char[] pin) {
        if (!valid(pin)) return result(Code.INVALID);
        try {
            Record record = read();
            if (record == null) return result(keys.exists() || hasPendingFile() ? Code.ERROR : Code.NOT_CONFIGURED);
            if (!keys.exists()) return result(Code.ERROR);
            long wait = remaining(record);
            if (wait > 0) return new Result(Code.THROTTLED, wait);
            byte[] calculated = calculate(pin, record, false);
            boolean matched;
            try { matched = MessageDigest.isEqual(record.verifier, calculated); }
            finally { Arrays.fill(calculated, (byte) 0); }
            if (matched) {
                if (record.failures != 0 || record.untilWall != 0 || record.untilElapsed != 0) {
                    record.failures = 0; record.untilWall = record.untilElapsed = record.atElapsed = 0;
                    write(record);
                }
                return result(Code.OK);
            }
            record.failures = Math.min(20, record.failures + 1);
            long delay = record.failures < 5 ? 0 : Math.min(3_600_000L, 30_000L << Math.min(7, record.failures - 5));
            record.atElapsed = delay == 0 ? 0 : clock.elapsed();
            record.untilElapsed = delay == 0 ? 0 : safeAdd(record.atElapsed, delay);
            record.untilWall = delay == 0 ? 0 : safeAdd(clock.wall(), delay);
            write(record); // Persist the attempt before returning: restarting cannot reset it.
            return delay > 0 ? new Result(Code.THROTTLED, delay) : result(Code.WRONG);
        } catch (Exception failure) { return result(Code.ERROR); }
    }

    private long remaining(Record r) {
        long wall = Math.max(0, r.untilWall - clock.wall());
        long elapsed = clock.elapsed();
        long monotonic = elapsed >= r.atElapsed ? Math.max(0, r.untilElapsed - elapsed) : 0;
        return Math.max(wall, monotonic);
    }
    private static long safeAdd(long time, long delay) { return time > Long.MAX_VALUE - delay ? Long.MAX_VALUE : time + delay; }
    private static Result result(Code code) { return new Result(code, 0); }
    private static boolean valid(char[] pin) {
        if (pin == null || pin.length < 4 || pin.length > 8) return false;
        for (char c : pin) if (c < '0' || c > '9') return false;
        return true;
    }

    private Record make(char[] pin) throws Exception {
        Record record = new Record(); record.salt = new byte[32]; random.nextBytes(record.salt);
        record.iterations = ITERATIONS;
        record.algorithm = algorithm();
        record.verifier = calculate(pin, record, true);
        return record;
    }
    private byte[] calculate(char[] pin, Record r, boolean create) throws Exception {
        byte[] derived = kdf.derive(pin, r.salt, r.algorithm, r.iterations);
        try { return keys.sign(derived, create); }
        finally { Arrays.fill(derived, (byte) 0); }
    }
    private static String algorithm() throws Exception {
        try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256"); return "PBKDF2WithHmacSHA256"; }
        catch (java.security.NoSuchAlgorithmException ignored) {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1"); return "PBKDF2WithHmacSHA1";
        }
    }
    static byte[] derive(char[] pin, byte[] salt, String algorithm, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pin, salt, iterations, 256);
        try { return SecretKeyFactory.getInstance(algorithm).generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }

    private boolean hasFile() { return base.exists() || new File(base.getPath() + ".bak").exists(); }
    private boolean hasPendingFile() { return new File(base.getPath() + ".new").exists(); }
    private Record read() throws Exception {
        File parent = base.getParentFile();
        if (parent == null || !parent.isDirectory() || !parent.canRead() || !parent.canWrite())
            throw new IllegalStateException();
        if (!hasFile()) return null;
        byte[] bytes;
        try (FileInputStream input = file.openRead()) {
            bytes = new byte[MAX_FILE + 1]; int count = 0, n;
            while (count < bytes.length && (n = input.read(bytes, count, bytes.length - count)) != -1) count += n;
            if (count > MAX_FILE) throw new IllegalStateException();
            bytes = Arrays.copyOf(bytes, count);
        }
        JSONObject data = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        Record r = new Record();
        if (data.getInt("version") != 1) throw new IllegalStateException();
        r.algorithm = data.getString("algorithm");
        if (!r.algorithm.equals("PBKDF2WithHmacSHA256") && !r.algorithm.equals("PBKDF2WithHmacSHA1")) throw new IllegalStateException();
        r.iterations = data.getInt("iterations");
        if (r.iterations < ITERATIONS || r.iterations > 1_000_000) throw new IllegalStateException();
        r.salt = Base64.decode(data.getString("salt"), Base64.NO_WRAP);
        r.verifier = Base64.decode(data.getString("verifier"), Base64.NO_WRAP);
        r.failures = data.getInt("failures"); r.untilWall = data.getLong("untilWall");
        r.untilElapsed = data.getLong("untilElapsed"); r.atElapsed = data.getLong("atElapsed");
        if (r.salt.length != 32 || r.verifier.length != 32 || r.failures < 0 || r.failures > 20
                || r.untilWall < 0 || r.untilElapsed < 0 || r.atElapsed < 0) throw new IllegalStateException();
        return r;
    }
    private void write(Record r) throws Exception {
        JSONObject data = new JSONObject();
        data.put("version", 1); data.put("algorithm", r.algorithm); data.put("iterations", r.iterations);
        data.put("salt", Base64.encodeToString(r.salt, Base64.NO_WRAP));
        data.put("verifier", Base64.encodeToString(r.verifier, Base64.NO_WRAP));
        data.put("failures", r.failures); data.put("untilWall", r.untilWall);
        data.put("untilElapsed", r.untilElapsed); data.put("atElapsed", r.atElapsed);
        FileOutputStream output = file.startWrite();
        try { output.write(data.toString().getBytes(StandardCharsets.UTF_8)); output.getFD().sync(); file.finishWrite(output); }
        catch (Exception failure) { file.failWrite(output); throw failure; }
    }
    private static final class Record {
        byte[] salt, verifier; String algorithm; int iterations, failures;
        long untilWall, untilElapsed, atElapsed;
    }
    private static final class AndroidKey implements KeyAccess {
        private KeyStore store() throws Exception { KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null); return store; }
        @Override public boolean exists() throws Exception { return store().containsAlias(ALIAS); }
        @Override public void delete() throws Exception { store().deleteEntry(ALIAS); }
        @Override public byte[] sign(byte[] input, boolean create) throws Exception {
            KeyStore store = store();
            SecretKey key = (SecretKey) store.getKey(ALIAS, null);
            if (key == null && create) {
                KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore");
                generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setDigests(KeyProperties.DIGEST_SHA256).build());
                key = generator.generateKey();
            }
            if (key == null) throw new IllegalStateException();
            Mac mac = Mac.getInstance("HmacSHA256"); mac.init(key); return mac.doFinal(input);
        }
    }
}
