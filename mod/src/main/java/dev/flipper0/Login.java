package dev.flipper0;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Signs in to a Flipper0 server with your Minecraft account, the way a Minecraft server checks you when you join:
 * the server hands out a one-time serverId, the mod tells Mojang's session server it joined that id, and the server
 * asks Mojang who joined it. Your Minecraft access token only ever goes to Mojang; the Flipper0 server only gets your
 * username and the id. The session token it hands back is kept in memory, never written to disk.
 *
 * Mojang limits how often an account may call joinServer, and joining Hypixel uses the same limit, so after a
 * failure this waits (1 minute, doubling up to 10) before asking Mojang again.
 */
final class Login {
    private static final long FIRST_WAIT_MS = 60_000L, MAX_WAIT_MS = 10 * 60_000L;
    private static long retryAt, waitMs = FIRST_WAIT_MS;

    private Login() {}

    /** Thrown when the server says this account isn't on its allow-list (no point retrying soon). */
    static final class NotAllowed extends Exception {
        NotAllowed(String message) { super(message); }
    }

    record Session(String token, String name, long expiresAt) {}

    static Session signIn(HttpClient http, String base) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        User user = mc.getUser();
        if (user == null) throw new IllegalStateException("Not signed in to Minecraft");

        HttpResponse<String> challenge = http.send(post(base + "/v1/auth/challenge", "{}"), HttpResponse.BodyHandlers.ofString());
        JsonObject c = body(challenge);
        if (challenge.statusCode() != 200) throw new IllegalStateException(error(c, "Sign-in failed (" + challenge.statusCode() + ")"));
        String serverId = c.get("serverId").getAsString();

        joinMojang(mc, user, serverId);

        JsonObject verify = new JsonObject();
        verify.addProperty("username", user.getName());
        verify.addProperty("serverId", serverId);
        HttpResponse<String> res = http.send(post(base + "/v1/auth/verify", verify.toString()), HttpResponse.BodyHandlers.ofString());
        JsonObject v = body(res);
        if (res.statusCode() == 403) throw new NotAllowed(error(v, "This account isn't allowed on this server"));
        if (res.statusCode() != 200) throw new IllegalStateException(error(v, "Sign-in failed (" + res.statusCode() + ")"));
        return new Session(v.get("token").getAsString(), v.get("name").getAsString(), v.get("expiresAt").getAsLong());
    }

    private static void joinMojang(Minecraft mc, User user, String serverId) throws Exception {
        synchronized (Login.class) {
            long now = System.currentTimeMillis();
            if (now < retryAt) throw new IllegalStateException("Mojang refused recently, trying again in " + ((retryAt - now) / 1000 + 1) + "s");
        }
        try {
            mc.services().sessionService().joinServer(user.getProfileId(), user.getAccessToken(), serverId);
        } catch (Exception e) {
            synchronized (Login.class) {
                retryAt = System.currentTimeMillis() + waitMs;
                waitMs = Math.min(waitMs * 2, MAX_WAIT_MS);
            }
            throw new IllegalStateException("Mojang sign-in failed: " + e.getMessage(), e);
        }
        synchronized (Login.class) {
            waitMs = FIRST_WAIT_MS;
        }
    }

    private static HttpRequest post(String url, String json) {
        return HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(15))
            .header("content-type", "application/json")
            .header("user-agent", "Flipper0-mod")
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
    }

    private static JsonObject body(HttpResponse<String> res) {
        try { return JsonParser.parseString(res.body()).getAsJsonObject(); } catch (Exception e) { return new JsonObject(); }
    }

    private static String error(JsonObject o, String fallback) {
        return o.has("error") ? o.get("error").getAsString() : fallback;
    }
}
