package com.vktea.msg;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;

/** VK-only, bounded nonlogging transport. A confirmed selection is never retried. */
final class VkStickerRepository implements StickerRepository {
    interface Sessions { Credentials get(); }
    interface Clock { long now(); }

    /** In-memory only. Session generation changes on any credential change. */
    static final class CatalogCache {
        static final long TTL_MS = 3 * 60 * 1000L;
        private long generation, loadedAt;
        private String user = "", language = "";
        private List<StickerPack> packs;

        synchronized List<StickerPack> get(Credentials credentials, String locale, long now) {
            if (packs == null || credentials == null || credentials.user.isEmpty() || credentials.token.isEmpty()
                    || generation != credentials.generation || !user.equals(credentials.user)
                    || !language.equals(locale) || now < loadedAt || now - loadedAt >= TTL_MS) {
                clear();
                return null;
            }
            return packs;
        }

        synchronized void put(Credentials credentials, String locale, long now, List<StickerPack> value) {
            if (credentials == null || credentials.user.isEmpty() || credentials.token.isEmpty()
                    || value == null || value.isEmpty() || value.size() > 500) return;
            generation = credentials.generation; user = credentials.user; language = locale; loadedAt = now;
            packs = Collections.unmodifiableList(new ArrayList<>(value));
        }

        synchronized void clear() { packs = null; user = ""; language = ""; generation = 0; loadedAt = 0; }
        synchronized void clearIfDifferent(long currentGeneration) {
            if (packs != null && generation != currentGeneration) clear();
        }
    }
    private static final CatalogCache SHARED_CATALOG = new CatalogCache();
    private static final WarmupHub SHARED_WARMUP = new WarmupHub();
    static { Session.addChangeListener(() -> {
        synchronized (Session.class) {
            long current = Session.generation();
            SHARED_CATALOG.clearIfDifferent(current);
            SHARED_WARMUP.resetIfDifferent(current);
        }
    }); }

    /** Start at most one read-only warm-up for this session; no Activity is retained. */
    static void preload(Context context) {
        VkStickerRepository repository = new VkStickerRepository(context.getApplicationContext());
        if (!SHARED_WARMUP.start(repository)) repository.close();
    }

    /** Shares one warm-up with any panel opened before it finishes. */
    static final class WarmupHub {
        private long generation = Long.MIN_VALUE;
        private String user = "", language = "";
        private boolean attempted, active;
        private StickerError failure;
        private StickerDiagnostic diagnostic;
        private VkStickerRepository owner;
        private Request request;
        private final List<Operation<List<StickerPack>>> waiters = new ArrayList<>();

        boolean start(VkStickerRepository repository) {
            synchronized (Session.class) {
                Credentials current = repository.sessions.get();
                if (repository.closed || current == null || current.token.isEmpty() || current.user.isEmpty()) return false;
                if (attempted && generation == current.generation && user.equals(current.user)) return false;
                resetLocked();
                String locale = Locale.getDefault().getLanguage();
                if (repository.cache != null && repository.cache.get(current, locale, repository.clock.now()) != null) return false;
                generation = current.generation; user = current.user; language = locale;
                attempted = true; active = true; owner = repository;
                request = repository.loadNetwork(new Callback<List<StickerPack>>() {
                    @Override public void success(List<StickerPack> packs) { finish(repository, packs, null, null); }
                    @Override public void error(StickerError error) { error(error, null); }
                    @Override public void error(StickerError error, StickerDiagnostic details) { finish(repository, null, error, details); }
                }, current, locale);
                return true;
            }
        }

        Request join(VkStickerRepository repository, Callback<List<StickerPack>> callback,
                     Credentials current, String locale, boolean retry) {
            synchronized (Session.class) {
                // A caller can have captured credentials before a concurrent account change.
                // Such a caller must never cancel a newer session's in-flight warm-up.
                if (!attempted || current == null || !current.matches(repository.sessions.get())
                        || !locale.equals(Locale.getDefault().getLanguage())) return null;
                if (generation != current.generation || !user.equals(current.user) || !language.equals(locale)) {
                    resetLocked();
                    // This panel is about to perform the foreground load; do not launch a second
                    // background load if another chat becomes visible in the meantime.
                    generation = current.generation; user = current.user; language = locale; attempted = true;
                    return null;
                }
                if (!active && failure != null && retry) { failure = null; diagnostic = null; return null; }
                if (!active && failure == null) return null;
                Operation<List<StickerPack>> waiter = repository.new Operation<>(callback, current, true);
                repository.operations.add(waiter);
                if (active) {
                    waiters.add(waiter);
                    waiter.onCancel = () -> { synchronized (Session.class) { waiters.remove(waiter); } };
                }
                else waiter.deliver(null, failure, diagnostic);
                return waiter;
            }
        }

        private void finish(VkStickerRepository source, List<StickerPack> value, StickerError error, StickerDiagnostic details) {
            synchronized (Session.class) {
                if (!active || owner != source) return;
                active = false; failure = error; diagnostic = details; request = null; owner = null;
                for (Operation<List<StickerPack>> waiter : waiters) waiter.deliver(value, error, details);
                waiters.clear();
                source.close();
            }
        }
        void reset() { synchronized (Session.class) { resetLocked(); } }
        void resetIfDifferent(long currentGeneration) {
            synchronized (Session.class) { if (attempted && generation != currentGeneration) resetLocked(); }
        }
        private void resetLocked() {
            if (request != null) request.cancel();
            if (owner != null) owner.close();
            for (Operation<List<StickerPack>> waiter : waiters) waiter.deliver(null, StickerError.AUTH);
            waiters.clear(); request = null; owner = null; active = false; attempted = false;
            failure = null; diagnostic = null; generation = Long.MIN_VALUE; user = ""; language = "";
        }
    }
    static final class Credentials {
        final String token, secret, user;
        final long generation;
        Credentials(String token, String secret, String user, long generation) {
            this.token = clean(token); this.secret = clean(secret); this.user = clean(user); this.generation = generation;
        }
        boolean matches(Credentials other) {
            return other != null && generation == other.generation && token.equals(other.token)
                    && secret.equals(other.secret) && user.equals(other.user);
        }
        private static String clean(String value) { return value == null ? "" : value; }
    }
    private final OkHttpClient client;
    private final HttpUrl endpoint;
    private final Sessions sessions;
    private final CatalogCache cache;
    private final WarmupHub warmup;
    private final Clock clock;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Operation<?>> operations = ConcurrentHashMap.newKeySet();
    private Set<Long> allowed = Collections.emptySet();
    private Credentials loadedSession;
    private volatile boolean closed;

    VkStickerRepository(Context context) {
        this(new OkHttpClient(), HttpUrl.get("https://api.vk.com/"), () -> {
            Session.Snapshot s = Session.snapshot(context);
            return new Credentials(s.token, s.secret, s.userId, s.generation);
        }, SHARED_CATALOG, android.os.SystemClock::elapsedRealtime, SHARED_WARMUP);
    }
    VkStickerRepository(OkHttpClient original, HttpUrl endpoint, Sessions sessions) {
        this(original, endpoint, sessions, null, android.os.SystemClock::elapsedRealtime, null);
    }
    VkStickerRepository(OkHttpClient original, HttpUrl endpoint, Sessions sessions, CatalogCache cache, Clock clock) {
        this(original, endpoint, sessions, cache, clock, null);
    }
    VkStickerRepository(OkHttpClient original, HttpUrl endpoint, Sessions sessions, CatalogCache cache, Clock clock, WarmupHub warmup) {
        this.endpoint = endpoint; this.sessions = sessions;
        this.cache = cache; this.clock = clock; this.warmup = warmup;
        client = original.newBuilder().protocols(Collections.singletonList(Protocol.HTTP_1_1))
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS)
                .addNetworkInterceptor(chain -> {
                    Response response = chain.proceed(chain.request());
                    return response.code() == 503 ? response.newBuilder().header("Retry-After", "2147483647").build() : response;
                }).build();
    }

    @Override public Request load(Callback<List<StickerPack>> callback) {
        return load(callback, false);
    }
    @Override public Request retry(Callback<List<StickerPack>> callback) {
        return load(callback, true);
    }
    private Request load(Callback<List<StickerPack>> callback, boolean retry) {
        Credentials credentials = sessions.get();
        String language = Locale.getDefault().getLanguage();
        List<StickerPack> cached = cache == null || closed ? null
                : cache.get(credentials, language, clock.now());
        if (cached != null) {
            Operation<List<StickerPack>> operation = new Operation<>(callback, credentials, true);
            operations.add(operation);
            operation.deliver(cached, null);
            return operation;
        }
        if (warmup != null && !closed) {
            Request joined = warmup.join(this, callback, credentials, language, retry);
            if (joined != null) return joined;
        }
        return loadNetwork(callback, credentials, language);
    }
    private Request loadNetwork(Callback<List<StickerPack>> callback, Credentials credentials, String language) {
        CatalogRequest request = new CatalogRequest(callback, credentials, language);
        LinkedHashMap<String, String> args = new LinkedHashMap<>();
        args.put("type", "stickers"); args.put("merchant", "google");
        args.put("filters", "purchased,active,promoted,free,new"); args.put("func_v", "2");
        args.put("force_inapp", "0"); args.put("no_inapp", "1");
        request.active = execute("execute.getStickerProducts", args, false, request, VkStickerRepository::parse, true, request.session);
        return request;
    }

    private final class CatalogRequest implements Request, Callback<List<StickerPack>> {
        final Callback<List<StickerPack>> callback; final Credentials session; final String language;
        Request active; boolean canceled, fallbackUsed;
        CatalogRequest(Callback<List<StickerPack>> callback, Credentials session, String language) {
            this.callback = callback; this.session = session; this.language = language;
        }
        @Override public void cancel() { canceled = true; if (active != null) active.cancel(); }
        @Override public void success(List<StickerPack> value) {
            if (canceled || closed) return;
            // The legacy execute response may be successful but contain no usable packs.
            // Try the independently filtered public catalog once before presenting empty state.
            if (!fallbackUsed && value != null && value.isEmpty()) { fallback(); return; }
            if (cache != null && session != null && session.matches(sessions.get())
                    && language.equals(Locale.getDefault().getLanguage()))
                cache.put(session, language, clock.now(), value);
            callback.success(value);
        }
        @Override public void error(StickerError error) { error(error, null); }
        @Override public void error(StickerError error, StickerDiagnostic diagnostic) {
            if (canceled || closed) return;
            if (error != StickerError.METHOD_UNAVAILABLE || fallbackUsed) {
                callback.error(error == StickerError.METHOD_UNAVAILABLE ? StickerError.UNAVAILABLE : error, diagnostic); return;
            }
            fallback();
        }
        private void fallback() {
            fallbackUsed = true;
            LinkedHashMap<String, String> args = new LinkedHashMap<>();
            args.put("type", "stickers"); args.put("merchant", "google");
            args.put("filters", "purchased"); args.put("extended", "1");
            active = execute("store.getProducts", args, false, this, VkStickerRepository::parseProducts, true, session);
        }
    }

    @Override public Request send(long peerId, long stickerId, int randomId, Callback<Long> callback) {
        Credentials session = sessions.get();
        if (peerId == 0 || peerId == Long.MIN_VALUE || peerId == 2_000_000_000L || stickerId <= 0 || randomId == 0)
            return invalid(callback, StickerError.INVALID);
        if (loadedSession == null || !loadedSession.matches(session) || !allowed.contains(stickerId))
            return invalid(callback, StickerError.ACCESS);
        LinkedHashMap<String, String> args = new LinkedHashMap<>();
        if (peerId > 2_000_000_000L) args.put("chat_id", Long.toString(peerId - 2_000_000_000L));
        else args.put("peer_id", Long.toString(peerId));
        args.put("sticker_id", Long.toString(stickerId));
        args.put("random_id", Integer.toString(randomId));
        return execute("messages.send", args, true, callback, root -> {
            Object value = root.opt("response");
            if (!(value instanceof Number) || ((Number) value).longValue() <= 0) {
                throw new IllegalArgumentException();
            }
            return ((Number) value).longValue();
        }, false, session);
    }

    interface Parser<T> { T parse(JSONObject root) throws Exception; }
    private <T> Request invalid(Callback<T> callback, StickerError error) {
        Operation<T> operation = new Operation<>(callback, sessions.get(), false); operations.add(operation);
        operation.deliver(null, error); return operation;
    }
    private <T> Request execute(String method, LinkedHashMap<String, String> args, boolean post,
                                Callback<T> callback, Parser<T> parser, boolean installing, Credentials required) {
        Credentials snapshot = sessions.get();
        Operation<T> operation = new Operation<>(callback, snapshot, installing); operations.add(operation);
        if (closed) { operation.cancel(); return operation; }
        if (snapshot == null || snapshot.token.isEmpty() || snapshot.user.isEmpty()) { operation.deliver(null, StickerError.AUTH); return operation; }
        if (required != null && !required.matches(snapshot)) { operation.deliver(null, StickerError.AUTH); return operation; }
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("v", "5.82"); fields.put("lang", Locale.getDefault().getLanguage());
        fields.put("https", "1"); fields.put("access_token", snapshot.token); fields.putAll(args);
        if (!snapshot.secret.isEmpty()) fields.put("sig", signature(method, fields, snapshot.secret));
        HttpUrl.Builder url = endpoint.newBuilder().addPathSegments("method/" + method);
        FormBody.Builder form = new FormBody.Builder();
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            if (post) form.add(entry.getKey(), entry.getValue()); else url.addQueryParameter(entry.getKey(), entry.getValue());
        }
        final StickerDiagnostic.Endpoint diagnosticEndpoint = !installing ? null
                : method.equals("execute.getStickerProducts") ? StickerDiagnostic.Endpoint.EXECUTE : StickerDiagnostic.Endpoint.PRODUCTS;
        okhttp3.Request.Builder request = new okhttp3.Request.Builder().url(url.build()).header("User-Agent", VKApi.userAgent());
        if (post) request.post(form.build());
        operation.call = client.newCall(request.build());
        synchronized (Session.class) {
            if (closed || operation.canceled) { operation.cancel(); return operation; }
            if (!snapshot.matches(sessions.get())) { operation.deliver(null, StickerError.AUTH); return operation; }
            operation.call.enqueue(new okhttp3.Callback() {
            @Override public void onFailure(Call call, java.io.IOException ignored) {
                operation.deliver(null, post ? StickerError.UNCONFIRMED : StickerError.NETWORK,
                        diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.NETWORK, 0));
            }
            @Override public void onResponse(Call call, Response response) {
                try (Response received = response) {
                    if (!received.isSuccessful()) {
                        operation.deliver(null, received.code() == 429 ? StickerError.RATE_LIMITED
                                : post ? StickerError.UNCONFIRMED : StickerError.UNAVAILABLE,
                                diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.HTTP, received.code()));
                    } else if (received.body() == null) {
                        operation.deliver(null, post ? StickerError.UNCONFIRMED : StickerError.UNAVAILABLE,
                                diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.EMPTY_BODY, 0));
                    } else if (diagnosticEndpoint == StickerDiagnostic.Endpoint.PRODUCTS) {
                        StickerProductsReader.Result products = StickerProductsReader.read(received.body().byteStream());
                        if (products.errorCode != null) {
                            int code = products.errorCode;
                            operation.deliver(null, code == 5 || code == 17 || code == 25 ? StickerError.AUTH
                                    : code == 6 || code == 9 || code == 29 ? StickerError.RATE_LIMITED
                                    : code == 7 || code == 15 || code == 901 || code == 902 ? StickerError.ACCESS : StickerError.UNAVAILABLE,
                                    diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.API, code));
                        } else {
                            @SuppressWarnings("unchecked") T value = (T) products.packs;
                            operation.deliver(value, null);
                        }
                    } else if (received.body().source().request(4 * 1024 * 1024 + 1L)
                            && received.body().source().buffer().size() > 4 * 1024 * 1024) {
                        operation.deliver(null, post ? StickerError.UNCONFIRMED : StickerError.UNAVAILABLE,
                                diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.BODY_LIMIT, 0));
                    } else {
                        JSONObject root = new JSONObject(received.body().string());
                        JSONObject error = root.optJSONObject("error");
                        if (error == null) {
                            StickerError executeError = method.equals("execute.getStickerProducts")
                                    ? executeErrors(root.optJSONArray("execute_errors")) : null;
                            if (executeError != null) operation.deliver(null, executeError,
                                    diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.EXECUTE_API,
                                            executeErrorCode(root.optJSONArray("execute_errors"))));
                            else operation.deliver(parser.parse(root), null);
                        }
                        else {
                            int code = error.optInt("error_code", 0);
                            operation.deliver(null, method.equals("execute.getStickerProducts") && canFallback(code) ? StickerError.METHOD_UNAVAILABLE
                                    : code == 5 || code == 17 || code == 25 ? StickerError.AUTH
                                    : code == 6 || code == 9 || code == 29 ? StickerError.RATE_LIMITED
                                    : code == 7 || code == 15 || code == 901 || code == 902 ? StickerError.ACCESS : StickerError.UNAVAILABLE,
                                    diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.API, code));
                        }
                    }
                } catch (UnsupportedExecuteCatalog ignored) {
                    operation.deliver(null, StickerError.METHOD_UNAVAILABLE,
                            diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.RESPONSE_FORMAT, 0));
                } catch (StickerProductsReader.BodyLimitException ignored) {
                    operation.deliver(null, StickerError.UNAVAILABLE,
                            diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.BODY_LIMIT, 0));
                } catch (CatalogLimitException ignored) {
                    operation.deliver(null, StickerError.UNAVAILABLE,
                            diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.BODY_LIMIT, 0));
                } catch (android.util.MalformedJsonException ignored) {
                    operation.deliver(null, post ? StickerError.UNCONFIRMED : StickerError.UNAVAILABLE,
                            diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.RESPONSE_FORMAT, 0));
                } catch (java.io.EOFException ignored) {
                    operation.deliver(null, post ? StickerError.UNCONFIRMED : StickerError.UNAVAILABLE,
                            diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.RESPONSE_FORMAT, 0));
                } catch (java.io.IOException ignored) {
                    operation.deliver(null, post ? StickerError.UNCONFIRMED : StickerError.NETWORK,
                            diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.NETWORK, 0));
                } catch (Exception ignored) { operation.deliver(null, post ? StickerError.UNCONFIRMED : StickerError.UNAVAILABLE,
                        diagnostic(diagnosticEndpoint, StickerDiagnostic.Stage.RESPONSE_FORMAT, 0)); }
            }
            });
        }
        return operation;
    }

    /** A single alternative read is safe when this historical execute endpoint fails or is unavailable. */
    private static boolean canFallback(int code) { return code == 3 || code == 7 || code == 13 || code == 15 || code == 100; }

    private static final class UnsupportedExecuteCatalog extends IllegalArgumentException { }

    private static StickerError executeErrors(JSONArray errors) {
        if (errors == null || errors.length() == 0) return null;
        boolean eligible = true;
        for (int i = 0; i < errors.length(); i++) {
            JSONObject item = errors.optJSONObject(i);
            int code = item == null ? 0 : item.optInt("error_code", 0);
            if (code == 5 || code == 17 || code == 25) return StickerError.AUTH;
            if (code == 6 || code == 9 || code == 29) return StickerError.RATE_LIMITED;
            if (!canFallback(code)) eligible = false;
        }
        return eligible ? StickerError.METHOD_UNAVAILABLE : StickerError.UNAVAILABLE;
    }
    private static StickerDiagnostic diagnostic(StickerDiagnostic.Endpoint endpoint, StickerDiagnostic.Stage stage, int code) {
        return endpoint == null ? null : new StickerDiagnostic(endpoint, stage, code);
    }
    private static int executeErrorCode(JSONArray errors) {
        int first = 0;
        int blocking = 0;
        boolean foundBlocking = false;
        for (int i = 0; errors != null && i < errors.length(); i++) {
            JSONObject item = errors.optJSONObject(i);
            int code = item == null ? 0 : item.optInt("error_code", 0);
            if (first == 0) first = code;
            if (code == 5 || code == 17 || code == 25 || code == 6 || code == 9 || code == 29) return code;
            if (!foundBlocking && !canFallback(code)) { blocking = code; foundBlocking = true; }
        }
        return foundBlocking ? blocking : first;
    }
    private final class Operation<T> implements Request {
        final Callback<T> callback; final Credentials snapshot; final boolean installing;
        volatile Call call; volatile boolean canceled; volatile Runnable onCancel;
        Operation(Callback<T> callback, Credentials snapshot, boolean installing) { this.callback = callback; this.snapshot = snapshot; this.installing = installing; }
        @Override public void cancel() {
            canceled = true; if (call != null) call.cancel(); operations.remove(this);
            Runnable handler = onCancel; if (handler != null) handler.run();
        }
        void deliver(T value, StickerError error) { deliver(value, error, null); }
        void deliver(T value, StickerError error, StickerDiagnostic diagnostic) {
            main.post(() -> {
                operations.remove(this); if (closed || canceled) return;
                synchronized (Session.class) {
                    if (snapshot == null || !snapshot.matches(sessions.get())) { callback.error(StickerError.AUTH); return; }
                    if (error != null) { callback.error(error, diagnostic); return; }
                    if (installing) {
                        @SuppressWarnings("unchecked") List<StickerPack> packs = (List<StickerPack>) value;
                        Set<Long> ids = new HashSet<>(); for (StickerPack pack : packs) for (StickerItem sticker : pack.stickers) ids.add(sticker.id);
                        allowed = Collections.unmodifiableSet(ids); loadedSession = snapshot;
                    }
                    callback.success(value);
                }
            });
        }
    }
    @Override public void close() { closed = true; for (Operation<?> operation : operations) operation.cancel(); allowed = Collections.emptySet(); loadedSession = null; }

    static List<StickerPack> parse(JSONObject root) throws Exception {
        if (root != null && root.optJSONArray("execute_errors") != null
                && root.optJSONArray("execute_errors").length() > 0) throw new IllegalArgumentException();
        JSONObject data = root == null ? null : root.optJSONObject("response");
        if (data == null) throw new UnsupportedExecuteCatalog();
        Object raw = data.opt("stickers");
        JSONArray rows = raw instanceof JSONObject ? ((JSONObject) raw).optJSONArray("items") : raw instanceof JSONArray ? (JSONArray) raw : null;
        if (rows == null) throw new UnsupportedExecuteCatalog();
        return parseRows(rows, false);
    }
    static List<StickerPack> parseProducts(JSONObject root) throws Exception {
        JSONObject data = root == null ? null : root.optJSONObject("response");
        return parseRows(data == null ? null : data.optJSONArray("items"), true);
    }
    private static List<StickerPack> parseRows(JSONArray rows, boolean purchasedFilter) {
        if (rows == null || rows.length() > 500) throw new IllegalArgumentException();
        CatalogAccumulator accumulator = new CatalogAccumulator(purchasedFilter);
        for (int i = 0; i < rows.length(); i++) {
            accumulator.add(rows.optJSONObject(i));
        }
        return accumulator.result();
    }
    private static final class CatalogLimitException extends IllegalArgumentException { }
    static final class CatalogAccumulator {
        private final boolean purchasedFilter;
        private final List<StickerPack> packs = new ArrayList<>();
        private final Set<Long> packIds = new HashSet<>(), stickerIds = new HashSet<>();
        CatalogAccumulator(boolean purchasedFilter) { this.purchasedFilter = purchasedFilter; }
        void add(JSONObject row) {
            if (row == null) return;
            JSONObject product = row.optJSONObject("product"); if (product == null) product = row;
            // store.getProducts is explicitly filtered to purchased packs. Its documented
            // product fields are optional; reject explicit negatives instead of discarding
            // every returned pack when a server omits one of the flags.
            if ((!purchasedFilter || product.has("active")) && !flag(product, "active")) return;
            if ((!purchasedFilter || product.has("purchased")) && !flag(product, "purchased")) return;
            long packId = product.optLong("id", 0); JSONArray stickers = product.optJSONArray("stickers");
            if (stickers != null && stickers.length() > 1000) throw new CatalogLimitException();
            if (packId <= 0 || stickers == null || !packIds.add(packId)) return;
            List<StickerItem> items = new ArrayList<>();
            for (int n = 0; n < stickers.length(); n++) {
                JSONObject sticker = stickers.optJSONObject(n); if (sticker == null) continue;
                if (sticker.has("is_allowed") && !flag(sticker, "is_allowed")) continue;
                long id = sticker.optLong("sticker_id", 0);
                if (id <= 0 || id > Integer.MAX_VALUE || stickerIds.contains(id)) continue;
                if (stickerIds.size() >= 25_000) throw new CatalogLimitException();
                stickerIds.add(id);
                items.add(new StickerItem(id, imageUrl(sticker, id)));
            }
            if (!items.isEmpty()) packs.add(new StickerPack(packId, product.optString("title", ""), items, packIconUrl(product)));
        }
        List<StickerPack> result() { return Collections.unmodifiableList(packs); }
    }
    private static boolean flag(JSONObject object, String key) {
        Object raw = object.opt(key);
        return raw instanceof Boolean ? (Boolean) raw : raw instanceof Number && ((Number) raw).intValue() == 1;
    }
    /** Read actual VK product icons; never infer or construct a thumbnail URL. */
    static String packIconUrl(JSONObject product) {
        if (product == null) return "";
        Object raw = product.opt("icon");
        JSONArray images = raw instanceof JSONArray ? (JSONArray) raw
                : raw instanceof JSONObject ? ((JSONObject) raw).optJSONArray("images") : null;
        String best = ""; int distance = Integer.MAX_VALUE;
        if (images != null) for (int i = 0; i < Math.min(images.length(), 20); i++) {
            JSONObject item = images.optJSONObject(i);
            if (item == null) continue;
            int width = item.optInt("width", 0), height = item.optInt("height", 0);
            if (width <= 0 || height <= 0 || width > 4096 || height > 4096) continue;
            String url = safePackIcon(item.optString("url", ""));
            int candidate = Math.abs(width - 96);
            if (!url.isEmpty() && candidate < distance) { best = url; distance = candidate; }
        }
        if (!best.isEmpty()) return best;
        for (String key : new String[]{"photo_70", "photo_140", "photo_35", "photo_296"}) {
            String url = safePackIcon(product.optString(key, ""));
            if (!url.isEmpty()) return url;
        }
        return "";
    }

    private static String safePackIcon(String value) {
        if (value == null || value.length() > 4096) return "";
        HttpUrl url = HttpUrl.parse(value);
        if (url == null || !url.isHttps() || url.port() != 443 || url.fragment() != null
                || !url.username().isEmpty() || !url.password().isEmpty()) return "";
        String host = url.host();
        return host.equals("vk.com") || host.endsWith(".vk.com") || host.equals("vk.ru")
                || host.endsWith(".vk.ru") || host.equals("userapi.com") || host.endsWith(".userapi.com")
                ? url.toString() : "";
    }
    private static String imageUrl(JSONObject sticker, long id) {
        String best = ""; int distance = Integer.MAX_VALUE;
        for (String key : new String[]{"images", "images_with_background"}) {
            JSONArray images = sticker.optJSONArray(key);
            if (images == null) continue;
            for (int i = 0; i < Math.min(images.length(), 20); i++) {
                JSONObject item = images.optJSONObject(i);
                if (item == null) continue;
                HttpUrl url = HttpUrl.parse(item.optString("url", ""));
                if (url == null || !url.isHttps() || url.port() != 443
                        || !url.username().isEmpty() || !url.password().isEmpty()) continue;
                String host = url.host();
                if (!(host.equals("vk.com") || host.endsWith(".vk.com") || host.equals("vk.ru")
                        || host.endsWith(".vk.ru") || host.equals("userapi.com") || host.endsWith(".userapi.com"))) continue;
                int width = item.optInt("width", 0), height = item.optInt("height", 0);
                if (width <= 0 || height <= 0 || width > 4096 || height > 4096) continue;
                int candidate = Math.abs(width - 128);
                if (candidate < distance) { best = url.toString(); distance = candidate; }
            }
        }
        return best.isEmpty() ? "https://vk.com/sticker/1-" + id + "-128b" : best;
    }
    private static String signature(String method, LinkedHashMap<String, String> params, String secret) {
        StringBuilder raw = new StringBuilder("/method/").append(method).append('?');
        for (Map.Entry<String, String> e : params.entrySet()) { if (raw.charAt(raw.length() - 1) != '?') raw.append('&'); raw.append(e.getKey()).append('=').append(e.getValue()); }
        try {
            StringBuilder result = new StringBuilder();
            for (byte b : MessageDigest.getInstance("MD5").digest(raw.append(secret).toString().getBytes(StandardCharsets.UTF_8))) {
                result.append(Character.forDigit((b >>> 4) & 15, 16)); result.append(Character.forDigit(b & 15, 16));
            }
            return result.toString();
        } catch (Exception impossible) { throw new IllegalStateException("Signature unavailable"); }
    }
}
