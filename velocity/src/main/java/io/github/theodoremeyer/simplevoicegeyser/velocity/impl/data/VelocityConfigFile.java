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
 * YAML-backed Velocity proxy config (Spigot-style comments on first write).
 * <p>
 * Still exposes dotted getters used across the proxy. Legacy {@code config.json}
 * is migrated once to {@code config.yml} and renamed to {@code config.json.old}.
 * Hyphen and underscore key variants are both accepted when reading.
 */
public class VelocityConfigFile {

    private static final DateTimeFormatter BACKUP_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Logger LOGGER = Logger.getLogger(VelocityConfigFile.class.getName());

    private final File dataFolder;
    private final File yamlFile;
    private final File legacyJsonFile;
    private volatile JSONObject config;
    private volatile boolean writable = true;

    public VelocityConfigFile(File dataFolder) {
        this.dataFolder = dataFolder;
        this.yamlFile = new File(dataFolder, "config.yml");
        this.legacyJsonFile = new File(dataFolder, "config.json");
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
                return fromYamlMap(loadYamlMap(Files.readString(yamlFile.toPath(), StandardCharsets.UTF_8)));
            }

            if (legacyJsonFile.exists()) {
                JSONObject legacy = new JSONObject(Files.readString(legacyJsonFile.toPath(), StandardCharsets.UTF_8));
                normalizeLegacyKeys(legacy);
                Files.move(
                        legacyJsonFile.toPath(),
                        new File(dataFolder, "config.json.old").toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                );
                LOGGER.info("Migrated Velocity config.json → config.yml (old file kept as config.json.old)");
                this.config = legacy;
                writable = true;
                save();
                return legacy;
            }

            JSONObject defaults = fromYamlMap(loadBundledYamlMap());
            ensureSecret(defaults);
            this.config = defaults;
            writable = true;
            saveFromBundledTemplate(defaults);
            return defaults;
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Failed to load Velocity config; preserving disk and staying read-only", e);
            writable = false;
            return new JSONObject();
        }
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
            DumperOptions options = new DumperOptions();
            options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            options.setPrettyFlow(true);
            options.setIndent(2);
            String body = new Yaml(options).dump(toMap(config));
            String header = "# SimpleVoice-Geyser Velocity config (auto-saved). Restart Velocity after edits.\n"
                    + "# Prefer editing comments from the bundled template; this dump keeps your values.\n";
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
        return new MigrationReport("yaml", "", 0, false);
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

    private void saveFromBundledTemplate(JSONObject values) throws IOException {
        // Seed from the commented template, then overlay current values via dump for safety.
        try (InputStream in = VelocityConfigFile.class.getClassLoader().getResourceAsStream("config.yml")) {
            if (in != null) {
                String template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                String secret = values.optJSONObject("proxy") != null
                        ? firstString(values.optJSONObject("proxy"), "shared-secret", "shared_secret")
                        : null;
                if (secret != null && !secret.isBlank()) {
                    template = template.replace("GENERATED_ON_FIRST_START", secret);
                }
                Files.writeString(yamlFile.toPath(), template, StandardCharsets.UTF_8);
                // Re-load then apply full value dump so migrated client maps are preserved.
                this.config = values;
                save();
                return;
            }
        }
        save();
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
        renameKey(root.optJSONObject("proxy"), "shared_secret", "shared-secret");
        renameKey(root.optJSONObject("proxy"), "bind_address", "bind-address");
        renameKey(root, "config_version", "config-version");
        JSONObject clients = root.optJSONObject("clients");
        if (clients != null) {
            for (String name : clients.keySet()) {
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

    private static JSONObject fromYamlMap(Map<String, Object> map) {
        return new JSONObject(deepConvert(map));
    }

    @SuppressWarnings("unchecked")
    private static Object deepConvert(Object value) {
        if (value instanceof Map<?, ?> map) {
            JSONObject out = new JSONObject();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                out.put(String.valueOf(entry.getKey()), deepConvert(entry.getValue()));
            }
            return out;
        }
        if (value instanceof Collection<?> collection) {
            JSONArray array = new JSONArray();
            for (Object item : collection) {
                array.put(deepConvert(item));
            }
            return array;
        }
        return value;
    }

    private static Map<String, Object> toMap(JSONObject object) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (String key : object.keySet()) {
            map.put(key, toJava(object.get(key)));
        }
        return map;
    }

    private static Object toJava(Object value) {
        if (value == null || JSONObject.NULL.equals(value)) {
            return null;
        }
        if (value instanceof JSONObject jsonObject) {
            return toMap(jsonObject);
        }
        if (value instanceof JSONArray array) {
            List<Object> list = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                list.add(toJava(array.get(i)));
            }
            return list;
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
