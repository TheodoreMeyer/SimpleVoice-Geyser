package io.github.theodoremeyer.simplevoicegeyser.velocity;

import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.VelocityConfigFile;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class VelocityConfigMigrationTest {

    @TempDir
    Path directory;

    @Test
    void migratesLegacyJsonWithoutLosingClientsOrPort() throws Exception {
        Files.writeString(directory.resolve("config.json"), """
                {
                  "proxy": {
                    "transfer-timeout-seconds": 60,
                    "port": 25607,
                    "token-ttl-seconds": 120,
                    "shared_secret": "test-shared-secret-do-not-use-in-prod",
                    "join-timeout-seconds": 60,
                    "bind_address": "0.0.0.0"
                  },
                  "clients": {
                    "lobby": {
                      "verify_ssl": false,
                      "enabled": true,
                      "url": "ws://127.0.0.1:26525/ws"
                    },
                    "minigames": {
                      "verify_ssl": false,
                      "enabled": true,
                      "url": "ws://127.0.0.1:25610/ws"
                    }
                  },
                  "web": {
                    "server-name": "Borrelbuurt Proxy",
                    "default-theme": "dark",
                    "default-language": "nl",
                    "tagline": ""
                  },
                  "ssl": {
                    "file": {
                      "cert": "ssl/cert.pem",
                      "key": "ssl/key.pem"
                    },
                    "type": "none"
                  },
                  "config_version": "0.2.0"
                }
                """, StandardCharsets.UTF_8);

        VelocityConfigFile first = new VelocityConfigFile(directory.toFile());
        assertEquals(25607, first.getInt("proxy.port", -1));
        assertEquals("test-shared-secret-do-not-use-in-prod", first.getString("proxy.shared-secret"));
        assertEquals("ws://127.0.0.1:26525/ws", first.getString("clients.lobby.url"));
        assertEquals("Borrelbuurt Proxy", first.getString("web.server-name"));
        assertTrue(Files.exists(directory.resolve("config.yml")));
        assertTrue(Files.exists(directory.resolve("config.json.old")));

        String yaml = Files.readString(directory.resolve("config.yml"), StandardCharsets.UTF_8);
        assertFalse(yaml.contains("mapType"));
        assertFalse(yaml.contains("empty:"));

        // Second boot must not corrupt via JSONObject bean dump.
        VelocityConfigFile second = new VelocityConfigFile(directory.toFile());
        assertEquals(25607, second.getInt("proxy.port", -1));
        assertEquals("test-shared-secret-do-not-use-in-prod", second.getString("proxy.shared-secret"));
        assertEquals("ws://127.0.0.1:25610/ws", second.getString("clients.minigames.url"));
        assertEquals("dark", second.getString("web.default-theme"));
    }

    @Test
    void recoversFromCorruptedYamlUsingJsonOld() throws Exception {
        Files.writeString(directory.resolve("config.yml"), """
                # broken
                proxy:
                  shared-secret: test-other-secret-do-not-use
                  join-timeout-seconds: 60
                web:
                  server-name: Simple Voice Chat
                mapType: class java.util.HashMap
                empty: false
                """, StandardCharsets.UTF_8);
        Files.writeString(directory.resolve("config.json.old"), """
                {
                  "proxy": {
                    "port": 25607,
                    "shared_secret": "test-shared-secret-do-not-use-in-prod",
                    "bind_address": "0.0.0.0",
                    "join-timeout-seconds": 60,
                    "token-ttl-seconds": 120,
                    "transfer-timeout-seconds": 60
                  },
                  "clients": {
                    "lobby": { "enabled": true, "url": "ws://127.0.0.1:26525/ws", "verify_ssl": false }
                  },
                  "web": { "server-name": "Borrelbuurt Proxy", "default-language": "nl", "default-theme": "dark" },
                  "ssl": { "type": "none" }
                }
                """, StandardCharsets.UTF_8);

        VelocityConfigFile config = new VelocityConfigFile(directory.toFile());
        assertEquals(25607, config.getInt("proxy.port", -1));
        assertEquals("test-shared-secret-do-not-use-in-prod", config.getString("proxy.shared-secret"));
        assertEquals("Borrelbuurt Proxy", config.getString("web.server-name"));
        assertEquals("ws://127.0.0.1:26525/ws", config.getString("clients.lobby.url"));

        String yaml = Files.readString(directory.resolve("config.yml"), StandardCharsets.UTF_8);
        assertFalse(yaml.contains("mapType"));
        assertTrue(yaml.contains("25607"));
    }

    @Test
    void reloadKeepsExplicitProxyPort() throws Exception {
        Files.writeString(directory.resolve("config.yml"), """
                proxy:
                  bind-address: 0.0.0.0
                  port: 25607
                  shared-secret: test-shared-secret-do-not-use-in-prod
                clients:
                  lobby:
                    enabled: true
                    url: ws://127.0.0.1:26525/ws
                    verify-ssl: false
                web:
                  server-name: Borrelbuurt Proxy
                  default-language: nl
                ssl:
                  type: none
                """, StandardCharsets.UTF_8);

        VelocityConfigFile config = new VelocityConfigFile(directory.toFile());
        assertEquals(25607, config.getInt("proxy.port", -1));
        config.reload();
        assertEquals(25607, config.getInt("proxy.port", -1));
        assertEquals("Borrelbuurt Proxy", config.getString("web.server-name"));
        assertFalse(Files.readString(directory.resolve("config.yml")).contains("mapType"));
    }

    @Test
    void addsMissingBundledKeysWithoutTouchingClientsOrExistingValues() throws Exception {
        Files.writeString(directory.resolve("config.yml"), """
                proxy:
                  bind-address: 0.0.0.0
                  port: 25607
                  shared-secret: test-shared-secret-do-not-use-in-prod
                  security:
                    max-auth-failures: 9
                clients:
                  lobby:
                    enabled: true
                    url: ws://127.0.0.1:26525/ws
                    verify-ssl: false
                web:
                  server-name: Borrelbuurt Proxy
                """, StandardCharsets.UTF_8);

        VelocityConfigFile config = new VelocityConfigFile(directory.toFile());
        assertFalse(config.has("proxy.security.auth-type"));

        VelocityConfigFile.MigrationReport report = config.migrateFromBundledDefaults("proxy");
        config.save();

        assertTrue(report.migrated());
        assertTrue(report.addedKeys() > 0);
        assertFalse(report.backupPath().isBlank());
        assertEquals("password", config.getString("proxy.security.auth-type"));
        assertEquals(7, config.getInt("proxy.security.token-lifetime-days", -1));
        assertEquals(9, config.getInt("proxy.security.max-auth-failures", -1));
        assertEquals("Borrelbuurt Proxy", config.getString("web.server-name"));
        assertEquals("test-shared-secret-do-not-use-in-prod", config.getString("proxy.shared-secret"));
        assertEquals("ws://127.0.0.1:26525/ws", config.getString("clients.lobby.url"));
        assertFalse(config.has("clients.default.url"));
        assertFalse(config.has("clients.lobby.port"));

        assertFalse(config.migrateFromBundledDefaults("proxy").migrated());
    }

    @Test
    void detectsCorruptionHelpers() {
        JSONObject broken = new JSONObject()
                .put("mapType", "class java.util.HashMap")
                .put("empty", false)
                .put("proxy", new JSONObject().put("join-timeout-seconds", 60));
        assertTrue(VelocityConfigFile.looksCorruptedOrIncomplete(broken));

        JSONObject lostEverything = new JSONObject()
                .put("proxy", new JSONObject().put("join-timeout-seconds", 60))
                .put("web", new JSONObject().put("server-name", "Simple Voice Chat"));
        assertTrue(VelocityConfigFile.looksCorruptedOrIncomplete(lostEverything));

        JSONObject clientsOnly = new JSONObject()
                .put("clients", new JSONObject().put("lobby", new JSONObject().put("url", "ws://x")));
        assertFalse(VelocityConfigFile.looksCorruptedOrIncomplete(clientsOnly));

        JSONObject ok = new JSONObject()
                .put("proxy", new JSONObject().put("port", 25607).put("bind-address", "0.0.0.0"))
                .put("clients", new JSONObject().put("lobby", new JSONObject().put("url", "ws://x")));
        assertFalse(VelocityConfigFile.looksCorruptedOrIncomplete(ok));
    }
}
