package io.github.theodoremeyer.simplevoicegeyser.common.web;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Shared GitHub contributor filtering for the public credits JSON.
 */
public final class ContributorsLogic {

    /** Fallback {@code owner/repo} when the configured repo is invalid. */
    public static final String DEFAULT_REPO = "TheodoreMeyer/SimpleVoice-Geyser";

    private static final Pattern BOT_SUFFIX = Pattern.compile(".*\\[bot]$", Pattern.CASE_INSENSITIVE);

    /** Logins / substrings that should never appear in the public credit reel. */
    private static final Set<String> BLOCKED_LOGINS = Set.of(
            "dependabot",
            "dependabot[bot]",
            "github-actions",
            "github-actions[bot]",
            "renovate",
            "renovate[bot]",
            "imgbot",
            "imgbot[bot]",
            "cursor",
            "cursor-ai",
            "cursor[bot]",
            "cursoragent",
            "copilot",
            "copilot-swe-agent",
            "copilot-swe-agent[bot]",
            "chatgpt",
            "openai",
            "claude",
            "anthropic",
            "gemini",
            "devin-ai",
            "devon",
            "aider",
            "swe-agent",
            "openhands"
    );

    private ContributorsLogic() {}

    /**
     * Whether a GitHub contributor row should appear in the public showcase.
     */
    public static boolean isAllowedHuman(String login, String type) {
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
        if (BLOCKED_LOGINS.contains(lower)) {
            return false;
        }
        for (String blocked : BLOCKED_LOGINS) {
            if (lower.contains(blocked) && (blocked.contains("bot") || blocked.contains("ai")
                    || blocked.contains("cursor") || blocked.contains("copilot")
                    || blocked.contains("chatgpt") || blocked.contains("openai")
                    || blocked.contains("claude") || blocked.contains("anthropic"))) {
                return false;
            }
        }
        return !(lower.contains("cursor") && lower.contains("ai"));
    }

    /**
     * Map a GitHub API contributors array to the public {@code contributors} list.
     */
    public static JSONArray mapContributors(JSONArray raw) {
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
        return people;
    }

    /**
     * Normalize a configured GitHub repo string to {@code owner/name}.
     */
    public static String normalizeRepo(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_REPO;
        }
        String repo = raw.trim();
        if (repo.startsWith("https://github.com/")) {
            repo = repo.substring("https://github.com/".length());
        }
        if (repo.endsWith(".git")) {
            repo = repo.substring(0, repo.length() - 4);
        }
        while (repo.endsWith("/")) {
            repo = repo.substring(0, repo.length() - 1);
        }
        if (!repo.contains("/") || repo.split("/").length != 2) {
            return DEFAULT_REPO;
        }
        return repo;
    }
}