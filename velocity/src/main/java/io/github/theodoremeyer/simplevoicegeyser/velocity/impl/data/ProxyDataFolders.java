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

            if (preferredExists) {
                logger.info("[Proxy] Using data folder {}", preferred.toAbsolutePath());
                return preferred;
            }

            if (legacyExists) {
                // Migrate legacy svg/ → SimpleVoice-Geyser/ once.
                Files.createDirectories(preferred);
                copyTree(legacy, preferred);
                logger.warn(
                        "[Proxy] Migrated data folder {} → {}. "
                                + "You can delete the old '{}' folder after confirming config/accounts/web look right.",
                        legacy.toAbsolutePath(),
                        preferred.toAbsolutePath(),
                        LEGACY_FOLDER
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

    private static void copyTree(Path source, Path target) throws IOException {
        try (Stream<Path> walk = Files.walk(source)) {
            for (Path path : (Iterable<Path>) walk::iterator) {
                Path relative = source.relativize(path);
                Path dest = target.resolve(relative.toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(dest);
                } else {
                    Files.createDirectories(dest.getParent());
                    Files.copy(path, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
