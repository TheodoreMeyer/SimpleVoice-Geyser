package io.github.theodoremeyer.simplevoicegeyser.velocity;

import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.VelocityConfigFile;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
                    "shared_secret": "CkS9khvv6K2n3qZ090W2ls3Psp8QwpV3wjg7DNExdTI",
                    "join-timeout-seconds": 60,
                    "bind_address": "0.0.0.0"
                  },
                  "clients": {
                    "lobby": {
                      "verify_ssl": false,
                      "enabled": true,
                      "url": "ws://31.57.34.74:26525/ws"
                    },
                    "minigames": {
                      "verify_ssl": false,
                      "enabled": true,
                      "url": "ws://31.57.34.81:25610/ws"
                    }
                  },
                  "web": {
                    "server-name": "Borrelbuurt Proxy",
                    "default-theme": "dark",
                    "show-contributors": true,
                    "contributors-repo": "TheodoreMeyer/SimpleVoice-Geyser",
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
        assertEquals("CkS9khvv6K2n3qZ090W2ls3Psp8QwpV3wjg7DNExdTI", first.getString("proxy.shared-secret"));
        assertEquals("ws://31.57.34.74:26525/ws", first.getString("clients.lobby.url"));
        assertEquals("Borrelbuurt Proxy", first.getString("web.server-name"));
        assertTrue(Files.exists(directory.resolve("config.yml")));
        assertTrue(Files.exists(directory.resolve("config.json.old")));

        String yaml = Files.readString(directory.resolve("config.yml"), StandardCharsets.UTF_8);
        assertFalse(yaml.contains("mapType"));
        assertFalse(yaml.contains("empty:"));

        // Second boot must not corrupt via JSONObject bean dump.
        VelocityConfigFile second = new VelocityConfigFile(directory.toFile());
        assertEquals(25607, second.getInt("proxy.port", -1));
        assertEquals("CkS9khvv6K2n3qZ090W2ls3Psp8QwpV3wjg7DNExdTI", second.getString("proxy.shared-secret"));
        assertEquals("ws://31.57.34.81:25610/ws", second.getString("clients.minigames.url"));
        assertEquals("dark", second.getString("web.default-theme"));
    }

    @Test
    void recoversFromCorruptedYamlUsingJsonOld() throws Exception {
        Files.writeString(directory.resolve("config.yml"), """
                # broken
                proxy:
                  shared-secret: B7_TeYIqrU7Lx23b20DMWsiddgGwCPxi9eyOnCN2zLA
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
                    "shared_secret": "CkS9khvv6K2n3qZ090W2ls3Psp8QwpV3wjg7DNExdTI",
                    "bind_address": "0.0.0.0",
                    "join-timeout-seconds": 60,
                    "token-ttl-seconds": 120,
                    "transfer-timeout-seconds": 60
                  },
                  "clients": {
                    "lobby": { "enabled": true, "url": "ws://31.57.34.74:26525/ws", "verify_ssl": false }
                  },
                  "web": { "server-name": "Borrelbuurt Proxy", "default-language": "nl", "default-theme": "dark" },
                  "ssl": { "type": "none" }
                }
                """, StandardCharsets.UTF_8);

        VelocityConfigFile config = new VelocityConfigFile(directory.toFile());
        assertEquals(25607, config.getInt("proxy.port", -1));
        assertEquals("CkS9khvv6K2n3qZ090W2ls3Psp8QwpV3wjg7DNExdTI", config.getString("proxy.shared-secret"));
        assertEquals("Borrelbuurt Proxy", config.getString("web.server-name"));
        assertEquals("ws://31.57.34.74:26525/ws", config.getString("clients.lobby.url"));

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
                  shared-secret: CkS9khvv6K2n3qZ090W2ls3Psp8QwpV3wjg7DNExdTI
                clients:
                  lobby:
                    enabled: true
                    url: ws://31.57.34.74:26525/ws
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
