package com.vktea.feed;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import com.vktea.auth.Session;
import com.vktea.pin.PinGuard;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import org.json.JSONObject;

/** Encrypted first-page snapshots, bound to account, feed and sort mode. */
public final class FeedDiskCache {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    static final long TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final byte[] MAGIC = {'V', 'K', 'N', 1};
    private static final String ALIAS = "vktea.feed.cache.v1";
    private static final Object KEYS = new Object();
    static final ExecutorService IO = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "feed-cache-io");
        thread.setDaemon(true);
        return thread;
    });
    interface KeyProvider { SecretKey key() throws Exception; }
    private final Context context;
    private final KeyProvider keys;

    FeedDiskCache(Context context) { this(context, FeedDiskCache::keystoreKey); }
    FeedDiskCache(Context context, KeyProvider keys) {
        this.context = context.getApplicationContext();
        this.keys = keys;
    }

    static void removeLegacy(Context context) {
        File[] files = context.getFilesDir().listFiles((dir, name) ->
                name.equals("feed_cache.json") || name.matches("feed_cache_[0-9a-f]{64}\\.json"));
        if (files != null) for (File file : files) if (file.isFile()) file.delete();
        File[] pending = context.getNoBackupFilesDir().listFiles((dir, name) ->
                name.startsWith("vktea-feed-pending-") && name.endsWith(".tmp"));
        if (pending != null) for (File file : pending) if (file.isFile()) file.delete();
    }

    /** Best-effort cleanup of snapshots created by older releases; never read them. */
    public static void scheduleLegacyCleanup(Context context) {
        Context application = context.getApplicationContext();
        IO.execute(() -> {
            removeLegacy(application);
            removeExpired(application, System.currentTimeMillis());
        });
    }

    static void removeExpired(Context context, long now) {
        File[] files = context.getNoBackupFilesDir().listFiles((dir, name) ->
                name.matches("feed-v1-[0-9a-f]{64}\\.bin"));
        if (files == null) return;
        for (File file : files) {
            long modified = file.lastModified();
            if (file.isFile() && modified > 0 && now >= modified && now - modified > TTL_MS)
                new AtomicFile(file).delete();
        }
    }

    static File file(Context context, String account, long list, boolean recent) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(aad(account, list, recent));
        StringBuilder hash = new StringBuilder();
        for (byte b : digest) {
            hash.append(Character.forDigit((b >>> 4) & 15, 16));
            hash.append(Character.forDigit(b & 15, 16));
        }
        return new File(context.getNoBackupFilesDir(), "feed-v1-" + hash + ".bin");
    }

    void write(String account, long generation, long epoch, long list, boolean recent, JSONObject response, long now) {
        if (!valid(account, generation, epoch) || now <= 0 || !validResponse(response)) return;
        AtomicFile target = null;
        FileOutputStream out = null;
        try {
            byte[] plain = new JSONObject().put("saved_at", now).put("data", response)
                    .toString().getBytes(StandardCharsets.UTF_8);
            if (plain.length > MAX_BYTES - 32) return;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keys.key());
            cipher.updateAAD(aad(account, list, recent));
            byte[] nonce = cipher.getIV();
            if (nonce == null || nonce.length != 12) return;
            byte[] ciphertext = cipher.doFinal(plain);
            if (!valid(account, generation, epoch)) return;
            target = new AtomicFile(file(context, account, list, recent));
            out = target.startWrite();
            out.write(MAGIC); out.write(nonce); out.write(ciphertext);
            AtomicFile committed = target;
            FileOutputStream stream = out;
            boolean[] done = {false};
            synchronized (Session.class) {
                PinGuard.commitIfAllowed(context, epoch, () -> {
                    if (validSession(account, generation)) {
                        committed.finishWrite(stream);
                        done[0] = true;
                    }
                });
            }
            if (!done[0]) target.failWrite(out);
            out = null;
        } catch (Exception ignored) {
            if (target != null && out != null) target.failWrite(out);
        }
    }

    JSONObject read(String account, long generation, long epoch, long list, boolean recent, long now) {
        if (!valid(account, generation, epoch)) return null;
        try {
            byte[] data;
            try (FileInputStream input = new AtomicFile(file(context, account, list, recent)).openRead();
                 ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[8192];
                int count, total = 0;
                while ((count = input.read(chunk)) != -1) {
                    total += count;
                    if (total > MAX_BYTES) return null;
                    buffer.write(chunk, 0, count);
                }
                data = buffer.toByteArray();
            }
            if (data.length < 32 || !Arrays.equals(MAGIC, Arrays.copyOf(data, MAGIC.length))) return null;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keys.key(), new GCMParameterSpec(128,
                    Arrays.copyOfRange(data, MAGIC.length, MAGIC.length + 12)));
            cipher.updateAAD(aad(account, list, recent));
            JSONObject root = new JSONObject(new String(cipher.doFinal(data, MAGIC.length + 12,
                    data.length - MAGIC.length - 12), StandardCharsets.UTF_8));
            long saved = root.optLong("saved_at", -1);
            JSONObject response = root.optJSONObject("data");
            if (saved <= 0 || now < saved || now - saved > TTL_MS || !validResponse(response)
                    || !valid(account, generation, epoch)) return null;
            return response;
        } catch (Exception ignored) { return null; }
    }

    private boolean valid(String account, long generation, long epoch) {
        return account != null && account.matches("[1-9][0-9]{0,18}")
                && validSession(account, generation) && PinGuard.operationAllowed(context, epoch);
    }
    private boolean validSession(String account, long generation) {
        Session.Snapshot current = Session.snapshot(context);
        return current.generation == generation && account.equals(current.userId)
                && current.token != null && !current.token.isEmpty();
    }
    private static boolean validResponse(JSONObject value) {
        JSONObject data = value == null ? null : value.optJSONObject("response");
        return data != null && data.optJSONArray("items") != null && data.optJSONArray("items").length() <= 100;
    }
    private static byte[] aad(String account, long list, boolean recent) {
        return ("vktea-feed-v1:" + account + ":" + list + ":" + recent).getBytes(StandardCharsets.UTF_8);
    }
    private static SecretKey keystoreKey() throws Exception {
        synchronized (KEYS) {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            java.security.Key key = store.getKey(ALIAS, null);
            if (key instanceof SecretKey) return (SecretKey) key;
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            return generator.generateKey();
        }
    }
}
