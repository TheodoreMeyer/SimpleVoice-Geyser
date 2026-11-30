package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import io.github.theodoremeyer.simplevoicegeyser.velocity.VelocityPlugin;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Public JSON for the optional join-page GitHub contributors showcase
 * (parity with core {@code /svg-contributors.json}).
 */
public final class ProxyContributorsServlet extends HttpServlet {

    private static final String DEFAULT_REPO = "TheodoreMeyer/SimpleVoice-Geyser";
    private static final long CACHE_TTL_MS = 24L * 60L * 60L * 1000L;
    private static final Pattern BOT_SUFFIX = Pattern.compile(".*\\[bot]$", Pattern.CASE_INSENSITIVE);
    private static final Set<String> BLOCKED_LOGINS = Set.of(
            "dependabot", "dependabot[bot]", "github-actions", "github-actions[bot]",
            "renovate", "renovate[bot]", "imgbot", "imgbot[bot]",
            "cursor", "cursor-ai", "cursor[bot]", "cursoragent",
            "copilot", "copilot-swe-agent", "copilot-swe-agent[bot]"
    );

    private final VelocityPlugin plugin;
    private final AtomicReference<JSONObject> snapshot = new AtomicReference<>();
    private volatile boolean refreshInFlight;

    public ProxyContributorsServlet(VelocityPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (!plugin.isShowContributors()) {
            JSONObject disabled = new JSONObject();
            disabled.put("enabled", false);
            disabled.put("contributors", new JSONArray());
            writeJson(resp, disabled);
            return;
        }

        boolean force = "1".equals(req.getParameter("refresh"))
                || "true".equalsIgnoreCase(req.getParameter("refresh"));
        JSONObject payload = getPayload(force);
        JSONObject out = new JSONObject(payload.toString());
        out.put("enabled", true);
        writeJson(resp, out);
    }

    private JSONObject getPayload(boolean forceRefresh) {
        JSONObject cached = snapshot.get();
        if (!forceRefresh && cached != null && !isStale(cached)) {
            return cached;
        }
        JSONObject fetched = fetchFromGitHub();
        if (fetched != null) {
            snapshot.set(fetched);
            return fetched;
        }
        if (cached != null) {
            return cached;
        }
        JSONObject empty = new JSONObject();
        empty.put("repo", DEFAULT_REPO);
        empty.put("fetchedAt", 0L);
        empty.put("source", "empty");
        empty.put("contributors", new JSONArray());
        return empty;
    }

    private static boolean isStale(JSONObject payload) {
        long fetchedAt = payload.optLong("fetchedAt", 0L);
        return fetchedAt <= 0L || (System.currentTimeMillis() - fetchedAt) > CACHE_TTL_MS;
    }

    private JSONObject fetchFromGitHub() {
        if (refreshInFlight) {
            return null;
        }
        refreshInFlight = true;
        try {
            String repo = plugin.getContributorsRepo();
            String url = "https://api.github.com/repos/" + repo + "/contributors?per_page=100&anon=false";
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(8))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(12))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "SimpleVoice-Geyser-Velocity")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                plugin.getLogger().debug("[Proxy] GitHub contributors HTTP {} for {}", response.statusCode(), repo);
                return null;
            }
            JSONArray raw = new JSONArray(response.body());
            JSONArray people = new JSONArray();
            for (int i = 0; i < raw.length(); i++) {
                JSONObject row = raw.optJSONObject(i);
                if (row == null) {
                    continue;
                }
                String login = row.optString("login", "").trim();
                String type = row.optString("type", "");
                int contributions = row.optInt("contributions", 0);
                if (!isAllowedHuman(login, type) || contributions <= 0) {
                    continue;
                }
                JSONObject person = new JSONObject();
                person.put("login", login);
                person.put("avatarUrl", row.optString("avatar_url", ""));
                person.put("profileUrl", row.optString("html_url", "https://github.com/" + login));
                person.put("commits", contributions);
                people.put(person);
            }
            JSONObject payload = new JSONObject();
            payload.put("repo", repo);
            payload.put("fetchedAt", System.currentTimeMillis());
            payload.put("source", "github");
            payload.put("contributors", people);
            return payload;
        } catch (Exception e) {
            plugin.getLogger().debug("[Proxy] GitHub contributors fetch failed", e);
            return null;
        } finally {
            refreshInFlight = false;
        }
    }

    private static boolean isAllowedHuman(String login, String type) {
        if (login == null || login.isBlank()) {
            return false;
        }
        if (type != null && !type.isBlank() && !"User".equalsIgnoreCase(type)) {
            return false;
        }
        String lower = login.toLowerCase(Locale.ROOT);
        if (BOT_SUFFIX.matcher(lower).matches() || lower.endsWith("-bot")) {
            return false;
        }
        return !BLOCKED_LOGINS.contains(lower);
    }

    private static void writeJson(HttpServletResponse resp, JSONObject json) throws IOException {
        byte[] body = json.toString().getBytes(StandardCharsets.UTF_8);
        resp.setStatus(HttpServletResponse.SC_OK);
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "public, max-age=300");
        resp.setContentLength(body.length);
        resp.getOutputStream().write(body);
    }
}
