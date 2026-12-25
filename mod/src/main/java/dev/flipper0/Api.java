package dev.flipper0;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/** Talks to the Flipper0 server: signs in with your Minecraft account and reads or saves your filter. */
public final class Api {
    private Api() {}

    static final Gson GSON = new Gson();
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private static Login.Session session;
    private static String sessionBase = "";

    /** The server address baked into this build (fabric.mod.json "flipper0:server"), unless overridden in the config. */
    static String base() {
        String override = Settings.get().serverOverride;
        String url = override != null && !override.isBlank() ? override : FabricLoader.getInstance().getModContainer("flipper0")
            .map(m -> m.getMetadata().getCustomValue("flipper0:server"))
            .map(v -> v.getAsString()).orElse("");
        return url.trim().replaceAll("/+$", "");
    }

    /** A signed-in session for the current server, signing in (through Mojang) only when needed. */
    static synchronized Login.Session session() throws Exception {
        String base = base();
        if (base.isEmpty()) throw new IllegalStateException("This build has no server set");
        if (session == null || !base.equals(sessionBase) || session.expiresAt() - System.currentTimeMillis() < 60_000) {
            session = Login.signIn(HTTP, base);
            sessionBase = base;
        }
        return session;
    }

    static synchronized void forgetSession() {
        session = null;
    }

    static synchronized String signedInAs() {
        return session == null ? null : session.name();
    }

    /** One JSON call with the session, signing in again once if the server says the session ended. */
    static JsonObject call(String method, String path, Object body) throws Exception {
        for (int attempt = 0; ; attempt++) {
            Login.Session s = session();
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(base() + path))
                .timeout(Duration.ofSeconds(15))
                .header("authorization", "Bearer " + s.token())
                .header("content-type", "application/json")
                .header("user-agent", "Flipper0-mod");
            if (body == null) req.method(method, HttpRequest.BodyPublishers.noBody());
            else req.method(method, HttpRequest.BodyPublishers.ofString(GSON.toJson(body)));
            HttpResponse<String> res = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 401 && attempt == 0) { forgetSession(); continue; }
            JsonObject json;
            try { json = JsonParser.parseString(res.body()).getAsJsonObject(); } catch (Exception e) { json = new JsonObject(); }
            if (res.statusCode() != 200) {
                throw new IllegalStateException(json.has("error") ? json.get("error").getAsString() : "Server answered " + res.statusCode());
            }
            return json;
        }
    }

    static CompletableFuture<Filter> loadFilter() {
        return CompletableFuture.supplyAsync(() -> unchecked(() -> GSON.fromJson(call("GET", "/v1/settings", null).get("filter"), Filter.class)));
    }

    static CompletableFuture<Filter> saveFilter(Filter filter) {
        JsonObject body = new JsonObject();
        body.add("filter", GSON.toJsonTree(filter));
        return CompletableFuture.supplyAsync(() -> unchecked(() -> GSON.fromJson(call("PUT", "/v1/settings", body).get("filter"), Filter.class)));
    }

    static CompletableFuture<Filter> loadPreset(String name) {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        return CompletableFuture.supplyAsync(() -> unchecked(() -> GSON.fromJson(call("POST", "/v1/settings/preset", body).get("filter"), Filter.class)));
    }

    private interface Call<T> { T run() throws Exception; }

    private static <T> T unchecked(Call<T> c) {
        try { return c.run(); } catch (RuntimeException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e.getMessage(), e); }
    }
}
