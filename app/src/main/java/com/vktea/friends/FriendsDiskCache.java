package com.vktea.friends;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import com.vktea.auth.Session;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONObject;

/** Account-bound authenticated encryption. No credentials, avatar URLs, or presence are serialized. */
public final class FriendsDiskCache {
    static final long TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_ROWS = 100_000;
    private static final int MAX_NAME = 512;
    private static final byte[] MAGIC = { 'V', 'K', 'F', 1 };
    private static final String ALIAS = "vktea.friends.cache.v1";
    private static final Object KEYS = new Object();
    // Disk operations are serialized separately: logout must not wait on slow disk or Keystore.
    private static final Object IO = new Object();
    private static final ExecutorService REVOCATIONS = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "friends-cache-revocation");
        thread.setDaemon(true);
        return thread;
    });
    private static long revision;
    private static long lastScheduledWrite;
    private static int pendingRevocations;
    private static boolean revocationFailed;
    private final Context context;
    private final KeyProvider keys;

    interface KeyProvider { SecretKey key() throws Exception; }
    interface KeyRevoker { void revoke() throws Exception; }

    FriendsDiskCache(Context context) { this(context, FriendsDiskCache::keystoreKey); }
    FriendsDiskCache(Context context, KeyProvider keys) {
        this.context = context.getApplicationContext(); this.keys = keys;
    }

    /** Called while Session's lock is held by logout/account switch. */
    public static void clear(Context context) {
        clear(context, FriendsDiskCache::revokeKey);
    }
    static void clear(Context context, KeyRevoker revoker) {
        Context application = context.getApplicationContext();
        synchronized (Session.class) {
            revision++;
            pendingRevocations++;
            try {
                REVOCATIONS.execute(() -> revokeSnapshot(application, revoker));
            } catch (RuntimeException ignored) {
                pendingRevocations--;
                revocationFailed = true; // Unknown deletion outcome must never reopen the cache.
            }
        }
    }

    private static void revokeSnapshot(Context context, KeyRevoker revoker) {
        boolean deleted = false, revoked = false;
        synchronized (IO) {
            try {
                File target = file(context);
                new AtomicFile(target).delete();
                deleted = !target.exists() && !new File(target.getPath() + ".bak").exists()
                        && !new File(target.getPath() + ".new").exists();
            } catch (RuntimeException ignored) { /* A successful key revocation is sufficient. */ }
            try { revoker.revoke(); revoked = true; }
            catch (Exception ignored) { /* A verified file deletion is sufficient. */ }
        }
        synchronized (Session.class) {
            pendingRevocations--;
            revocationFailed = !deleted && !revoked;
        }
    }

    private static boolean usable() { return pendingRevocations == 0 && !revocationFailed; }
    static boolean cleanupPending() { synchronized (Session.class) { return pendingRevocations != 0; } }
    static long revision() { synchronized (Session.class) { return revision; } }
    static final class WriteTicket {
        final long revision, sequence;
        WriteTicket(long revision, long sequence) { this.revision = revision; this.sequence = sequence; }
    }
    WriteTicket reserveWrite(String account, long generation) {
        synchronized (Session.class) {
            if (!usable() || !validAccount(account) || !sameSession(account, generation)) return null;
            return new WriteTicket(revision, ++lastScheduledWrite);
        }
    }

    FriendsSnapshotStore.Snapshot read(String account, long generation, long now) {
        if (!validAccount(account)) return null;
        synchronized (Session.class) {
            if (!usable() || !sameSession(account, generation)) return null;
        }
        try {
            byte[] bytes;
            long readRevision;
            synchronized (IO) {
                synchronized (Session.class) {
                    if (!usable() || !sameSession(account, generation)) return null;
                    readRevision = revision;
                }
                try (FileInputStream in = new AtomicFile(file(context)).openRead()) { bytes = readLimited(in); }
            }
            if (bytes.length < MAGIC.length + 12 + 16) return null;
            for (int i = 0; i < MAGIC.length; i++) if (bytes[i] != MAGIC[i]) return null;
            byte[] nonce = java.util.Arrays.copyOfRange(bytes, MAGIC.length, MAGIC.length + 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keys.key(), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad(account));
            byte[] clear = cipher.doFinal(bytes, MAGIC.length + 12, bytes.length - MAGIC.length - 12);
            JSONObject root = new JSONObject(new String(clear, StandardCharsets.UTF_8));
            long saved = root.optLong("saved_at", -1);
            if (saved <= 0 || now < saved || now - saved > TTL_MS) return null;
            JSONArray rows = root.getJSONArray("friends");
            if (rows.length() > MAX_ROWS) return null;
            ArrayList<Friend> friends = new ArrayList<>(rows.length());
            java.util.HashSet<Long> ids = new java.util.HashSet<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                long id = row.getLong("id");
                String first = row.getString("first"), last = row.getString("last");
                if (id <= 0 || !ids.add(id) || first.length() > MAX_NAME || last.length() > MAX_NAME) return null;
                friends.add(new Friend(id, first, last, "", false, false, 0, 0, ""));
            }
            synchronized (Session.class) {
                if (!usable() || readRevision != revision || !sameSession(account, generation)) return null;
            }
            return new FriendsSnapshotStore.Snapshot(Collections.unmodifiableList(friends), saved);
        } catch (Exception ignored) { return null; }
    }

    void write(String account, long generation, List<Friend> friends, long now) {
        WriteTicket ticket = reserveWrite(account, generation);
        if (ticket != null) write(account, generation, friends, now, ticket);
    }

    void write(String account, long generation, List<Friend> friends, long now, long expectedRevision) {
        WriteTicket next = reserveWrite(account, generation);
        if (next != null) write(account, generation, friends, now, new WriteTicket(expectedRevision, next.sequence));
    }

    void write(String account, long generation, List<Friend> friends, long now, WriteTicket ticket) {
        if (!validAccount(account) || friends == null || friends.size() > MAX_ROWS || now <= 0) return;
        synchronized (Session.class) {
            if (!usable() || revision != ticket.revision || lastScheduledWrite != ticket.sequence
                    || !sameSession(account, generation)) return;
        }
        try {
            JSONArray rows = new JSONArray();
            java.util.HashSet<Long> ids = new java.util.HashSet<>();
            long worstCaseBytes = 64;
            for (Friend friend : friends) {
                if (friend == null || friend.id <= 0 || !ids.add(friend.id)
                        || friend.firstName.length() > MAX_NAME || friend.lastName.length() > MAX_NAME) return;
                // JSON escaping can take six bytes per UTF-16 code unit. Bound before allocation.
                worstCaseBytes += 80L + 6L * (friend.firstName.length() + friend.lastName.length());
                if (worstCaseBytes > MAX_BYTES - MAGIC.length - 12 - 16) return;
                rows.put(new JSONObject().put("id", friend.id).put("first", friend.firstName).put("last", friend.lastName));
            }
            byte[] clear = new JSONObject().put("saved_at", now).put("friends", rows).toString().getBytes(StandardCharsets.UTF_8);
            if (clear.length > MAX_BYTES - MAGIC.length - 12 - 16) return;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keys.key());
            cipher.updateAAD(aad(account));
            byte[] nonce = cipher.getIV();
            if (nonce == null || nonce.length != 12) return;
            byte[] encrypted = cipher.doFinal(clear);
            synchronized (IO) {
                synchronized (Session.class) {
                    if (!usable() || revision != ticket.revision || lastScheduledWrite != ticket.sequence
                            || !sameSession(account, generation)) return;
                }
                AtomicFile target = new AtomicFile(file(context));
                FileOutputStream out = null;
                try {
                    out = target.startWrite();
                    out.write(MAGIC); out.write(nonce); out.write(encrypted);
                    target.finishWrite(out);
                } catch (Exception ignored) { if (out != null) target.failWrite(out); }
            }
        } catch (Exception ignored) { /* Online results remain usable if encrypted caching is unavailable. */ }
    }

    private boolean sameSession(String account, long generation) {
        Session.Snapshot now = Session.snapshot(context);
        return now.generation == generation && account.equals(now.userId) && now.token != null && !now.token.isEmpty();
    }
    private static boolean validAccount(String account) { return account != null && account.matches("[1-9][0-9]{0,18}"); }
    private static byte[] aad(String account) { return ("vktea-friends-v1:" + account).getBytes(StandardCharsets.UTF_8); }
    private static File file(Context context) {
        File directory = context.getNoBackupFilesDir();
        if (directory == null) throw new IllegalStateException("No private storage");
        return new File(directory, "friends-v1.bin");
    }
    private static byte[] readLimited(FileInputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count, total = 0;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > MAX_BYTES) throw new java.io.IOException("Snapshot too large");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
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
    private static void revokeKey() throws Exception {
        synchronized (KEYS) {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (store.containsAlias(ALIAS)) store.deleteEntry(ALIAS);
        }
    }
}
