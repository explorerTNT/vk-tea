package com.vktea.audio;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;

import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import com.vktea.audio.catalog.VkAudioError;
import com.vktea.audio.catalog.VkAudioRepository;
import com.vktea.audio.catalog.VkAudioTrack;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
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
    static final long MIN_FREE_BYTES = 16L * 1024 * 1024;
    interface FreeSpace { long bytes(File directory); }
    private static volatile FreeSpace freeSpace = File::getUsableSpace;
    static void setFreeSpaceForTests(@Nullable FreeSpace value) {
        freeSpace = value == null ? File::getUsableSpace : value;
    }
    private static final Object LOCK = new Object();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build();
    interface RepositoryFactory { VkAudioRepository create(Context context); }
    private static volatile RepositoryFactory repositoryFactory = VkAudioRepository::create;
    private static volatile OkHttpClient http = HTTP;
    @androidx.annotation.VisibleForTesting
    static void setTransportForTests(@Nullable RepositoryFactory repository, @Nullable OkHttpClient client) {
        repositoryFactory = repository == null ? VkAudioRepository::create : repository;
        http = client == null ? HTTP : client;
    }
    @Nullable private static Job job;
    private static int transfers;
    private static boolean cleaning, retirementQueued;
    private static long retirementEvents;
    private static final Map<String, Integer> leases = new HashMap<>();
    private static final Map<String, Integer> trackLeases = new HashMap<>();
    private static final Map<String, Integer> transferTracks = new HashMap<>();
    interface AccountCleaner { boolean delete(Context context, String accountHash); }
    interface ChildCleaner { boolean delete(File child); }
    private static volatile AccountCleaner accountCleaner = AudioCacheTreeCleaner::deleteAccount;
    private static volatile ChildCleaner childCleaner = AudioCacheTreeCleaner::deleteChild;
    static void setAccountCleanerForTests(@Nullable AccountCleaner value) {
        accountCleaner = value == null ? AudioCacheTreeCleaner::deleteAccount : value;
    }
    static void setChildCleanerForTests(@Nullable ChildCleaner value) {
        childCleaner = value == null ? AudioCacheTreeCleaner::deleteChild : value;
    }
    private AudioOfflineCache() {}

    public interface Callback { void onComplete(boolean success, String error); }
    public enum BatchOutcome { SUCCESS, UNAVAILABLE, SKIPPED_UNSUPPORTED, FAILURE }
    public interface BatchCallback { void onComplete(BatchOutcome outcome, String message); }
    public enum ClearResult { CLEARED, BUSY, SESSION_CHANGED, FAILED }
    public interface ClearCallback { void onComplete(ClearResult result); }

    /** A batch may cancel only the specific job it successfully started. */
    public interface DownloadRequest { void cancel(); }
    public enum BatchStartStatus { STARTED, ALREADY_SAVED, BUSY, INVALID }
    public static final class BatchStart {
        public final BatchStartStatus status;
        @Nullable public final DownloadRequest request;
        private BatchStart(BatchStartStatus status, @Nullable DownloadRequest request) {
            this.status = status; this.request = request;
        }
    }

    /** Atomically skips complete entries; failures to start never invoke the callback. */
    public static BatchStart startForBatch(Context context, MediaItem item, long expectedGeneration, Callback callback) {
        return startBatch(context, item, expectedGeneration, callback, null);
    }

    /** Like startForBatch, but distinguishes an unavailable track from an uncertain failure. */
    public static BatchStart startForLibrary(Context context, MediaItem item, long expectedGeneration, BatchCallback callback) {
        if (callback == null) throw new IllegalArgumentException("callback");
        return startBatch(context, item, expectedGeneration, null, callback);
    }

    private static BatchStart startBatch(Context context, MediaItem item, long expectedGeneration,
                                         @Nullable Callback callback, @Nullable BatchCallback batchCallback) {
        android.app.Application app = (android.app.Application) context.getApplicationContext();
        Job next;
        synchronized (Session.class) {
            Session.Snapshot snapshot = Session.snapshot(app);
            String account = snapshot.userId, token = snapshot.token;
            if (snapshot.generation != expectedGeneration || !VkAudioIds.isVk(item)
                    || account == null || account.isEmpty() || token == null || token.isEmpty())
                return new BatchStart(BatchStartStatus.INVALID, null);
            next = new Job(app, item, account, token, snapshot.generation, callback, batchCallback);
            synchronized (LOCK) {
                String accountHash = hash(account);
                if (job != null || transfers != 0 || cleaning || trackLeaseCount(accountHash, item.mediaId) != 0
                        || Session.audioCleanupPending(app, accountHash))
                    return new BatchStart(BatchStartStatus.BUSY, null);
                File dir = directory(app, account);
                if (leaseCount(accountHash) == 0) recoverReplacements(dir);
                if (metadataFile(dir, item.mediaId).isFile() && localFile(dir, item.mediaId) != null)
                    return new BatchStart(BatchStartStatus.ALREADY_SAVED, null);
                job = next;
            }
        }
        startJob(next);
        return new BatchStart(BatchStartStatus.STARTED, () -> {
            synchronized (LOCK) { if (job == next) cancelJob(next); }
        });
    }

    public static void download(Context context, MediaItem item, Callback callback) {
        android.app.Application app = (android.app.Application) context.getApplicationContext();
        Job next;
        synchronized (Session.class) {
            Session.Snapshot snapshot = Session.snapshot(app);
            String account = snapshot.userId, token = snapshot.token;
            if (!VkAudioIds.isVk(item) || account == null || account.isEmpty() || token == null || token.isEmpty()) {
                callback.onComplete(false, "Требуется действующая сессия и запись VK"); return;
            }
            next = new Job(app, item, account, token, snapshot.generation, callback);
            synchronized (LOCK) {
                if (job != null || transfers != 0 || cleaning || trackLeaseCount(hash(account), item.mediaId) != 0
                        || Session.audioCleanupPending(app, hash(account))) {
                    if (Session.audioCleanupPending(app, hash(account))) resumeRetired(app);
                    callback.onComplete(false, "Дождитесь завершения работы с хранилищем"); return;
                }
                job = next;
            }
        }
        startJob(next);
    }

    private static void startJob(Job next) {
        MediaItem item = next.item;
        android.app.Application app = next.app;
        synchronized (Session.class) {
        if (!active(next)) { finish(next, false, "Загрузка отменена"); return; }
        try {
            next.repository = repositoryFactory.create(app);
            next.request = next.repository.getById(Collections.singletonList(AudioSources.apiId(app, item.mediaId)),
                new VkAudioRepository.Callback<List<VkAudioTrack>>() {
                    @Override public void onSuccess(List<VkAudioTrack> tracks) {
                        if (!active(next)) { finish(next, false, "Загрузка отменена"); return; }
                        VkAudioTrack selected = null;
                        for (VkAudioTrack track : tracks) if (item.mediaId.equals(track.mediaId())) { selected = track; break; }
                        if (selected == null || !selected.hasPlayableUrl()) {
                            synchronized (LOCK) {
                                if (active(next)) next.unavailable = true;
                                finish(next, false, "Аудиозапись недоступна");
                            }
                            return;
                        }
                        String url = selected.url;
                        synchronized (LOCK) {
                            if (!active(next) || cleaning) { finish(next, false, "Загрузка отменена"); return; }
                            transfers++;
                            next.workerActive = true;
                            String key = entryKey(hash(next.account), next.item.mediaId);
                            transferTracks.put(key, transferTracks.containsKey(key) ? transferTracks.get(key) + 1 : 1);
                            WORKER.execute(() -> transfer(next, url));
                        }
                    }
                    @Override public void onError(VkAudioError ignored) { finish(next, false, "Не удалось получить аудиозапись"); }
                });
        } catch (RuntimeException ignored) {
            // Provider exception text may contain a signed URL; never expose or log it.
            finish(next, false, "Не удалось получить аудиозапись");
        }
        }
    }

    private static void transfer(Job task, String url) {
        File temp = null;
        File hlsTemp = null;
        try {
            if (!active(task)) { finish(task, false, "Загрузка отменена"); return; }
            File dir = directory(task.app, task.account);
            if (!dir.exists() && !dir.mkdirs()) throw new AudioOfflineFailure(AudioOfflineFailure.Reason.STORAGE);
            ensureSpace(dir, 0);
            // Restore an interrupted replacement before discarding unfinished work.
            synchronized (LOCK) { if (leaseCount(hash(task.account)) == 0) recoverReplacements(dir); }
            File[] stale = dir.listFiles((d, name) -> name.endsWith(".part") && !name.endsWith(".backup.part"));
            if (stale != null) for (File partial : stale) deleteTree(partial);
            temp = createTempFile("download-", dir);
            Call call = http.newCall(new Request.Builder().url(url).header("User-Agent", VKApi.userAgent()).build());
            synchronized (LOCK) { if (!active(task)) throw new Exception(); task.call = call; }
            try (Response response = execute(call)) {
                validateResponse(response);
                String type = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
                String path = Uri.parse(url).getPath();
                byte[] peek;
                try { peek = response.peekBody(64).bytes(); }
                catch (IOException error) { throw AudioOfflineFailure.network(error); }
                String prefix = new String(peek, StandardCharsets.UTF_8).replace("\ufeff", "").trim();
                boolean hls = type.contains("mpegurl") || prefix.startsWith("#EXTM3U")
                        || (path != null && path.toLowerCase(Locale.ROOT).endsWith(".m3u8"));
                if (hls) {
                    hlsTemp = createTempFile("hls-", dir);
                    if (!hlsTemp.delete() || !hlsTemp.mkdir()) throw new AudioOfflineFailure(AudioOfflineFailure.Reason.STORAGE);
                    File initial = new File(hlsTemp, "initial.part");
                    copyResponse(task, response, initial, 1024 * 1024);
                    HlsOfflineDownloader downloader = new HlsOfflineDownloader(
                            (address, destination, remaining) -> fetchHls(task, address, destination, remaining),
                            () -> active(task), hlsTemp, MAX_TRACK);
                    downloader.download(url, initial);
                    if (treeBytes(hlsTemp) > MAX_TRACK) throw new AudioOfflineFailure(AudioOfflineFailure.Reason.LIMIT);
                    synchronized (LOCK) {
                        if (!active(task)) throw new Exception();
                        File metaTemp = writeMetadataSafely(dir, task.item);
                        try { publishSafely(dir, task.item.mediaId, hlsTemp, metaTemp, true); }
                        finally { metaTemp.delete(); }
                    }
                    finish(task, true, "Сохранено для прослушивания офлайн");
                    return;
                }
                long declared = response.body().contentLength();
                if (declared > MAX_TRACK) { finishUnsupported(task, "Файл превышает 128 МБ"); return; }
                ensureSpace(dir, Math.max(0, declared));
                long total = 0;
                try (InputStream in = response.body().byteStream(); FileOutputStream out = openOutput(temp)) {
                    byte[] header = new byte[16];
                    int headerLength = 0, read;
                    while (headerLength < header.length && (read = readNetwork(in, header, headerLength, header.length - headerLength)) > 0) headerLength += read;
                    if (!supportedAudio(header, headerLength)) {
                        throw new AudioOfflineFailure(AudioOfflineFailure.Reason.UNSUPPORTED_AUDIO);
                    }
                    ensureSpace(dir, headerLength);
                    writeStorage(out, header, headerLength);
                    total = headerLength;
                    byte[] buffer = new byte[32768]; int n;
                    while ((n = readNetwork(in, buffer, 0, buffer.length)) != -1) {
                        if (!active(task)) throw new Exception();
                        total += n;
                        if (total > MAX_TRACK) { finishUnsupported(task, "Файл превышает 128 МБ"); return; }
                        ensureSpace(dir, n);
                        writeStorage(out, buffer, n);
                    }
                    syncStorage(out);
                }
                if (total == 0 || (declared >= 0 && declared != total)) throw new AudioOfflineFailure(AudioOfflineFailure.Reason.RESPONSE);
                synchronized (LOCK) {
                    if (!active(task)) throw new Exception();
                    File metaTemp = writeMetadataSafely(dir, task.item);
                    try { publishSafely(dir, task.item.mediaId, temp, metaTemp, false); }
                    finally { metaTemp.delete(); }
                }
                finish(task, true, "Сохранено для прослушивания офлайн");
            }
        } catch (AudioOfflineFailure failure) {
            if (failure.reason == AudioOfflineFailure.Reason.HLS_UNSUPPORTED
                    || failure.reason == AudioOfflineFailure.Reason.HLS_PROTECTED) {
                finishUnsupported(task, failure.describe(task.app));
            } else {
                finish(task, false, failure.describe(task.app));
            }
        } catch (IOException ignored) {
            finish(task, false, task.app.getString(com.vktea.R.string.audio_offline_io_error));
        } catch (Exception ignored) {
            finish(task, false, task.app.getString(com.vktea.R.string.audio_offline_generic_error));
        }
        finally {
            try {
                if (temp != null) temp.delete();
                if (hlsTemp != null) deleteTree(hlsTemp);
            } finally {
                boolean completed;
                boolean success;
                String message;
                boolean notify;
                synchronized (LOCK) {
                    transfers--;
                    String key = entryKey(hash(task.account), task.item.mediaId);
                    Integer count = transferTracks.get(key);
                    if (count == null || count <= 1) transferTracks.remove(key); else transferTracks.put(key, count - 1);
                    task.workerActive = false;
                    completed = task.completionPending;
                    success = task.completionSuccess;
                    message = task.completionMessage;
                    notify = job == task;
                    if (notify) {
                        job = null;
                        closeRepository(task);
                    }
                }
                if (notify) deliver(task, completed && success,
                        completed ? message : task.app.getString(com.vktea.R.string.audio_offline_generic_error));
                resumeRetired(task.app);
            }
        }
    }

    /** Restore the previous complete entry if either publication rename fails. */
    private static void publish(File dir, String id, File payload, File metadata, boolean hls) throws Exception {
        File target = hls ? hlsDirectory(dir, id) : audioFile(dir, id);
        File other = hls ? audioFile(dir, id) : hlsDirectory(dir, id);
        File old = target.exists() ? target : other;
        File oldMeta = metadataFile(dir, id);
        File payloadBackup = new File(old.getPath() + ".backup.part");
        File metaBackup = new File(oldMeta.getPath() + ".backup.part");
        if (payloadBackup.exists() || metaBackup.exists()) throw new Exception();
        boolean movedOld = false, movedMeta = false, published = false;
        try {
            if (oldMeta.exists()) { if (!oldMeta.renameTo(metaBackup)) throw new Exception(); movedMeta = true; }
            if (old.exists()) { if (!old.renameTo(payloadBackup)) throw new Exception(); movedOld = true; }
            if (!payload.renameTo(target)) throw new Exception();
            published = true;
            if (!metadata.renameTo(oldMeta)) throw new Exception();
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
        Call call = http.newCall(new Request.Builder().url(address).header("User-Agent", VKApi.userAgent()).build());
        synchronized (LOCK) { if (!active(task)) throw new Exception(); task.call = call; }
        try (Response response = execute(call)) { return copyResponse(task, response, destination, remaining); }
    }

    private static long copyResponse(Job task, Response response, File destination, long limit) throws Exception {
        validateResponse(response);
        long declared = response.body().contentLength();
        if (declared > limit) throw new AudioOfflineFailure(AudioOfflineFailure.Reason.LIMIT);
        File parent = destination.getParentFile();
        if (parent == null) throw new AudioOfflineFailure(AudioOfflineFailure.Reason.STORAGE);
        ensureSpace(parent, Math.max(0, declared));
        long total = 0;
        try (InputStream in = response.body().byteStream(); FileOutputStream out = openOutput(destination)) {
            byte[] buffer = new byte[32768]; int n;
            while ((n = readNetwork(in, buffer, 0, buffer.length)) != -1) {
                if (!active(task)) throw new Exception();
                total += n; if (total > limit) throw new AudioOfflineFailure(AudioOfflineFailure.Reason.LIMIT);
                ensureSpace(parent, n);
                writeStorage(out, buffer, n);
            }
            syncStorage(out);
        }
        if (total == 0 || (declared >= 0 && total != declared)) throw new AudioOfflineFailure(AudioOfflineFailure.Reason.RESPONSE);
        return total;
    }

    static void validateResponse(Response response) throws AudioOfflineFailure {
        if (response.code() != 200) throw AudioOfflineFailure.http(response.code());
        if (response.body() == null || response.header("Content-Type", "").toLowerCase(Locale.ROOT).contains("text/html")) {
            throw new AudioOfflineFailure(AudioOfflineFailure.Reason.RESPONSE);
        }
    }

    private static Response execute(Call call) throws AudioOfflineFailure {
        try { return call.execute(); }
        catch (IOException error) { throw AudioOfflineFailure.network(error); }
    }

    private static int readNetwork(InputStream input, byte[] buffer, int offset, int length) throws AudioOfflineFailure {
        try { return input.read(buffer, offset, length); }
        catch (IOException error) { throw AudioOfflineFailure.network(error); }
    }

    private static File createTempFile(String prefix, File dir) throws AudioOfflineFailure {
        try { return File.createTempFile(prefix, ".part", dir); }
        catch (IOException error) { throw new AudioOfflineFailure(AudioOfflineFailure.Reason.STORAGE); }
    }

    private static FileOutputStream openOutput(File file) throws AudioOfflineFailure {
        try { return new FileOutputStream(file); }
        catch (IOException error) { throw new AudioOfflineFailure(AudioOfflineFailure.Reason.STORAGE); }
    }

    private static void writeStorage(FileOutputStream output, byte[] bytes, int length) throws AudioOfflineFailure {
        try { output.write(bytes, 0, length); }
        catch (IOException error) { throw new AudioOfflineFailure(AudioOfflineFailure.Reason.STORAGE); }
    }

    private static void ensureSpace(File directory, long bytes) throws AudioOfflineFailure {
        long available = freeSpace.bytes(directory);
        if (available < MIN_FREE_BYTES || bytes > available - MIN_FREE_BYTES)
            throw new AudioOfflineFailure(AudioOfflineFailure.Reason.NO_SPACE);
    }

    private static void syncStorage(FileOutputStream output) throws AudioOfflineFailure {
        try { output.getFD().sync(); }
        catch (IOException error) { throw new AudioOfflineFailure(AudioOfflineFailure.Reason.STORAGE); }
    }

    private static File writeMetadataSafely(File dir, MediaItem item) throws AudioOfflineFailure {
        try { return writeMetadata(dir, item); }
        catch (Exception ignored) { throw new AudioOfflineFailure(AudioOfflineFailure.Reason.STORAGE); }
    }

    private static void publishSafely(File dir, String id, File payload, File metadata, boolean hls)
            throws AudioOfflineFailure {
        try { publish(dir, id, payload, metadata, hls); }
        catch (Exception ignored) { throw new AudioOfflineFailure(AudioOfflineFailure.Reason.STORAGE); }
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
                if (cleaning || job != null || transfers != 0 || leaseCount(accountHash) != 0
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
                        if (cleaning || transfers != 0 || leaseCount(accountHash) != 0) continue;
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
    public static void cancelAll() { synchronized (LOCK) { if (job != null) cancelJob(job); } }
    public static void remove(Context context, String id, long expectedGeneration, ClearCallback callback) {
        Context app = context.getApplicationContext();
        String account;
        synchronized (Session.class) {
            account = authorizedAccount(app);
            synchronized (LOCK) {
                if (expectedGeneration != Session.generation() || account == null || VkAudioIds.apiId(id) == null) {
                    MAIN.post(() -> callback.onComplete(ClearResult.SESSION_CHANGED)); return;
                }
                if (cleaning || job != null || transfers != 0 || trackLeaseCount(hash(account), id) != 0
                        || Session.audioCleanupPending(app, hash(account))) {
                    if (Session.audioCleanupPending(app, hash(account))) resumeRetired(app);
                    MAIN.post(() -> callback.onComplete(ClearResult.BUSY)); return;
                }
                cleaning = true;
            }
        }
        WORKER.execute(() -> {
            boolean valid;
            synchronized (Session.class) {
                valid = expectedGeneration == Session.generation() && account.equals(authorizedAccount(app))
                        && !Session.audioCleanupPending(app, hash(account));
            }
            boolean deleted = false;
            try {
                if (valid) {
                    File dir = directory(app, account);
                    // Do not guess which side of an interrupted replacement is authoritative.
                    if (!new File(metadataFile(dir, id).getPath() + ".backup.part").exists()
                            && !new File(audioFile(dir, id).getPath() + ".backup.part").exists()
                            && !new File(hlsDirectory(dir, id).getPath() + ".backup.part").exists()
                            && AudioCacheTreeCleaner.validateChild(audioFile(dir, id))
                            && AudioCacheTreeCleaner.validateChild(hlsDirectory(dir, id))
                            && AudioCacheTreeCleaner.validateChild(metadataFile(dir, id))) {
                        deleted = AudioCacheTreeCleaner.deleteChild(audioFile(dir, id))
                                && AudioCacheTreeCleaner.deleteChild(hlsDirectory(dir, id))
                                && AudioCacheTreeCleaner.deleteChild(metadataFile(dir, id));
                    }
                }
            } catch (RuntimeException ignored) { /* Fail closed. */ }
            finally { synchronized (LOCK) { cleaning = false; } }
            ClearResult result = !valid || expectedGeneration != Session.generation()
                    ? ClearResult.SESSION_CHANGED : deleted ? ClearResult.CLEARED : ClearResult.FAILED;
            MAIN.post(() -> callback.onComplete(expectedGeneration == Session.generation() ? result : ClearResult.SESSION_CHANGED));
            resumeRetired(app);
        });
    }
    /** Test cleanup only; application flows always retire exactly one account. */
    @androidx.annotation.VisibleForTesting
    static void clearAll(Context context) {
        synchronized (LOCK) {
            if (job != null || transfers != 0 || cleaning || !leases.isEmpty()) return;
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
        finish(task, false, "Загрузка отменена");
    }
    private static boolean active(Job task) {
        synchronized (LOCK) { return job == task && !task.cancelled && task.account.equals(Session.getUserId(task.app))
                && task.token.equals(Session.getToken(task.app)) && task.generation == Session.generation()
                && !Session.audioCleanupPending(task.app, hash(task.account)); }
    }
    private static void finish(Job task, boolean success, String message) {
        synchronized (LOCK) {
            if (job != task) return;
            if (task.workerActive) {
                if (!task.completionPending) {
                    task.completionPending = true;
                    task.completionSuccess = success;
                    task.completionMessage = message;
                }
                return;
            }
            job = null;
            closeRepository(task);
        }
        deliver(task, success, message);
    }

    private static void closeRepository(Job task) {
        VkAudioRepository repository = task.repository;
        task.repository = null;
        if (repository != null) {
            try { repository.close(); }
            catch (RuntimeException ignored) { /* Ignore private provider details. */ }
        }
    }

    private static void finishUnsupported(Job task, String message) {
        synchronized (LOCK) {
            // Cancellation or a previous result must keep its original outcome.
            if (job == task && !task.cancelled && !task.completionPending) task.unsupported = true;
            finish(task, false, message);
        }
    }

    private static void deliver(Job task, boolean success, String message) {
        BatchOutcome outcome = success ? BatchOutcome.SUCCESS : task.unavailable ? BatchOutcome.UNAVAILABLE
                : task.unsupported ? BatchOutcome.SKIPPED_UNSUPPORTED : BatchOutcome.FAILURE;
        MAIN.post(() -> {
            if (task.generation != Session.generation()) return;
            if (task.batchCallback != null) task.batchCallback.onComplete(outcome, message);
            else if (task.callback != null) task.callback.onComplete(success, message);
        });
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
    private static String hash(String value) {
        try { byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(); for (byte b : hash) out.append(String.format(Locale.ROOT, "%02x", b & 255)); return out.toString();
        } catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }
    private static final class Job {
        final android.app.Application app; final MediaItem item; final String account, token; final long generation;
        @Nullable final Callback callback; @Nullable final BatchCallback batchCallback;
        boolean unavailable, unsupported;
        boolean cancelled; @Nullable VkAudioRepository repository; @Nullable VkAudioRepository.Request request; @Nullable Call call;
        boolean workerActive, completionPending, completionSuccess;
        String completionMessage = "";
        Job(android.app.Application app, MediaItem item, String account, String token, long generation, Callback callback) {
            this(app, item, account, token, generation, callback, null);
        }
        Job(android.app.Application app, MediaItem item, String account, String token, long generation,
            @Nullable Callback callback, @Nullable BatchCallback batchCallback) {
            this.app = app; this.item = item; this.account = account; this.token = token;
            this.generation = generation; this.callback = callback; this.batchCallback = batchCallback;
        }
    }
}
