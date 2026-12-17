package io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data;

import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.stream.Stream;

/**
 * Resolves the on-disk plugin data folder for Velocity.
 * <p>
 * Prefer {@code plugins/SimpleVoice-Geyser} (parity with Spigot/Paper). Keep
 * reading a legacy {@code plugins/svg} folder when that is what already exists,
 * and migrate its contents into the preferred folder when safe.
 * <p>
 * Important: if {@code SimpleVoice-Geyser} exists but has <strong>no</strong>
 * config while {@code svg} still has {@code config.yml}/{@code config.json},
 * copy from legacy first — otherwise Jetty can start on the default port 8080
 * while NPM still points at the old allocation port (502 Bad Gateway).
 */
public final class ProxyDataFolders {

    public static final String PREFERRED_FOLDER = "SimpleVoice-Geyser";
    public static final String LEGACY_FOLDER = "svg";

    private ProxyDataFolders() {}

    /**
     * @param injected Velocity {@code @DataDirectory} (usually {@code plugins/svg})
     * @param logger   plugin logger
     * @return folder that should hold config / accounts / web
     */
    public static Path resolve(Path injected, Logger logger) {
        Path pluginsRoot = injected.getParent() != null ? injected.getParent() : injected;
        Path preferred = pluginsRoot.resolve(PREFERRED_FOLDER);
        Path legacy = pluginsRoot.resolve(LEGACY_FOLDER);

        try {
            boolean preferredExists = Files.isDirectory(preferred);
            boolean legacyExists = Files.isDirectory(legacy);
            boolean preferredHasConfig = hasConfig(preferred);
            boolean legacyHasConfig = hasConfig(legacy);

            if (preferredExists && preferredHasConfig) {
                logger.info("[Proxy] Using data folder {}", preferred.toAbsolutePath());
                return preferred;
            }

            if (legacyExists && legacyHasConfig) {
                Files.createDirectories(preferred);
                copyTree(legacy, preferred);
                logger.warn(
                        "[Proxy] Migrated data folder {} → {} (config found in legacy '{}'). "
                                + "Confirm proxy.port still matches your NPM upstream, then you can delete '{}'.",
                        legacy.toAbsolutePath(),
                        preferred.toAbsolutePath(),
                        LEGACY_FOLDER,
                        LEGACY_FOLDER
                );
                return preferred;
            }

            if (preferredExists) {
                logger.warn(
                        "[Proxy] Using {} but no config.yml/config.json was found there yet — "
                                + "Jetty may bind the default port until config is present.",
                        preferred.toAbsolutePath()
                );
                return preferred;
            }

            Files.createDirectories(preferred);
            logger.info("[Proxy] Created data folder {}", preferred.toAbsolutePath());
            return preferred;
        } catch (IOException e) {
            logger.error("[Proxy] Failed to resolve data folder; falling back to {}", injected, e);
            try {
                Files.createDirectories(injected);
            } catch (IOException ignored) {
                // Velocity usually created it already.
            }
            return injected;
        }
    }

    private static boolean hasConfig(Path folder) {
        if (folder == null || !Files.isDirectory(folder)) {
            return false;
        }
        return Files.isRegularFile(folder.resolve("config.yml"))
                || Files.isRegularFile(folder.resolve("config.json"));
    }

    private static void copyTree(Path source, Path target) throws IOException {
        try (Stream<Path> walk = Files.walk(source)) {
            for (Path path : (Iterable<Path>) walk::iterator) {
                Path relative = source.relativize(path);
                Path dest = target.resolve(relative.toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(dest);
                } else {
                    Files.createDirectories(dest.getParent());
                    // Don't clobber a newer file already in preferred unless missing.
                    if (!Files.exists(dest)) {
                        Files.copy(path, dest, StandardCopyOption.COPY_ATTRIBUTES);
                    }
                }
            }
        }
    }
}
