package dev.flipper0;


import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/** Keeps one Server-Sent Events connection to the Flipper0 server open and hands each flip to a listener. */
public final class FlipFeed {
    private final Consumer<Flip> onFlip;
    private volatile int generation;
    private volatile String state = "Not started";
    private volatile long connectedAt;
    private volatile int received;
    /** Set when the server says this account isn't allowed: don't ask Mojang again until settings change. */
    private volatile boolean refused;

    public FlipFeed(Consumer<Flip> onFlip) {
        this.onFlip = onFlip;
    }

    public String state() { return state; }
    public long connectedAt() { return connectedAt; }
    public int received() { return received; }
    /** The Minecraft name the server signed us in as, or null. */
    public String signedInAs() { return Api.signedInAs(); }

    /** Drop the current connection and reconnect with the latest settings. */
    public void restart() {
        generation++;
    }

    public void start() {
        Thread t = new Thread(this::run, "Flipper0 feed");
        t.setDaemon(true);
        t.start();
    }

    private void run() {
        long backoff = 2_000;
        while (true) {
            Settings s = Settings.get();
            int gen = generation;
            if (!s.enabled) { state = "Off"; connectedAt = 0; sleep(1_000); continue; }
            if (Api.base().isEmpty()) { state = "This build has no server set"; connectedAt = 0; sleep(5_000); continue; }
            try {
                String code = stream(s, gen);
                if (code != null) {
                    state = code;
                    connectedAt = 0;
                    waitOrRestart(gen, refused ? Long.MAX_VALUE / 2 : 60_000);
                    refused = false;
                    continue;
                }
                backoff = 2_000;
            } catch (Exception e) {
                state = "Disconnected: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                Flipper0.LOG.debug("Feed error", e);
            }
            connectedAt = 0;
            waitOrRestart(gen, backoff);
            backoff = Math.min(60_000, backoff * 2);
        }
    }

    /** Reads the stream until it ends or settings change. Returns an error state to wait on, or null to retry soon. */
    private String stream(Settings s, int gen) throws Exception {
        String base = Api.base();
        if (!base.startsWith("http://") && !base.startsWith("https://")) return "Server must start with http:// or https://";
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(base + "/v1/stream"))
            .header("accept", "text/event-stream")
            .header("user-agent", "Flipper0-mod")
            .GET();
        Login.Session current;
        state = "Signing in";
        try {
            current = Api.session();
        } catch (Login.NotAllowed e) {
            refused = true;
            return e.getMessage() + " (turn the feed off and on to retry)";
        }
        req.header("authorization", "Bearer " + current.token());
        state = "Connecting";
        HttpResponse<InputStream> res = Api.HTTP.send(req.build(), HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() == 401) { res.body().close(); Api.forgetSession(); state = "Session ended, signing in again"; return null; }
        if (res.statusCode() == 429) { res.body().close(); return "Server has too many connections, retrying in a minute"; }
        if (res.statusCode() != 200) { res.body().close(); return "Server answered " + res.statusCode(); }

        state = "Connected as " + current.name();
        connectedAt = System.currentTimeMillis();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(res.body(), StandardCharsets.UTF_8))) {
            String event = "message";
            StringBuilder data = new StringBuilder();
            String line;
            while ((line = in.readLine()) != null) {
                if (gen != generation) return null;
                if (line.isEmpty()) {
                    if ("flip".equals(event) && !data.isEmpty()) handle(data.toString());
                    event = "message";
                    data.setLength(0);
                } else if (line.startsWith("event:")) {
                    event = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    if (!data.isEmpty()) data.append('\n');
                    data.append(line.substring(5).trim());
                }
            }
        }
        state = "Stream ended, reconnecting";
        return null;
    }

    private void handle(String json) {
        try {
            Flip flip = Api.GSON.fromJson(json, Flip.class);
            if (flip == null || flip.id == null || flip.id.isBlank()) return;
            received++;
            onFlip.accept(flip);
        } catch (Exception e) {
            Flipper0.LOG.debug("Bad flip {}", json, e);
        }
    }

    private void waitOrRestart(int gen, long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end && gen == generation) sleep(250);
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }
}
