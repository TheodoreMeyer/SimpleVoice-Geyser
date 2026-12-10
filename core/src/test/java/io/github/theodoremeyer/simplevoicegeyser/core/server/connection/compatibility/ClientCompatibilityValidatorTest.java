package io.github.theodoremeyer.simplevoicegeyser.core.server.connection.compatibility;

import io.github.theodoremeyer.simplevoicegeyser.common.ConnectionStates;
import io.github.theodoremeyer.simplevoicegeyser.core.BuildInfo;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ClientCompatibilityValidatorTest {

    private static final String SERVER_VERSION = BuildInfo.PROJECT_VERSION;//"0.1.3";
    private static final String BUILD_ID = BuildInfo.BUILD_ID;//"server-build";
    private static final ClientTypePolicy ALLOW_ALL =
            new ClientTypePolicy(true, List.of());

    @Test
    void rejectsLegacyBrowserJoinWithoutClientType() {
        ClientCompatibilityResult result = validate(new JSONObject()
                .put("type", "join")
                .put("username", "PlayerName")
                .put("password", "secret")
                .put("build", BUILD_ID));

        assertInvalidClientInfo(result);
    }

    @Test
    void acceptsWebClientTypeWithMatchingBuild() {
        ClientCompatibilityResult result = validate(joinWithClientType(new JSONObject()
                .put("type", "Web")
                .put("serverVersion", SERVER_VERSION)
                .put("serverBuild", BUILD_ID)));

        assertTrue(result.accepted());
        assertEquals(ClientIdentity.web(SERVER_VERSION, BUILD_ID), result.identity());
    }

    @Test
    void acceptsWebClientTypeWithMismatchedBuildWhenVersionsMatch() {
        ClientCompatibilityResult result = validate(joinWithClientType(new JSONObject()
                .put("type", "Web")
                .put("serverVersion", SERVER_VERSION)
                .put("serverBuild", "other-build")));

        assertTrue(result.accepted());
        assertEquals(ClientIdentity.web(SERVER_VERSION, "other-build"), result.identity());
    }

    @Test
    void acceptsWebPatchAndGitDifferenceWhenLatestIsNotRequired() {
        ClientCompatibilityResult result = ClientCompatibilityValidator.validate(
                joinWithClientType(new JSONObject()
                        .put("type", "Web")
                        .put("serverVersion", "0.2.8")
                        .put("serverBuild", "different-git-hash")),
                "0.2.0",
                ALLOW_ALL,
                false);
        assertTrue(result.accepted());
    }

    @Test
    void requiresExactReleaseButNotGitHashWhenLatestIsRequired() {
        ClientCompatibilityResult matchingRelease = ClientCompatibilityValidator.validate(
                joinWithClientType(new JSONObject()
                        .put("type", "Web")
                        .put("serverVersion", "0.2.0")
                        .put("serverBuild", "different-git-hash")),
                "0.2.0",
                ALLOW_ALL,
                true);
        ClientCompatibilityResult wrongPatch = ClientCompatibilityValidator.validate(
                joinWithClientType(new JSONObject()
                        .put("type", "Web")
                        .put("serverVersion", "0.2.1")
                        .put("serverBuild", BUILD_ID)),
                "0.2.0",
                ALLOW_ALL,
                true);
        assertTrue(matchingRelease.accepted());
        assertFalse(wrongPatch.accepted());
    }

    @Test
    void rejectsWebClientTypeWithoutServerVersionAsInvalidClientInfo() {
        ClientCompatibilityResult result = validate(joinWithClientType(new JSONObject()
                .put("type", "Web")
                .put("serverBuild", BUILD_ID)));

        assertInvalidClientInfo(result);
    }

    @Test
    void acceptsSvgAppClientTypeWithoutBrowserBuild() {
        ClientCompatibilityResult result = validate(joinWithClientType(new JSONObject()
                .put("type", "Svg-App")
                .put("serverVersion", SERVER_VERSION)));

        assertTrue(result.accepted());
        assertEquals(ClientIdentity.svgApp(SERVER_VERSION, ""), result.identity());
    }

    @Test
    void rejectsSvgAppServerVersionMismatchAsAppProtocolUnsupported() {
        ClientCompatibilityResult result = validate(joinWithClientType(new JSONObject()
                .put("type", "Svg-App")
                .put("serverVersion", "0.1.1")));

        assertFalse(result.accepted());
        assertEquals("This client targets an incompatible server release. Update required.", result.message());
        assertEquals(ConnectionStates.DisconnectCodes.OUTDATED_CLIENT.getCode(), result.closeCode());
        assertEquals("update_required", result.closeReason());
    }

    @Test
    void acceptsSvgAppSameMajorMinorWhenRequireLatestIsFalse() {
        ClientCompatibilityResult result = ClientCompatibilityValidator.validate(
                joinWithClientType(new JSONObject()
                        .put("type", "Svg-App")
                        .put("serverVersion", "0.2.1")),
                "0.2.0-SNAPSHOT",
                ALLOW_ALL,
                false
        );

        assertTrue(result.accepted());
        assertEquals(ClientIdentity.svgApp("0.2.1", ""), result.identity());
    }

    @Test
    void rejectsSvgAppOtherMajorMinorWhenRequireLatestIsFalse() {
        ClientCompatibilityResult result = ClientCompatibilityValidator.validate(
                joinWithClientType(new JSONObject()
                        .put("type", "Svg-App")
                        .put("serverVersion", "0.1.4")),
                "0.2.0-SNAPSHOT",
                ALLOW_ALL,
                false
        );

        assertFalse(result.accepted());
        assertEquals("update_required", result.closeReason());
    }

    @Test
    void rejectsSvgAppPatchMismatchWhenRequireLatestIsTrue() {
        ClientCompatibilityResult result = ClientCompatibilityValidator.validate(
                joinWithClientType(new JSONObject()
                        .put("type", "Svg-App")
                        .put("serverVersion", "0.2.1")),
                "0.2.0-SNAPSHOT",
                ALLOW_ALL,
                true
        );

        assertFalse(result.accepted());
        assertEquals("update_required", result.closeReason());
    }

    @Test
    void rejectsNonObjectClientTypeAsInvalidClientInfo() {
        assertInvalidClientInfo(validate(new JSONObject()
                .put("type", "join")
                .put("username", "PlayerName")
                .put("password", "secret")
                .put("clientType", "Svg-App")));
    }

    @Test
    void rejectsMissingOrBlankClientTypeAsInvalidClientInfo() {
        assertInvalidClientInfo(validate(joinWithClientType(new JSONObject()
                .put("serverVersion", SERVER_VERSION))));

        assertInvalidClientInfo(validate(joinWithClientType(new JSONObject()
                .put("type", "   ")
                .put("serverVersion", SERVER_VERSION))));
    }

    @Test
    void rejectsUnknownClientTypeAsUnsupportedClientType() {
        ClientCompatibilityResult result = validate(joinWithClientType(new JSONObject()
                .put("type", "iOS")
                .put("serverVersion", SERVER_VERSION)));

        assertUnsupportedClientType(result);
    }

    @Test
    void rejectsOldAndroidClientMetadataAsInvalidClientInfo() {
        ClientCompatibilityResult result = validate(new JSONObject()
                .put("type", "join")
                .put("username", "PlayerName")
                .put("password", "secret")
                .put("client", new JSONObject()
                        .put("kind", "android")
                        .put("version", "1.0.0")
                        .put("protocol", 1)));

        assertInvalidClientInfo(result);
    }

    @Test
    void blacklistRejectsListedClientType() {
        ClientCompatibilityResult result = validate(
                joinWithClientType(new JSONObject()
                        .put("type", "Svg-App")
                        .put("serverVersion", SERVER_VERSION)),
                new ClientTypePolicy(true, List.of("Svg-App"))
        );

        assertUnsupportedClientType(result);
    }

    @Test
    void whitelistAcceptsOnlyListedClientTypes() {
        ClientCompatibilityResult accepted = validate(
                joinWithClientType(new JSONObject()
                        .put("type", "Svg-App")
                        .put("serverVersion", SERVER_VERSION)),
                new ClientTypePolicy(false, List.of("Svg-App"))
        );
        ClientCompatibilityResult rejected = validate(
                joinWithClientType(new JSONObject()
                        .put("type", "Web")
                        .put("serverVersion", SERVER_VERSION)
                        .put("serverBuild", BUILD_ID)),
                new ClientTypePolicy(false, List.of("Svg-App"))
        );

        assertTrue(accepted.accepted());
        assertUnsupportedClientType(rejected);
    }

    private static ClientCompatibilityResult validate(JSONObject join) {
        return validate(join, ALLOW_ALL);
    }

    private static ClientCompatibilityResult validate(JSONObject join, ClientTypePolicy policy) {
        return ClientCompatibilityValidator.validate(join, SERVER_VERSION, policy);
    }

    private static JSONObject joinWithClientType(JSONObject clientType) {
        return new JSONObject()
                .put("type", "join")
                .put("username", "PlayerName")
                .put("password", "secret")
                .put("clientType", clientType);
    }

    private static void assertInvalidClientInfo(ClientCompatibilityResult result) {
        assertFalse(result.accepted());
        assertEquals("Invalid client information.", result.message());
        assertEquals(ConnectionStates.DisconnectCodes.PACKET_ERROR.getCode(), result.closeCode());
        assertEquals("invalid_client_info", result.closeReason());
    }

    private static void assertUnsupportedClientType(ClientCompatibilityResult result) {
        assertFalse(result.accepted());
        assertEquals("Unsupported client type.", result.message());
        assertEquals(ConnectionStates.DisconnectCodes.PACKET_ERROR.getCode(), result.closeCode());
        assertEquals("unsupported_client_type", result.closeReason());
    }

    private static void assertUpdateRequired(ClientCompatibilityResult result, String message) {
        assertFalse(result.accepted());
        assertEquals(message, result.message());
        assertEquals(ConnectionStates.DisconnectCodes.OUTDATED_CLIENT.getCode(), result.closeCode());
        assertEquals("update_required", result.closeReason());
    }
}
