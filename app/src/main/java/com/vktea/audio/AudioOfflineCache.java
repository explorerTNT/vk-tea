package com.vktea.audio;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.pin.PinGuard;
import com.vktea.audio.catalog.VkAudioError;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Explicit, bounded, account-scoped offline storage for complete direct audio files. */
@UnstableApi
public final class AudioOfflineCache {
    private static final long MAX_TRACK = 128L * 1024 * 1024;
    private static final long MAX_TOTAL = 512L * 1024 * 1024;
    private static final Object LOCK = new Object();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build();
    @Nullable private static Job job;
    @Nullable private static BatchReservation batchReservation;
    private static int transfers;
    private static boolean cleaning, retirementQueued;
    private static long retirementEvents;
    private static final Map<String, Integer> leases = new HashMap<>();
    private static final Map<String, Integer> trackLeases = new HashMap<>();
    private static final Map<String, Integer> transferTracks = new HashMap<>();
    interface AccountCleaner { boolean delete(Context context, String accountHash); }
    interface ChildCleaner { boolean delete(File child); }
    interface RepositoryFactory { VkAudioRepository create(Context context); }
    private static volatile RepositoryFactory repositoryFactory = VkAudioRepository::create;
    private static volatile AccountCleaner accountCleaner = AudioCacheTreeCleaner::deleteAccount;
    private static volatile ChildCleaner childCleaner = AudioCacheTreeCleaner::deleteChild;
    static void setAccountCleanerForTests(@Nullable AccountCleaner value) {
        accountCleaner = value == null ? AudioCacheTreeCleaner::deleteAccount : value;
    }
    static void setChildCleanerForTests(@Nullable ChildCleaner value) {
        childCleaner = value == null ? AudioCacheTreeCleaner::deleteChild : value;
    }
    static void setRepositoryFactoryForTests(@Nullable RepositoryFactory value) {
        repositoryFactory = value == null ? VkAudioRepository::create : value;
    }
    private AudioOfflineCache() {}

    private static final String CANCELLED = "cancelled";

    /** Short failure reason; signed CDN links and account data never become part of it. */
    private static final class Failure extends Exception {
        Failure(String reason) { super(reason); }
    }
    private static Failure fail(String reason) { return new Failure(reason); }

    public interface Callback { void onComplete(boolean success, String error); }
    public enum FailureReason { NONE, BUSY, STORAGE_FULL, RATE_LIMITED, AUTH, ACCESS, NETWORK, CANCELLED, UNAVAILABLE, INVALID, OTHER }
    /** Structured failure for queues; the original callback remains supported. */
    public interface DetailedCallback extends Callback {
        void onComplete(boolean success, FailureReason reason, String message);
        @Override default void onComplete(boolean success, String message) {
            onComplete(success, success ? FailureReason.NONE : FailureReason.OTHER, message);
        }
    }
    /** Cancellation is scoped to the exact job accepted by this call. */
    public interface DownloadRequest { void cancel(); }
    /** Exclusive write reservation for one batch; does not block cached playback. */
    public static final class BatchReservation implements AutoCloseable {
        private final android.app.Application app;
        private final String accountHash;
        private final long generation;
        private final long pinEpoch;
        private boolean closed;
        private BatchReservation(android.app.Application app, String accountHash, long generation, long pinEpoch) {
            this.app = app; this.accountHash = accountHash; this.generation = generation; this.pinEpoch = pinEpoch;
        }
        @Override public void close() {
            boolean released = false;
            synchronized (LOCK) {
                if (!closed) {
                    closed = true;
                    if (batchReservation == this) { batchReservation = null; released = true; }
                }
            }
            if (released) resumeRetired(app);
        }
    }
    public enum ClearResult { CLEARED, BUSY, SESSION_CHANGED, FAILED }
    public interface ClearCallback { void onComplete(ClearResult result); }

    public static void download(Context context, MediaItem item, Callback callback) {
        startDownload(context, item, callback);
    }

    /** Reserve the cache between tracks without blocking playback leases. */
    @Nullable public static BatchReservation reserveBatch(Context context, long expectedGeneration) {
        android.app.Application app = (android.app.Application) context.getApplicationContext();
        long pinEpoch = PinGuard.operationEpoch();
        synchronized (Session.class) {
            Session.Snapshot snapshot = Session.snapshot(app);
            if (snapshot.generation != expectedGeneration || snapshot.userId == null || snapshot.userId.isEmpty()
                    || snapshot.token == null || snapshot.token.isEmpty() || !PinGuard.operationAllowed(app, pinEpoch)) return null;
            String accountHash = hash(snapshot.userId);
            synchronized (LOCK) {
                if (batchReservation != null || job != null || transfers != 0 || cleaning
                        || Session.audioCleanupPending(app, accountHash)) return null;
                if (!PinGuard.operationAllowed(app, pinEpoch)) return null;
                batchReservation = new BatchReservation(app, accountHash, snapshot.generation, pinEpoch);
                return batchReservation;
            }
        }
    }

    /** Returns an identity-bound cancel handle, or null after reporting a synchronous refusal. */
    @Nullable public static DownloadRequest startDownload(Context context, MediaItem item, Callback callback) {
        return startDownload(context, item, callback, null);
    }

    /** If a batch owns the cache, only that exact reservation may start its next job. */
    @Nullable public static DownloadRequest startDownload(Context context, MediaItem item, Callback callback,
                                                          @Nullable BatchReservation owner) {
        android.app.Application app = (android.app.Application) context.getApplicationContext();
        long pinEpoch = PinGuard.operationEpoch();
        Job next;
        synchronized (Session.class) {
            Session.Snapshot snapshot = Session.snapshot(app);
            String account = snapshot.userId, token = snapshot.token;
            if (!VkAudioIds.isVk(item) || account == null || account.isEmpty() || token == null || token.isEmpty()
                    || !PinGuard.operationAllowed(app, pinEpoch)) {
                FailureReason reason = account == null || account.isEmpty() || token == null || token.isEmpty()
                        || !PinGuard.operationAllowed(app, pinEpoch)
                        ? FailureReason.AUTH : FailureReason.INVALID;
                complete(callback, false, reason, "Требуется действующая сессия и запись VK"); return null;
            }
            if (owner != null && (owner.generation != snapshot.generation || owner.pinEpoch != pinEpoch)) {
                complete(callback, false, FailureReason.AUTH, "Требуется действующая сессия и запись VK"); return null;
            }
            next = new Job(app, item, account, token, snapshot.generation, pinEpoch, callback);
            synchronized (LOCK) {
                if (batchReservation != owner || job != null || transfers != 0 || cleaning || trackLeaseCount(hash(account), item.mediaId) != 0
                        || Session.audioCleanupPending(app, hash(account))) {
                    boolean pending = Session.audioCleanupPending(app, hash(account));
                    if (pending) resumeRetired(app);
                    Log.w("VKTea", "audio offline save refused: job=" + (job != null) + " transfers=" + transfers
                            + " cleaning=" + cleaning + " trackLeases=" + trackLeaseCount(hash(account), item.mediaId)
                            + " cleanup=" + pending);
                    complete(callback, false, FailureReason.BUSY, "Дождитесь завершения работы с хранилищем"); return null;
                }
                job = next;
                progress = new Progress(0, -1, 0, 0);
            }
        }
        DownloadRequest handle = () -> {
            synchronized (LOCK) { if (job == next) cancelJob(next); }
        };
        synchronized (Session.class) {
            if (!active(next)) { finish(next, false, FailureReason.CANCELLED, "Загрузка отменена"); return handle; }
            try {
                next.repository = repositoryFactory.create(app);
                next.request = next.repository.getById(Collections.singletonList(AudioSources.apiId(app, item.mediaId)),
                        new VkAudioRepository.Callback<List<VkAudioTrack>>() {
                            @Override public void onSuccess(List<VkAudioTrack> tracks) {
                                if (!active(next)) { finish(next, false, FailureReason.CANCELLED, "Загрузка отменена"); return; }
                                VkAudioTrack selected = null;
                                for (VkAudioTrack track : tracks) if (item.mediaId.equals(track.mediaId())) { selected = track; break; }
                                if (selected == null || !selected.hasPlayableUrl()) {
                                    Log.w("VKTea", "audio offline save: track unavailable, tracks=" + tracks.size()
                                            + " available=" + (selected != null && selected.available)
                                            + " url=" + (selected != null && !selected.url.isEmpty()));
                                    finish(next, false, FailureReason.UNAVAILABLE, "Аудиозапись недоступна"); return;
                                }
                                String url = selected.url;
                                synchronized (LOCK) {
                                    if (!active(next) || cleaning) { finish(next, false, FailureReason.CANCELLED, "Загрузка отменена"); return; }
                                    transfers++;
                                    next.transferActive = true;
                                    String key = entryKey(hash(next.account), next.item.mediaId);
                                    transferTracks.put(key, transferTracks.containsKey(key) ? transferTracks.get(key) + 1 : 1);
                                    WORKER.execute(() -> transfer(next, url));
                                }
                            }
                            @Override public void onError(VkAudioError error) {
                                Log.w("VKTea", "audio offline save: audio.getById failed " + (error == null ? "unknown"
                                        : error.kind + " api=" + error.apiCode + " http=" + error.httpStatus));
                                FailureReason reason = error != null && (error.kind == VkAudioError.Kind.RATE_LIMITED || error.httpStatus == 429)
                                        ? FailureReason.RATE_LIMITED : error != null && (error.kind == VkAudioError.Kind.AUTH_REQUIRED || error.httpStatus == 401)
                                        ? FailureReason.AUTH : error != null && (error.kind == VkAudioError.Kind.ACCESS_DENIED || error.httpStatus == 403)
                                        ? FailureReason.ACCESS : error != null && error.kind == VkAudioError.Kind.NETWORK
                                        ? FailureReason.NETWORK : FailureReason.OTHER;
                                finish(next, false, reason, "Не удалось получить аудиозапись (" + (error == null ? "unknown" : error.kind) + ")");
                            }
                        });
            } catch (RuntimeException ignored) {
                // A failed factory or synchronous lookup must not keep the global job reserved.
                finish(next, false, FailureReason.OTHER, "Не удалось получить аудиозапись");
            }
        }
        return handle;
    }

    private static void transfer(Job task, String url) {
        File temp = null;
        File hlsTemp = null;
        HlsOfflineDownloader downloader = null;
        try {
            if (!active(task)) { finish(task, false, FailureReason.CANCELLED, "Загрузка отменена"); return; }
            File dir = directory(task.app, task.account);
            if (!dir.exists() && !dir.mkdirs()) throw fail("storage dir");
            // Restore an interrupted replacement before discarding unfinished work.
            synchronized (LOCK) { if (leaseCount(hash(task.account)) == 0) recoverReplacements(dir); }
            File[] stale = dir.listFiles((d, name) -> name.endsWith(".part") && !name.endsWith(".backup.part"));
            if (stale != null) for (File partial : stale) deleteTree(partial);
            temp = File.createTempFile("download-", ".part", dir);
            Call call = HTTP.newCall(new Request.Builder().url(url).header("User-Agent", VKApi.userAgent()).build());
            synchronized (LOCK) { if (!active(task)) throw fail(CANCELLED); task.call = call; }
            try (Response response = call.execute()) {
                if (response.body() == null) throw fail("http " + response.code() + " " + host(url));
                if (response.code() != 200) throw httpFailure(response, url);
                String type = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
                String path = Uri.parse(url).getPath();
                if (type.contains("text/html")) throw fail("html response");
                byte[] peek = response.peekBody(64).bytes();
                String prefix = new String(peek, StandardCharsets.UTF_8).replace("\ufeff", "").trim();
                boolean hls = type.contains("mpegurl") || prefix.startsWith("#EXTM3U")
                        || (path != null && path.toLowerCase(Locale.ROOT).endsWith(".m3u8"));
                Log.i("VKTea", "audio offline save: host=" + host(url) + " type=" + type + " hls=" + hls
                        + " declared=" + response.body().contentLength());
                if (hls) {
                    hlsTemp = File.createTempFile("hls-", ".part", dir);
                    if (!hlsTemp.delete() || !hlsTemp.mkdir()) throw fail("storage temp dir");
                    File initial = new File(hlsTemp, "initial.part");
                    copyResponse(task, response, url, initial, 1024 * 1024);
                    task.objectTotal = Math.max(1, streamObjects(initial)); task.report();
                    downloader = new HlsOfflineDownloader(
                            (address, destination, remaining) -> fetchHls(task, address, destination, remaining),
                            () -> active(task), hlsTemp, MAX_TRACK);
                    try { downloader.download(url, initial); }
                    catch (Failure reason) { throw reason; }
                    catch (IOException reason) { throw fail("HLS " + describe(reason)); }
                    if (treeBytes(hlsTemp) > MAX_TRACK) throw fail("hls exceeds limit");
                    synchronized (Session.class) { synchronized (LOCK) {
                        if (!active(task)) throw fail(CANCELLED);
                        File target = hlsDirectory(dir, task.item.mediaId);
                        long existing = treeBytes(target) + (audioFile(dir, task.item.mediaId).isFile() ? audioFile(dir, task.item.mediaId).length() : 0);
                        if (usedBytes(dir) - existing + treeBytes(hlsTemp) > MAX_TOTAL) {
                            finish(task, false, FailureReason.STORAGE_FULL, "Офлайн-хранилище заполнено (512 МБ)"); return;
                        }
                        File metaTemp = writeMetadata(dir, task.item);
                        try { publishAndFinish(task, dir, hlsTemp, metaTemp, true); }
                        finally { metaTemp.delete(); }
                    } }
                    Log.i("VKTea", "audio offline save: hls ok [" + downloader.summary() + "]");
                    return;
                }
                long declared = response.body().contentLength();
                if (declared > MAX_TRACK) { finish(task, false, "Файл превышает 128 МБ"); return; }
                task.expected = declared;
                task.bytes = 0;
                task.report();
                long total = 0;
                try (InputStream in = response.body().byteStream(); FileOutputStream out = new FileOutputStream(temp)) {
                    byte[] header = new byte[16];
                    int headerLength = 0, read;
                    while (headerLength < header.length && (read = in.read(header, headerLength, header.length - headerLength)) > 0) headerLength += read;
                    if (!supportedAudio(header, headerLength)) {
                        Log.w("VKTea", "audio offline save: unsupported header " + hex(header, headerLength));
                        finish(task, false, "Формат не поддерживает офлайн-сохранение"); return;
                    }
                    out.write(header, 0, headerLength);
                    total = headerLength;
                    task.bytes = total;
                    byte[] buffer = new byte[32768]; int n;
                    while ((n = in.read(buffer)) != -1) {
                        if (!active(task)) throw fail(CANCELLED);
                        total += n;
                        if (total > MAX_TRACK) { finish(task, false, "Файл превышает 128 МБ"); return; }
                        out.write(buffer, 0, n);
                        task.bytes = total;
                        if ((total & 0x7FFFF) < n) task.report();
                    }
                    out.getFD().sync();
                }
                if (total == 0) throw fail("empty file");
                if (declared >= 0 && declared != total) throw fail("length " + total + "/" + declared);
                synchronized (Session.class) { synchronized (LOCK) {
                    if (!active(task)) throw fail(CANCELLED);
                    File audio = audioFile(dir, task.item.mediaId);
                    long existing = (audio.isFile() ? audio.length() : 0) + treeBytes(hlsDirectory(dir, task.item.mediaId));
                    if (usedBytes(dir) - existing + total > MAX_TOTAL) {
                        finish(task, false, FailureReason.STORAGE_FULL, "Офлайн-хранилище заполнено (512 МБ)"); return;
                    }
                    File metaTemp = writeMetadata(dir, task.item);
                    try { publishAndFinish(task, dir, temp, metaTemp, false); }
                    finally { metaTemp.delete(); }
                } }
                Log.i("VKTea", "audio offline save: file ok bytes=" + total);
            }
        } catch (Exception failure) {
            String reason = describe(failure);
            if (CANCELLED.equals(reason)) finish(task, false, FailureReason.CANCELLED, "Загрузка отменена");
            else {
                // HLS summary carries tag and attribute names only.
                Log.w("VKTea", "audio offline save failed: " + reason + (downloader == null ? "" : " [" + downloader.summary() + "]"));
                finish(task, false, classifyTransferFailure(failure, reason), userReason(reason));
            }
        }
        finally {
            try {
                if (temp != null) temp.delete(); if (hlsTemp != null) deleteTree(hlsTemp);
            } finally {
                releaseTransfer(task);
                resumeRetired(task.app);
            }
        }
    }

    /** Publish and commit the successful outcome under the same lock as cancellation. */
    private static void publishAndFinish(Job task, File dir, File payload, File metadata, boolean hls) throws Exception {
        synchronized (LOCK) {
            if (!PinGuard.commitIfAllowed(task.app, task.pinEpoch, () -> {
                publish(dir, task.item.mediaId, payload, metadata, hls);
                finish(task, true, "Сохранено для прослушивания офлайн");
            })) throw fail(CANCELLED);
        }
    }

    /** A completion callback can start the next download; release the old transfer first. */
    private static void releaseTransfer(Job task) {
        String message;
        boolean success;
        FailureReason reason;
        synchronized (LOCK) {
            transfers--;
            String key = entryKey(hash(task.account), task.item.mediaId);
            Integer count = transferTracks.get(key);
            if (count == null || count <= 1) transferTracks.remove(key); else transferTracks.put(key, count - 1);
            task.transferActive = false;
            message = task.deferredMessage;
            success = task.deferredSuccess;
            reason = task.deferredReason;
            task.deferredMessage = null;
        }
        if (message != null) dispatchCompletion(task, success, reason, message);
    }

    /** Restore the previous complete entry if either publication rename fails. */
    private static void publish(File dir, String id, File payload, File metadata, boolean hls) throws Exception {
        File target = hls ? hlsDirectory(dir, id) : audioFile(dir, id);
        File other = hls ? audioFile(dir, id) : hlsDirectory(dir, id);
        File old = target.exists() ? target : other;
        File oldMeta = metadataFile(dir, id);
        File payloadBackup = new File(old.getPath() + ".backup.part");
        File metaBackup = new File(oldMeta.getPath() + ".backup.part");
        if (payloadBackup.exists() || metaBackup.exists()) throw fail("publish: backup exists");
        boolean movedOld = false, movedMeta = false, published = false;
        try {
            if (oldMeta.exists()) { if (!oldMeta.renameTo(metaBackup)) throw fail("publish: metadata backup"); movedMeta = true; }
            if (old.exists()) { if (!old.renameTo(payloadBackup)) throw fail("publish: payload backup"); movedOld = true; }
            if (!payload.renameTo(target)) throw fail("publish: payload");
            published = true;
            if (!metadata.renameTo(oldMeta)) throw fail("publish: metadata");
            if (deleteTree(payloadBackup)) metaBackup.delete();
        } catch (Exception failure) {
            if (published && !deleteTree(target)) throw failure;
            boolean restored = !movedOld || payloadBackup.renameTo(old);
            if (movedMeta && restored) metaBackup.renameTo(oldMeta);
            throw failure;
        }
    }

    /** Recover a replacement interrupted between the payload and metadata renames. */
    private static void recoverReplacements(File dir) {
        File[] backups = dir.listFiles((d, name) -> name.matches("[0-9a-f]{64}\\.json\\.backup\\.part"));
        if (backups == null) return;
        for (File metadataBackup : backups) {
            String name = metadataBackup.getName();
            String prefix = name.substring(0, 64);
            File metadata = new File(dir, prefix + ".json");
            File audio = new File(dir, prefix + ".audio"), hls = new File(dir, prefix + ".hls");
            File audioBackup = new File(audio.getPath() + ".backup.part");
            File hlsBackup = new File(hls.getPath() + ".backup.part");
            if (metadata.exists()) {
                if (deleteTree(audioBackup) && deleteTree(hlsBackup)) metadataBackup.delete();
                continue;
            }
            if (audioBackup.exists()) {
                if (!deleteTree(audio) || !deleteTree(hls) || !audioBackup.renameTo(audio)) continue;
            }
            if (hlsBackup.exists()) {
                if (!deleteTree(hls) || !deleteTree(audio) || !hlsBackup.renameTo(hls)) continue;
            }
            metadataBackup.renameTo(metadata);
        }
    }

    private static File writeMetadata(File dir, MediaItem item) throws Exception {
        JSONObject meta = new JSONObject();
        meta.put("id", item.mediaId);
        meta.put("title", str(item.mediaMetadata.title));
        meta.put("artist", str(item.mediaMetadata.artist));
        meta.put("duration", AudioUi.duration(item));
        File file = File.createTempFile("metadata-", ".part", dir);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(meta.toString().getBytes(StandardCharsets.UTF_8)); out.getFD().sync();
        }
        return file;
    }

    private static long fetchHls(Job task, String address, File destination, long remaining) throws Exception {
        Call call = HTTP.newCall(new Request.Builder().url(address).header("User-Agent", VKApi.userAgent()).build());
        synchronized (LOCK) { if (!active(task)) throw fail(CANCELLED); task.call = call; }
        try (Response response = call.execute()) { return copyResponse(task, response, address, destination, remaining); }
        finally { task.objects++; task.report(); }
    }

    private static long copyResponse(Job task, Response response, String url, File destination, long limit) throws Exception {
        if (response.body() == null) throw fail("http " + response.code() + " " + host(url));
        if (response.code() != 200) throw httpFailure(response, url);
        if (response.header("Content-Type", "").toLowerCase(Locale.ROOT).contains("text/html")) throw fail("html response");
        long declared = response.body().contentLength();
        if (declared > limit) throw fail("object exceeds limit");
        if (limit == MAX_TRACK) task.expected = declared;
        long total = 0;
        try (InputStream in = response.body().byteStream(); FileOutputStream out = new FileOutputStream(destination)) {
            byte[] buffer = new byte[32768]; int n;
            while ((n = in.read(buffer)) != -1) {
                if (!active(task)) throw fail(CANCELLED);
                total += n; if (total > limit) throw fail("object exceeds limit");
                task.bytes = total; if ((total & 0x7FFFF) < n) task.report();
                out.write(buffer, 0, n);
            }
            out.getFD().sync();
        }
        if (total == 0) throw fail("empty response");
        if (declared >= 0 && total != declared) throw fail("length " + total + "/" + declared);
        return total;
    }

    public static List<MediaItem> list(Context context) {
        String account = authorizedAccount(context);
        if (account == null) return Collections.emptyList();
        synchronized (LOCK) {
        if (cleaning || Session.audioCleanupPending(context, hash(account))) return Collections.emptyList();
        File dir = directory(context, account);
        synchronized (LOCK) { if (job == null && transfers == 0 && leaseCount(hash(account)) == 0) recoverReplacements(dir); }
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null) return Collections.emptyList();
        List<MediaItem> result = new ArrayList<>();
        for (File file : files) try {
            if (file.length() > 65536) continue;
            byte[] bytes = new byte[(int) file.length()];
            try (FileInputStream in = new FileInputStream(file)) {
                int pos = 0, n; while (pos < bytes.length && (n = in.read(bytes, pos, bytes.length - pos)) > 0) pos += n;
                if (pos != bytes.length) continue;
            }
            JSONObject meta = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            String id = meta.getString("id");
            if (VkAudioIds.apiId(id) == null || !file.equals(metadataFile(dir, id)) || localFile(dir, id) == null) continue;
            Bundle extras = new Bundle(); extras.putLong(AudioUi.EXTRA_DURATION_MS, Math.max(0, meta.optLong("duration")));
            result.add(new MediaItem.Builder().setMediaId(id).setMediaMetadata(new MediaMetadata.Builder()
                    .setTitle(meta.optString("title", "")).setArtist(meta.optString("artist", ""))
                    .setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setExtras(extras).build()).build());
        } catch (Exception ignored) { }
        return result;
        }
    }

    @Nullable public static File findFile(Context context, String id) {
        String account = authorizedAccount(context);
        if (account == null || VkAudioIds.apiId(id) == null) return null;
        File dir = directory(context, account);
        synchronized (LOCK) {
            if (cleaning || Session.audioCleanupPending(context, hash(account))) return null;
            if (job == null && transfers == 0 && leaseCount(hash(account)) == 0) recoverReplacements(dir);
            return metadataFile(dir, id).isFile() ? localFile(dir, id) : null;
        }
    }

    /** A cached source retains its account lease until Media3 releases all child sources. */
    @Nullable static PlaybackLease acquireFile(Context context, String id) {
        synchronized (Session.class) {
            String account = authorizedAccount(context);
            if (account == null || VkAudioIds.apiId(id) == null) return null;
            String accountHash = hash(account);
            synchronized (LOCK) {
                String key = entryKey(accountHash, id);
                if (cleaning || Session.audioCleanupPending(context, accountHash)
                        || job != null && account.equals(job.account) && id.equals(job.item.mediaId)
                        || transferTracks.containsKey(key)) return null;
                File dir = directory(context, account);
                if (leaseCount(accountHash) == 0) recoverReplacements(dir);
                File file = metadataFile(dir, id).isFile() ? localFile(dir, id) : null;
                if (file == null) return null;
                leases.put(accountHash, leaseCount(accountHash) + 1);
                trackLeases.put(key, trackLeases.containsKey(key) ? trackLeases.get(key) + 1 : 1);
                return new PlaybackLease(context.getApplicationContext(), accountHash, key, file);
            }
        }
    }

    static final class PlaybackLease implements AutoCloseable {
        final File file;
        private final Context context;
        private final String accountHash;
        private final String entryKey;
        private boolean closed;
        PlaybackLease(Context context, String accountHash, String entryKey, File file) {
            this.context = context; this.accountHash = accountHash; this.entryKey = entryKey; this.file = file;
        }
        @Override public void close() {
            synchronized (LOCK) {
                if (closed) return;
                closed = true;
                int count = leaseCount(accountHash);
                if (count <= 1) leases.remove(accountHash); else leases.put(accountHash, count - 1);
                Integer trackCount = trackLeases.get(entryKey);
                if (trackCount == null || trackCount <= 1) trackLeases.remove(entryKey);
                else trackLeases.put(entryKey, trackCount - 1);
            }
            resumeRetired(context);
        }
    }

    private static int leaseCount(String accountHash) {
        Integer count = leases.get(accountHash);
        return count == null ? 0 : count;
    }
    private static String entryKey(String accountHash, String id) { return accountHash + "/" + id; }
    private static int trackLeaseCount(String accountHash, String id) {
        Integer count = trackLeases.get(entryKey(accountHash, id));
        return count == null ? 0 : count;
    }

    /** One explicit user request, scoped to the session which opened the confirmation. */
    public static void clearCurrent(Context context, long expectedGeneration, ClearCallback callback) {
        Context app = context.getApplicationContext();
        synchronized (Session.class) {
            String account = authorizedAccount(app);
            if (expectedGeneration != Session.generation() || account == null) {
                MAIN.post(() -> callback.onComplete(ClearResult.SESSION_CHANGED)); return;
            }
            String accountHash = hash(account);
            synchronized (LOCK) {
                if (batchReservation != null || cleaning || job != null || transfers != 0 || leaseCount(accountHash) != 0
                        || Session.audioCleanupPending(app, accountHash)) {
                    if (Session.audioCleanupPending(app, accountHash)) resumeRetired(app);
                    MAIN.post(() -> callback.onComplete(ClearResult.BUSY)); return;
                }
                cleaning = true;
                WORKER.execute(() -> {
                    boolean deleted = false;
                    boolean valid;
                    synchronized (Session.class) {
                        valid = expectedGeneration == Session.generation()
                                && account.equals(authorizedAccount(app))
                                && !Session.audioCleanupPending(app, accountHash);
                    }
                    try { if (valid) deleted = accountCleaner.delete(app, accountHash); }
                    catch (RuntimeException ignored) { /* Fail closed. */ }
                    finally { synchronized (LOCK) { cleaning = false; } }
                    ClearResult result = !valid || expectedGeneration != Session.generation()
                            ? ClearResult.SESSION_CHANGED : deleted ? ClearResult.CLEARED : ClearResult.FAILED;
                    MAIN.post(() -> callback.onComplete(expectedGeneration == Session.generation()
                            ? result : ClearResult.SESSION_CHANGED));
                    resumeRetired(app);
                });
            }
        }
    }

    /** Retry persisted retirements after a session change, source release, worker exit or process restart. */
    public static void resumeRetired(Context context) {
        Context app = context.getApplicationContext();
        final long scheduledEvents;
        synchronized (LOCK) {
            retirementEvents++;
            if (retirementQueued) return;
            retirementQueued = true;
            scheduledEvents = retirementEvents;
        }
        WORKER.execute(() -> {
            boolean again;
            try {
                for (String accountHash : Session.pendingAudioCleanups(app)) {
                    if (Session.storageUnavailable()) break;
                    synchronized (LOCK) {
                        if (cleaning || transfers != 0 || leaseCount(accountHash) != 0
                                || batchReservation != null && accountHash.equals(batchReservation.accountHash)) continue;
                        cleaning = true;
                    }
                    boolean deleted = false;
                    try { deleted = accountCleaner.delete(app, accountHash); }
                    catch (RuntimeException ignored) { /* Keep the durable marker for a later retry. */ }
                    finally { synchronized (LOCK) { cleaning = false; } }
                    if (deleted) Session.finishAudioCleanup(app, accountHash);
                }
            } finally {
                synchronized (LOCK) {
                    retirementQueued = false;
                    again = retirementEvents != scheduledEvents;
                }
            }
            if (again) resumeRetired(app);
        });
    }
    public static boolean isSaved(Context context, String id) { return findFile(context, id) != null; }
    public static boolean isDownloading(String id) { synchronized (LOCK) { return job != null && job.item.mediaId.equals(id); } }
    public static void cancel(String id) { synchronized (LOCK) { if (job != null && job.item.mediaId.equals(id)) cancelJob(job); } }
    public static void cancel(String id, long expectedGeneration) {
        synchronized (Session.class) {
            if (expectedGeneration != Session.generation()) return;
            synchronized (LOCK) {
                if (job != null && job.generation == expectedGeneration && job.item.mediaId.equals(id)) cancelJob(job);
            }
        }
    }
    public static void cancelAll() { synchronized (LOCK) { if (job != null) cancelJob(job); } }
    public static void remove(Context context, String id, long expectedGeneration, ClearCallback callback) {
        Context app = context.getApplicationContext();
        long pinEpoch = PinGuard.operationEpoch();
        String account;
        synchronized (Session.class) {
            account = authorizedAccount(app);
            synchronized (LOCK) {
                if (expectedGeneration != Session.generation() || account == null || VkAudioIds.apiId(id) == null
                        || !PinGuard.operationAllowed(app, pinEpoch)) {
                    MAIN.post(() -> callback.onComplete(ClearResult.SESSION_CHANGED)); return;
                }
                if (batchReservation != null || cleaning || job != null || transfers != 0 || trackLeaseCount(hash(account), id) != 0
                        || Session.audioCleanupPending(app, hash(account))) {
                    if (Session.audioCleanupPending(app, hash(account))) resumeRetired(app);
                    MAIN.post(() -> callback.onComplete(ClearResult.BUSY)); return;
                }
                cleaning = true;
            }
        }
        WORKER.execute(() -> {
            boolean[] valid = {false}, deleted = {false};
            try {
                synchronized (Session.class) {
                    valid[0] = expectedGeneration == Session.generation() && account.equals(authorizedAccount(app))
                            && !Session.audioCleanupPending(app, hash(account));
                    if (valid[0]) valid[0] = PinGuard.commitIfAllowed(app, pinEpoch, () -> {
                        File dir = directory(app, account);
                        // Do not guess which side of an interrupted replacement is authoritative.
                        if (!new File(metadataFile(dir, id).getPath() + ".backup.part").exists()
                                && !new File(audioFile(dir, id).getPath() + ".backup.part").exists()
                                && !new File(hlsDirectory(dir, id).getPath() + ".backup.part").exists()
                                && AudioCacheTreeCleaner.validateChild(audioFile(dir, id))
                                && AudioCacheTreeCleaner.validateChild(hlsDirectory(dir, id))
                                && AudioCacheTreeCleaner.validateChild(metadataFile(dir, id))) {
                            deleted[0] = AudioCacheTreeCleaner.deleteChild(audioFile(dir, id))
                                    && AudioCacheTreeCleaner.deleteChild(hlsDirectory(dir, id))
                                    && AudioCacheTreeCleaner.deleteChild(metadataFile(dir, id));
                        }
                    });
                }
            } catch (Exception ignored) { /* Fail closed. */ }
            finally { synchronized (LOCK) { cleaning = false; } }
            ClearResult result = !valid[0] || expectedGeneration != Session.generation()
                    ? ClearResult.SESSION_CHANGED : deleted[0] ? ClearResult.CLEARED : ClearResult.FAILED;
            MAIN.post(() -> callback.onComplete(expectedGeneration == Session.generation()
                    && PinGuard.operationAllowed(app, pinEpoch) ? result : ClearResult.SESSION_CHANGED));
            resumeRetired(app);
        });
    }
    /** Test cleanup only; application flows always retire exactly one account. */
    @androidx.annotation.VisibleForTesting
    static void clearAll(Context context) {
        synchronized (LOCK) {
            if (batchReservation != null || job != null || transfers != 0 || cleaning || !leases.isEmpty()) return;
            cleaning = true;
        }
        try {
            File root = new File(context.getNoBackupFilesDir(), "offline_audio");
            String[] names = root.list();
            if (names != null) for (String name : names) {
                if (name.matches("[0-9a-f]{64}")) AudioCacheTreeCleaner.deleteAccount(context, name);
            }
        } finally {
            synchronized (LOCK) { cleaning = false; }
        }
    }
    private static boolean deleteTree(File f) { return childCleaner.delete(f); }
    private static void cancelJob(Job task) {
        task.cancelled = true;
        if (task.request != null) task.request.cancel();
        if (task.call != null) task.call.cancel();
        finish(task, false, FailureReason.CANCELLED, "Загрузка отменена");
    }
    private static boolean active(Job task) {
        synchronized (LOCK) { return job == task && !task.cancelled && task.account.equals(Session.getUserId(task.app))
                && task.token.equals(Session.getToken(task.app)) && task.generation == Session.generation()
                && PinGuard.operationAllowed(task.app, task.pinEpoch)
                && !Session.audioCleanupPending(task.app, hash(task.account)); }
    }
    private static void finish(Job task, boolean success, String message) {
        finish(task, success, success ? FailureReason.NONE : FailureReason.OTHER, message);
    }
    private static void finish(Job task, boolean success, FailureReason reason, String message) {
        synchronized (LOCK) {
            if (job != task) return;
            job = null;
            progress = null;
            if (task.repository != null) try { task.repository.close(); }
            catch (RuntimeException ignored) { /* Completion must still release the caller. */ }
            if (task.transferActive) {
                task.deferredSuccess = success;
                task.deferredReason = reason;
                task.deferredMessage = message;
                return;
            }
        }
        dispatchCompletion(task, success, reason, message);
    }
    private static void dispatchCompletion(Job task, boolean success, FailureReason reason, String message) {
        MAIN.post(() -> {
            if (task.generation == Session.generation() && PinGuard.operationAllowed(task.app, task.pinEpoch))
                complete(task.callback, success, reason, message);
        });
    }
    private static void complete(Callback callback, boolean success, FailureReason reason, String message) {
        if (callback instanceof DetailedCallback) ((DetailedCallback) callback).onComplete(success, reason, message);
        else callback.onComplete(success, message);
    }
    @Nullable private static String authorizedAccount(Context c) {
        String id = Session.getUserId(c); return Session.isAuthorized(c) && id != null && !id.isEmpty() ? id : null;
    }
    private static File directory(Context c, String account) { return new File(new File(c.getNoBackupFilesDir(), "offline_audio"), hash(account)); }
    private static File audioFile(File dir, String id) { return new File(dir, hash(id) + ".audio"); }
    private static File metadataFile(File dir, String id) { return new File(dir, hash(id) + ".json"); }
    private static File hlsDirectory(File dir, String id) { return new File(dir, hash(id) + ".hls"); }
    @Nullable private static File localFile(File dir, String id) {
        File audio = audioFile(dir, id);
        if (audio.isFile() && audio.length() > 0) return audio;
        File hls = hlsDirectory(dir, id);
        return HlsOfflineDownloader.valid(hls) ? new File(hls, "index.m3u8") : null;
    }
    private static long treeBytes(File file) {
        if (file.isFile()) return file.length();
        long size = 0; File[] files = file.listFiles();
        if (files != null) for (File child : files) size += treeBytes(child);
        return size;
    }
    private static long usedBytes(File dir) {
        long size = 0; File[] files = dir.listFiles((d, n) -> n.endsWith(".audio") || n.endsWith(".hls"));
        if (files != null) for (File f : files) size += treeBytes(f);
        return size;
    }
    static boolean supportedAudio(byte[] b, int n) {
        if (n < 4) return false;
        // Recognise common audio containers, not HTML, JSON, or HLS manifests,
        // even when the server labels them application/octet-stream.
        if (b[0] == 'I' && b[1] == 'D' && b[2] == '3') return true;
        if ((b[0] & 255) == 0xff && (b[1] & 0xe0) == 0xe0) return true; // MP3 / ADTS
        if (b[0] == 'O' && b[1] == 'g' && b[2] == 'g' && b[3] == 'S') return true;
        if (b[0] == 'f' && b[1] == 'L' && b[2] == 'a' && b[3] == 'C') return true;
        if (n >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'A' && b[10] == 'V' && b[11] == 'E') return true;
        return n >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p';
    }
    private static String str(@Nullable CharSequence value) { return value == null ? "" : value.toString(); }
    private static String host(String url) {
        String name = Uri.parse(url).getHost();
        return name == null || name.isEmpty() ? "?" : name;
    }
    private static Failure httpFailure(Response response, String url) {
        String reason = "http " + response.code() + " " + host(url), location = response.header("Location");
        return fail(location == null ? reason : reason + " -> " + host(location));
    }
    // The exact reason stays in the log; a toast only has room for two short lines.
    private static String userReason(String reason) {
        if (reason.startsWith("HLS")) return "Формат аудиопотока не поддерживается";
        if (reason.startsWith("http ")) return "Сервер вернул ошибку " + reason.substring(5).split(" ")[0];
        if (reason.equals("html response")) return "Сервер вернул страницу вместо файла";
        if (reason.startsWith("length ")) return "Файл загрузился не полностью";
        if (reason.startsWith("publish:") || reason.startsWith("storage")) return "Не удалось записать файл в хранилище";
        if (reason.equals("empty file") || reason.equals("empty response")) return "Сервер вернул пустой файл";
        if (reason.equals("hls exceeds limit")) return "Файл превышает 128 МБ";
        return "Не удалось скачать аудиозапись";
    }
    private static boolean isNetworkFailure(Throwable failure) {
        for (int i = 0; failure != null && i < 4; i++, failure = failure.getCause()) {
            if (failure instanceof java.net.SocketException || failure instanceof java.net.UnknownHostException
                    || failure instanceof java.io.InterruptedIOException || failure instanceof javax.net.ssl.SSLException) return true;
        }
        return false;
    }
    static FailureReason classifyTransferFailure(Exception failure, String reason) {
        String lower = reason.toLowerCase(Locale.ROOT);
        return lower.contains("enospc") || lower.contains("no space left on device")
                ? FailureReason.STORAGE_FULL : reason.startsWith("http 429 ") ? FailureReason.RATE_LIMITED
                : reason.startsWith("http 401 ") ? FailureReason.AUTH
                : reason.startsWith("http 403 ") ? FailureReason.UNAVAILABLE
                : isNetworkFailure(failure) ? FailureReason.NETWORK : FailureReason.OTHER;
    }
    /** Message without query strings: signed CDN links never reach the log or the toast. */
    private static String describe(Exception failure) {
        String reason = failure.getMessage();
        if (reason == null || reason.trim().isEmpty()) return failure.getClass().getSimpleName();
        int query = reason.indexOf('?');
        reason = query < 0 ? reason : reason.substring(0, query);
        if (reason.length() > 120) reason = reason.substring(0, 120);
        return failure instanceof Failure || failure instanceof IOException ? reason : failure.getClass().getSimpleName() + ": " + reason;
    }
    private static String hex(byte[] bytes, int length) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < length; i++) out.append(String.format(Locale.ROOT, "%02x", bytes[i] & 255));
        return out.toString();
    }
    private static String hash(String value) {
        try { byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(); for (byte b : hash) out.append(String.format(Locale.ROOT, "%02x", b & 255)); return out.toString();
        } catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }
    public static final class Progress {
        public final long bytes, total; public final int objects, objectTotal;
        Progress(long bytes, long total, int objects, int objectTotal) { this.bytes = bytes; this.total = total; this.objects = objects; this.objectTotal = objectTotal; }
        /** 0..1000, negative while the size is unknown. */
        public int permille() {
            if (objectTotal > 0) return (int) Math.min(1000, objects * 1000L / objectTotal);
            return total > 0 ? (int) Math.min(1000, bytes * 1000L / total) : -1;
        }
    }
    private static volatile Progress progress;
    /** Snapshot of the running save, null when idle. */
    @Nullable public static Progress progress() {
        synchronized (LOCK) {
            return job != null && PinGuard.operationAllowed(job.app, job.pinEpoch) ? progress : null;
        }
    }
    private static int streamObjects(File playlist) {
        int count = 0;
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(playlist), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) if (!line.isEmpty() && !line.startsWith("#")) count++;
        } catch (IOException ignored) { return 0; }
        return count;
    }
    private static final class Job {
        final android.app.Application app; final MediaItem item; final String account, token; final long generation, pinEpoch; final Callback callback;
        boolean cancelled; @Nullable VkAudioRepository repository; @Nullable VkAudioRepository.Request request; @Nullable Call call;
        // Guarded by LOCK. A transfer may finish or be cancelled before its worker has cleaned up.
        boolean transferActive, deferredSuccess; @Nullable String deferredMessage;
        FailureReason deferredReason = FailureReason.OTHER;
        volatile long bytes, expected = -1; volatile int objects, objectTotal;
        @androidx.annotation.VisibleForTesting
        Job(android.app.Application app, MediaItem item, String account, String token, long generation, Callback callback) {
            this(app, item, account, token, generation, PinGuard.operationEpoch(), callback);
        }
        Job(android.app.Application app, MediaItem item, String account, String token, long generation, long pinEpoch, Callback callback) { this.app = app; this.item = item; this.account = account; this.token = token; this.generation = generation; this.pinEpoch = pinEpoch; this.callback = callback; }
        void report() { synchronized (LOCK) {
            if (job == this && !cancelled && PinGuard.operationAllowed(app, pinEpoch))
                progress = new Progress(bytes, expected, objects, objectTotal);
        } }
    }
}
