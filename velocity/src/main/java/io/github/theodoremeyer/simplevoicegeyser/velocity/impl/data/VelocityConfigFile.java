package io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data;

import org.json.JSONArray;
import org.json.JSONObject;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * YAML-backed Velocity proxy config.
 * <p>
 * Legacy {@code config.json} / {@code config.json.old} are migrated to {@code config.yml}.
 * Nested values are stored as plain maps for SnakeYAML — never pass a
 * {@link JSONObject} into {@code new JSONObject(Object)} (that uses bean
 * introspection and corrupts the file with {@code mapType}/{@code empty} keys).
 */
public class VelocityConfigFile {

    private static final DateTimeFormatter BACKUP_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Logger LOGGER = Logger.getLogger(VelocityConfigFile.class.getName());

    private final File dataFolder;
    private final File yamlFile;
    private final File legacyJsonFile;
    private final File legacyJsonOldFile;
    private volatile JSONObject config;
    private volatile boolean writable = true;

    public VelocityConfigFile(File dataFolder) {
        this.dataFolder = dataFolder;
        this.yamlFile = new File(dataFolder, "config.yml");
        this.legacyJsonFile = new File(dataFolder, "config.json");
        this.legacyJsonOldFile = new File(dataFolder, "config.json.old");
        this.config = load();
    }

    /** @deprecated use {@link #VelocityConfigFile(File)} with the data folder */
    @Deprecated
    public VelocityConfigFile(File configFile, boolean ignored) {
        this(configFile.getParentFile() != null ? configFile.getParentFile() : configFile);
    }

    private JSONObject load() {
        try {
            if (yamlFile.exists()) {
                String rawYaml = Files.readString(yamlFile.toPath(), StandardCharsets.UTF_8);
                JSONObject fromYaml = mapToJson(loadYamlMap(rawYaml));
                boolean hadBeanJunk = fromYaml.has("mapType") || fromYaml.has("empty");
                stripCorruptionArtifacts(fromYaml);
                if (looksCorruptedOrIncomplete(fromYaml)) {
                    LOGGER.severe(
                            "config.yml looks corrupted/incomplete after parse "
                                    + "(hadBeanJunk=" + hadBeanJunk
                                    + ", keys=" + fromYaml.keySet()
                                    + ", hasProxyPort=" + (fromYaml.optJSONObject("proxy") != null
                                    && fromYaml.optJSONObject("proxy").has("port"))
                                    + ", hasClients=" + (fromYaml.optJSONObject("clients") != null
                                    && !fromYaml.optJSONObject("clients").isEmpty())
                                    + ", rawBytes=" + rawYaml.length()
                                    + "). Attempting recovery from config.json.old / config.json."
                    );
                    // If the raw file still clearly contains routing keys but the parse tree lost them,
                    // do NOT clobber it with an older JSON backup — stay on the YAML and log hard.
                    if (rawLooksLikeValidProxyConfig(rawYaml)) {
                        LOGGER.severe(
                                "Raw config.yml still contains proxy/port/clients text but the parsed tree is empty. "
                                        + "Leaving the file on disk untouched (read-only). Fix YAML indentation/encoding "
                                        + "or restore from config.yml.broken-* manually."
                        );
                        writable = false;
                        normalizeLegacyKeys(fromYaml);
                        return fromYaml.isEmpty() ? new JSONObject() : fromYaml;
                    }
                    JSONObject recovered = tryRecoverFromLegacyJson();
                    if (recovered != null) {
                        backupBrokenYaml();
                        this.config = recovered;
                        writable = true;
                        save();
                        LOGGER.info("Recovered Velocity config.yml from legacy JSON backup.");
                        return recovered;
                    }
                }
                normalizeLegacyKeys(fromYaml);
                return fromYaml;
            }

            JSONObject fromJson = tryRecoverFromLegacyJson();
            if (fromJson != null) {
                if (legacyJsonFile.exists()) {
                    Files.move(
                            legacyJsonFile.toPath(),
                            legacyJsonOldFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                    );
                }
                LOGGER.info("Migrated Velocity config.json → config.yml (backup kept as config.json.old)");
                this.config = fromJson;
                writable = true;
                save();
                return fromJson;
            }

            JSONObject defaults = mapToJson(loadBundledYamlMap());
            ensureSecret(defaults);
            this.config = defaults;
            writable = true;
            save();
            return defaults;
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Failed to load Velocity config; preserving disk and staying read-only", e);
            writable = false;
            return new JSONObject();
        }
    }

    /**
     * Prefer live config.json, then config.json.old (post-migration backup).
     */
    private JSONObject tryRecoverFromLegacyJson() throws IOException {
        File[] candidates = new File[]{legacyJsonFile, legacyJsonOldFile};
        for (File candidate : candidates) {
            if (!candidate.exists()) {
                continue;
            }
            try {
                JSONObject legacy = new JSONObject(Files.readString(candidate.toPath(), StandardCharsets.UTF_8));
                stripCorruptionArtifacts(legacy);
                normalizeLegacyKeys(legacy);
                if (!looksCorruptedOrIncomplete(legacy)) {
                    LOGGER.info("Loaded legacy JSON config from " + candidate.getName());
                    return legacy;
                }
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Could not read " + candidate.getName(), e);
            }
        }
        return null;
    }

    private void backupBrokenYaml() throws IOException {
        if (!yamlFile.exists()) {
            return;
        }
        String ts = LocalDateTime.now().format(BACKUP_TS);
        File broken = new File(dataFolder, "config.yml.broken-" + ts);
        Files.move(yamlFile.toPath(), broken.toPath(), StandardCopyOption.REPLACE_EXISTING);
        LOGGER.warning("Moved broken config.yml → " + broken.getName());
    }

    /**
     * Detect the bean-introspect dump bug and/or a config that lost routing keys.
     */
    public static boolean looksCorruptedOrIncomplete(JSONObject root) {
        if (root == null || root.isEmpty()) {
            return true;
        }
        // Bean-introspect dump always leaves these junk keys.
        if (root.has("mapType") || root.has("empty")) {
            return true;
        }
        JSONObject proxy = root.optJSONObject("proxy");
        JSONObject clients = root.optJSONObject("clients");
        boolean hasPort = proxy != null && proxy.has("port");
        boolean hasClients = clients != null && !clients.isEmpty();
        // The live failure mode dropped BOTH port and clients; keep valid partial fixtures.
        return !hasPort && !hasClients;
    }

    /**
     * Heuristic: raw YAML still mentions the keys operators care about, even if parse failed.
     */
    static boolean rawLooksLikeValidProxyConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String lower = raw.toLowerCase(java.util.Locale.ROOT);
        boolean mentionsProxy = lower.contains("proxy:");
        boolean mentionsPort = lower.contains("port:");
        boolean mentionsClients = lower.contains("clients:");
        return mentionsProxy && mentionsPort && mentionsClients;
    }

    static void stripCorruptionArtifacts(JSONObject root) {
        if (root == null) {
            return;
        }
        root.remove("mapType");
        root.remove("empty");
    }

    public Set<String> getKeys() {
        return config.keySet();
    }

    public boolean has(String key) {
        return getRawValue(key) != null;
    }

    public synchronized void set(String path, Object value) {
        String[] parts = path.split("\\.");
        JSONObject target = config;
        for (int i = 0; i < parts.length - 1; i++) {
            Object child = target.opt(parts[i]);
            if (!(child instanceof JSONObject)) {
                child = new JSONObject();
                target.put(parts[i], child);
            }
            target = (JSONObject) child;
        }
        target.put(parts[parts.length - 1], value);
    }

    public String getString(String path) {
        return getString(path, null);
    }

    public String getString(String path, String def) {
        Object value = getRawValue(path);
        if (value == null || JSONObject.NULL.equals(value)) {
            return def;
        }
        return value instanceof String string ? string : String.valueOf(value);
    }

    public String getString(String objectPath, String key, String def) {
        return getString(objectPath + "." + key, def);
    }

    public boolean getBoolean(String path, boolean def) {
        Object value = getRawValue(path);
        if (value == null || JSONObject.NULL.equals(value)) {
            return def;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    public boolean getBoolean(String objectPath, String key, boolean def) {
        return getBoolean(objectPath + "." + key, def);
    }

    public int getInt(String path, int def) {
        Object value = getRawValue(path);
        if (value == null || JSONObject.NULL.equals(value)) {
            return def;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public double getDouble(String path, double def) {
        Object value = getRawValue(path);
        if (value == null || JSONObject.NULL.equals(value)) {
            return def;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public synchronized void save() {
        if (!writable) {
            LOGGER.warning("Skipping save because the existing config could not be loaded");
            return;
        }
        try {
            stripCorruptionArtifacts(config);
            normalizeLegacyKeys(config);
            DumperOptions options = new DumperOptions();
            options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            options.setPrettyFlow(true);
            options.setIndent(2);
            options.setDefaultScalarStyle(DumperOptions.ScalarStyle.PLAIN);
            // Always dump a plain LinkedHashMap — never a JSONObject (bean dump bug).
            Map<String, Object> plain = jsonToMap(config);
            String body = new Yaml(options).dump(plain);
            String header = "# SimpleVoice-Geyser Velocity config (auto-saved).\n"
                    + "# Restart Velocity after edits (or run: svg reload).\n";
            Files.writeString(yamlFile.toPath(), header + body, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public synchronized void reload() {
        this.config = load();
    }

    public File getFile() {
        return yamlFile.exists() ? yamlFile : legacyJsonFile;
    }

    public MigrationReport migrateFromBundledDefaults(String trigger) {
        JSONObject proxy = config.optJSONObject("proxy");
        String secret = firstString(proxy, "shared-secret", "shared_secret");
        if (proxy == null || secret == null || secret.isBlank() || "GENERATED_ON_FIRST_START".equals(secret)) {
            // Do not invent a new secret when recovering a broken file — require explicit recovery.
            if (looksCorruptedOrIncomplete(config)) {
                LOGGER.severe("Refusing to auto-generate shared-secret on a corrupted/incomplete config.");
                return new MigrationReport("yaml", "", 0, false);
            }
            if (proxy == null) {
                proxy = new JSONObject();
                config.put("proxy", proxy);
            }
            proxy.remove("shared_secret");
            proxy.put("shared-secret", generateRandomSecret());
            String backupPath = backupCurrentConfig();
            save();
            return new MigrationReport("yaml", backupPath, 1, true);
        }
        if (!writable || looksCorruptedOrIncomplete(config)) {
            return new MigrationReport("yaml", "", 0, false);
        }

        Map<String, Object> missing = new LinkedHashMap<>();
        try {
            collectMissingBundledKeys(loadBundledYamlMap(), "", missing);
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Could not read bundled config defaults", e);
        }
        if (missing.isEmpty()) {
            return new MigrationReport("yaml", "", 0, false);
        }
        String backupPath = backupCurrentConfig();
        missing.forEach(this::set);
        save();
        LOGGER.info("Config updated: added " + missing.size() + " missing key(s). Backup: " + backupPath);
        return new MigrationReport("yaml", backupPath, missing.size(), true);
    }

    @SuppressWarnings("unchecked")
    private void collectMissingBundledKeys(Map<String, Object> node, String prefix, Map<String, Object> out) {
        for (Map.Entry<String, Object> entry : node.entrySet()) {
            String path = prefix + entry.getKey();
            // Bundled clients are examples; adding them would route players to servers that do not exist.
            if (path.equals("clients") || path.equals("proxy.shared-secret")) {
                continue;
            }
            if (entry.getValue() instanceof Map<?, ?> child) {
                collectMissingBundledKeys((Map<String, Object>) child, path + ".", out);
            } else if (!has(path)) {
                out.put(path, entry.getValue());
            }
        }
    }

    private Object getRawValue(String path) {
        Object nested = getNestedValue(path);
        if (nested != null) {
            return nested;
        }
        return getNestedValue(alternatePath(path));
    }

    private Object getNestedValue(String path) {
        Object current = config;
        for (String part : path.split("\\.")) {
            if (!(current instanceof JSONObject object) || !object.has(part)) {
                return null;
            }
            current = object.get(part);
        }
        return current;
    }

    private static String alternatePath(String path) {
        StringBuilder sb = new StringBuilder();
        for (String part : path.split("\\.")) {
            if (!sb.isEmpty()) {
                sb.append('.');
            }
            if (part.contains("-")) {
                sb.append(part.replace('-', '_'));
            } else if (part.contains("_")) {
                sb.append(part.replace('_', '-'));
            } else {
                sb.append(part);
            }
        }
        return sb.toString();
    }

    private static void ensureSecret(JSONObject defaults) {
        JSONObject proxy = defaults.optJSONObject("proxy");
        if (proxy == null) {
            return;
        }
        String secret = firstString(proxy, "shared-secret", "shared_secret");
        if (secret == null || secret.isBlank() || "GENERATED_ON_FIRST_START".equals(secret)) {
            proxy.remove("shared_secret");
            proxy.put("shared-secret", generateRandomSecret());
        }
    }

    private static String firstString(JSONObject object, String... keys) {
        if (object == null) {
            return null;
        }
        for (String key : keys) {
            if (object.has(key) && !object.isNull(key)) {
                return String.valueOf(object.get(key));
            }
        }
        return null;
    }

    private static void normalizeLegacyKeys(JSONObject root) {
        if (root == null) {
            return;
        }
        renameKey(root.optJSONObject("proxy"), "shared_secret", "shared-secret");
        renameKey(root.optJSONObject("proxy"), "bind_address", "bind-address");
        renameKey(root, "config_version", "config-version");
        JSONObject clients = root.optJSONObject("clients");
        if (clients != null) {
            for (String name : Set.copyOf(clients.keySet())) {
                renameKey(clients.optJSONObject(name), "verify_ssl", "verify-ssl");
            }
        }
    }

    private static void renameKey(JSONObject object, String from, String to) {
        if (object == null || !object.has(from) || object.has(to)) {
            return;
        }
        object.put(to, object.remove(from));
    }

    private Map<String, Object> loadBundledYamlMap() throws IOException {
        try (InputStream in = VelocityConfigFile.class.getClassLoader().getResourceAsStream("config.yml")) {
            if (in == null) {
                return new LinkedHashMap<>();
            }
            return loadYamlMap(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadYamlMap(String raw) {
        Object loaded = new Yaml().load(raw);
        if (loaded instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        return new LinkedHashMap<>();
    }

    /**
     * Convert a SnakeYAML map tree into nested {@link JSONObject}/{@link JSONArray} values.
     * Must NOT wrap an existing {@link JSONObject} with {@code new JSONObject(Object)}.
     */
    private static JSONObject mapToJson(Map<String, Object> map) {
        JSONObject out = new JSONObject();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            if ("mapType".equals(key) || "empty".equals(key)) {
                continue;
            }
            out.put(key, javaToJson(entry.getValue()));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Object javaToJson(Object value) {
        if (value == null) {
            return JSONObject.NULL;
        }
        if (value instanceof JSONObject || value instanceof JSONArray) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            return mapToJson(new LinkedHashMap<>((Map<String, Object>) map));
        }
        if (value instanceof Collection<?> collection) {
            JSONArray array = new JSONArray();
            for (Object item : collection) {
                array.put(javaToJson(item));
            }
            return array;
        }
        return value;
    }

    private static Map<String, Object> jsonToMap(JSONObject object) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (object == null) {
            return map;
        }
        for (String key : object.keySet()) {
            if ("mapType".equals(key) || "empty".equals(key)) {
                continue;
            }
            map.put(key, jsonToJava(object.get(key)));
        }
        return map;
    }

    private static Object jsonToJava(Object value) {
        if (value == null || JSONObject.NULL.equals(value)) {
            return null;
        }
        if (value instanceof JSONObject jsonObject) {
            return jsonToMap(jsonObject);
        }
        if (value instanceof JSONArray array) {
            List<Object> list = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                list.add(jsonToJava(array.get(i)));
            }
            return list;
        }
        if (value instanceof Map<?, ?> || value instanceof Collection<?>) {
            // Should not appear in a well-formed JSONObject tree; normalize anyway.
            return javaToJson(value) instanceof JSONObject jo ? jsonToMap(jo) : value;
        }
        return value;
    }

    private String backupCurrentConfig() {
        File current = yamlFile.exists() ? yamlFile : legacyJsonFile;
        if (!current.exists()) {
            return "";
        }
        String ts = LocalDateTime.now().format(BACKUP_TS);
        File backup = new File(dataFolder, current.getName() + "." + ts + ".bak");
        try {
            Files.copy(current.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return backup.getAbsolutePath();
        } catch (IOException e) {
            throw new RuntimeException("Failed backing up config", e);
        }
    }

    public record MigrationReport(String mode, String backupPath, int addedKeys, boolean migrated) {}

    private static String generateRandomSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
