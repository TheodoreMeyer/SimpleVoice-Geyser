package io.github.theodoremeyer.simplevoicegeyser.velocity.proxy;

import org.slf4j.Logger;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Extracts bundled {@code /web} assets to the Velocity data folder so operators
 * can customize the proxy-hosted site the same way backends do.
 */
public final class ProxyWebFileManager {

    private static final String RESOURCE_ROOT = "web/";
    private static final String ENTRY_HTML = "index.html";
    private static final String VERSIONING_FILE = ".versioning";
    private static final String PLUGIN_BUILD_KEY = "_svg_plugin_build_id";

    private final File webDirectory;
    private final String buildId;
    private final Logger logger;
    private final Properties hashes = new Properties();
    private final File versioningFile;

    public ProxyWebFileManager(File dataFolder, String buildId, Logger logger) {
        this.webDirectory = new File(dataFolder, "web");
        this.buildId = buildId == null ? "" : buildId;
        this.logger = logger;
        this.versioningFile = new File(webDirectory, VERSIONING_FILE);
        if (!webDirectory.exists() && !webDirectory.mkdirs()) {
            logger.error("[Proxy] Failed to create web directory {}", webDirectory.getAbsolutePath());
        }
        loadHashes();
    }

    public File webDirectory() {
        return webDirectory;
    }

    public void extractAssets() {
        String previous = hashes.getProperty(PLUGIN_BUILD_KEY, "");
        boolean upgraded = previous.isBlank() || !previous.equals(buildId);
        if (upgraded) {
            logger.info("[Proxy] Syncing bundled web assets to {} (customized files preserved)", webDirectory.getAbsolutePath());
        }

        int count = extractFromPluginJar();
        if (count == 0) {
            logger.error("[Proxy] Failed to discover bundled /web assets; UI may 404.");
        } else {
            logger.info("[Proxy] Processed {} bundled web asset(s) under {}", count, webDirectory.getAbsolutePath());
        }

        hashes.setProperty(PLUGIN_BUILD_KEY, buildId);
        saveHashes();
    }

    public InputStream getResourceStream(String path) {
        String cleaned = path == null || path.isBlank() || "/".equals(path) ? ENTRY_HTML : path;
        if (cleaned.startsWith("/")) {
            cleaned = cleaned.substring(1);
        }

        try {
            Path target = resolveSafePath(cleaned);

            if (Files.isRegularFile(target)) {
                return Files.newInputStream(target);
            }
        } catch (IOException e) {
            return null;
        }
        return ProxyWebFileManager.class.getResourceAsStream("/" + RESOURCE_ROOT + cleaned);
    }

    private int extractFromPluginJar() {
        try {
            CodeSource codeSource = ProxyWebFileManager.class.getProtectionDomain().getCodeSource();
            if (codeSource == null || codeSource.getLocation() == null) {
                return 0;
            }
            URI location = codeSource.getLocation().toURI();
            File jarFile = new File(location);
            if (!jarFile.isFile()) {
                return 0;
            }
            int count = 0;
            try (JarFile jar = new JarFile(jarFile)) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    if (entry.isDirectory()) {
                        continue;
                    }
                    String name = entry.getName();
                    if (!name.startsWith(RESOURCE_ROOT) || name.equals(RESOURCE_ROOT)) {
                        continue;
                    }
                    if (name.endsWith("/.versioning") || name.equals("web/.versioning")) {
                        continue;
                    }
                    String relative = name.substring(RESOURCE_ROOT.length());
                    if (relative.isEmpty()) {
                        continue;
                    }

                    try {
                        resolveSafePath(relative);

                        try (InputStream in = jar.getInputStream(entry)) {
                            extractOne(relative, in.readAllBytes());
                        }

                        count++;
                    } catch (IOException e) {
                        logger.warn("[Proxy] Skipping unsafe or invalid web asset '{}': {}",
                                name, e.getMessage());
                    }
                }
            }
            return count;
        } catch (Exception e) {
            logger.warn("[Proxy] Could not scan plugin JAR for web assets: {}", e.getMessage());
            return 0;
        }
    }

    private void extractOne(String relativePath, byte[] bundledData) throws IOException {
        File target = resolveSafePath(relativePath).toFile();
        String bundledHash = sha256(bundledData);
        String previousHash = hashes.getProperty(relativePath, "");

        if (!target.exists()) {
            writeFile(target, bundledData);
            hashes.setProperty(relativePath, bundledHash);
            return;
        }

        String localHash = sha256(Files.readAllBytes(target.toPath()));
        boolean customized = !previousHash.isBlank() && !localHash.equals(previousHash);
        if (customized) {
            if (ENTRY_HTML.equals(relativePath)) {
                syncEmbeddedBuildId(target);
            }
            return;
        }

        if (!localHash.equals(bundledHash)) {
            writeFile(target, bundledData);
        }
        hashes.setProperty(relativePath, bundledHash);
        if (ENTRY_HTML.equals(relativePath)) {
            syncEmbeddedBuildId(target);
        }
    }

    private Path resolveSafePath(String relativePath) throws IOException {
        try {
            Path root = webDirectory.toPath()
                    .toAbsolutePath()
                    .normalize();

            Path relative = Path.of(relativePath);

            if (relative.isAbsolute()) {
                throw new IOException("Absolute paths are not allowed");
            }

            for (Path component : relative) {
                if (component.toString().equals(".")
                        || component.toString().equals("..")) {
                    throw new IOException("Path traversal detected: " + relativePath);
                }
            }

            Path target = root.resolve(relative).normalize();

            if (!target.startsWith(root) || target.equals(root)) {
                throw new IOException("Path traversal detected: " + relativePath);
            }

            return target;
        } catch (InvalidPathException e) {
            throw new IOException("Invalid asset path: " + relativePath, e);
        }
    }

    private void syncEmbeddedBuildId(File targetFile) {
        try {
            String html = Files.readString(targetFile.toPath(), StandardCharsets.UTF_8);
            String updated = html
                    .replaceAll("(window\\.BUILD_ID\\s*=\\s*\")[^\"]*(\")", "$1" + buildId + "$2")
                    .replaceAll(
                            "(<meta\\s+name=\"build-id\"\\s+content=\")[^\"]*(\")",
                            "$1" + buildId + "$2"
                    );
            if (!updated.equals(html)) {
                Files.writeString(targetFile.toPath(), updated, StandardCharsets.UTF_8);
                logger.info("[Proxy] Synced BUILD_ID in {} to {}", ENTRY_HTML, buildId);
            }
        } catch (Exception e) {
            logger.warn("[Proxy] Could not sync BUILD_ID in {}: {}", ENTRY_HTML, e.getMessage());
        }
    }

    private static void writeFile(File targetFile, byte[] data) throws IOException {
        File parent = targetFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw new IOException("Failed to create directory: " + parent.getAbsolutePath());
        }
        try (FileOutputStream out = new FileOutputStream(targetFile)) {
            out.write(data);
        }
    }

    private void loadHashes() {
        if (!versioningFile.exists()) {
            return;
        }
        try (FileInputStream in = new FileInputStream(versioningFile)) {
            hashes.load(in);
        } catch (IOException e) {
            logger.warn("[Proxy] Failed to load web versioning: {}", e.getMessage());
        }
    }

    private void saveHashes() {
        try (FileOutputStream out = new FileOutputStream(versioningFile)) {
            hashes.store(out, "Simple Voice Geyser Velocity web asset versioning");
        } catch (IOException e) {
            logger.warn("[Proxy] Failed to save web versioning: {}", e.getMessage());
        }
    }

    private static String sha256(byte[] data) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }
}
