package io.github.theodoremeyer.simplevoicegeyser.core.server.connection.compatibility;

import io.github.theodoremeyer.simplevoicegeyser.common.ConnectionStates;
import org.json.JSONObject;

/**
 * Validates the client-reported server release against the current release policy.
 */
public final class ClientCompatibilityValidator {

    private static final String WEB_TYPE = "Web";
    private static final String SVG_APP_TYPE = "Svg-App";

    private static final ClientCompatibilityResult INVALID_CLIENT_INFO =
            ClientCompatibilityResult.rejected(
                    "Invalid client information.",
                    ConnectionStates.DisconnectCodes.PACKET_ERROR.getCode(),
                    "invalid_client_info"
            );

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private ClientCompatibilityValidator() {}

    /**
     * Validate the client's target release version.
     * When latest is required the release must match exactly; otherwise major and minor must match.
     *
     * @param join join packet
     * @param expectedServerVersion expected version
     * @param policy type policy
     * @return Result
     */
    public static ClientCompatibilityResult validate(
            JSONObject join,
            String expectedServerVersion,
            ClientTypePolicy policy
    ) {
        return validate(join, expectedServerVersion, policy, true);
    }

    /**
     * Validate client compatibility.
     *
     * @param join join packet
     * @param expectedServerVersion expected plugin version
     * @param policy type policy
     * @param requireLatest when true, Svg-App must match expected version exactly;
     *                      when false, same major.minor (any patch) is accepted
     * @return result
     */
    public static ClientCompatibilityResult validate(
            JSONObject join,
            String expectedServerVersion,
            ClientTypePolicy policy,
            boolean requireLatest
    ) {
        if (!join.has("clientType")) {
            return INVALID_CLIENT_INFO;
        }

        Object rawClientType = join.opt("clientType");
        if (!(rawClientType instanceof JSONObject clientType)) {
            return INVALID_CLIENT_INFO;
        }

        Object rawType = clientType.opt("type");
        if (!(rawType instanceof String typeValue) || typeValue.trim().isEmpty()) {
            return INVALID_CLIENT_INFO;
        }

        String type = typeValue.trim();
        if (!WEB_TYPE.equals(type) && !SVG_APP_TYPE.equals(type)) {
            return ClientCompatibilityResult.rejected(
                    "Unsupported client type.",
                    ConnectionStates.DisconnectCodes.PACKET_ERROR.getCode(),
                    "unsupported_client_type"
            );
        }

        if (policy != null && !policy.allows(type)) {
            return ClientCompatibilityResult.rejected(
                    "Unsupported client type.",
                    ConnectionStates.DisconnectCodes.PACKET_ERROR.getCode(),
                    "unsupported_client_type"
            );
        }

        return switch (type) {
            case WEB_TYPE -> validateBrowser(expectedServerVersion, policy, clientType, requireLatest);
            case SVG_APP_TYPE -> validateSvgApp(clientType, expectedServerVersion, requireLatest);
            default -> throw new IllegalStateException("Unexpected client type: " + type);
        };
    }

    private static ClientCompatibilityResult validateBrowser(
            String expectedServerVersion,
            ClientTypePolicy policy,
            JSONObject clientType,
            boolean requireLatest
    ) {
        if (policy != null && !policy.allows(WEB_TYPE)) {
            return ClientCompatibilityResult.rejected(
                    "Unsupported client type.",
                    ConnectionStates.DisconnectCodes.PACKET_ERROR.getCode(),
                    "unsupported_client_type"
            );
        }

        String clientBuild = clientType.optString("serverBuild", "");

        if (clientBuild.isEmpty()) {
            return ClientCompatibilityResult.rejected(
                    "Client missing build id. Update required.",
                    ConnectionStates.DisconnectCodes.OUTDATED_CLIENT.getCode(),
                    "update_required"
            );
        }

        String serverVersion = expectedServerVersion;
        Object rawServerVersion = clientType.opt("serverVersion");
        if (!(rawServerVersion instanceof String version) || version.trim().isEmpty()) {
            return INVALID_CLIENT_INFO;
        }
        serverVersion = version.trim();

        if (!compatibleVersion(expectedServerVersion, serverVersion, requireLatest)) {
            return ClientCompatibilityResult.rejected(
                    "This client targets an incompatible server release. Update required.",
                    ConnectionStates.DisconnectCodes.OUTDATED_CLIENT.getCode(),
                    "update_required"
            );
        }

        return ClientCompatibilityResult.accepted(ClientIdentity.web(serverVersion, clientBuild));
    }

    private static ClientCompatibilityResult validateSvgApp(
            JSONObject clientType,
            String expectedServerVersion,
            boolean requireLatest
    ) {
        Object rawServerVersion = clientType.opt("serverVersion");
        if (!(rawServerVersion instanceof String serverVersion) || serverVersion.trim().isEmpty()) {
            return INVALID_CLIENT_INFO;
        }

        String trimmed = serverVersion.trim();
        if (!compatibleVersion(expectedServerVersion, trimmed, requireLatest)) {
            return ClientCompatibilityResult.rejected(
                    "This client targets an incompatible server release. Update required.",
                    ConnectionStates.DisconnectCodes.OUTDATED_CLIENT.getCode(),
                    "update_required"
            );
        }

        return ClientCompatibilityResult.accepted(
                ClientIdentity.svgApp(trimmed, clientType.optString("serverBuild", ""))
        );
    }

    private static String releaseVersion(String value) {
        String version = value == null ? "" : value.trim();
        int hash = version.indexOf('#');
        if (hash >= 0) version = version.substring(0, hash);
        int suffix = version.indexOf('-');
        if (suffix >= 0) version = version.substring(0, suffix);
        return version;
    }

    private static boolean compatibleVersion(String expected, String actual, boolean requireLatest) {
        return requireLatest
                ? releaseVersion(expected).equals(releaseVersion(actual))
                : sameMajorMinor(expected, actual);
    }

    /**
     * Compares Major.minor (ignores patch and any -SNAPSHOT / -fork suffix on either side).
     */
    static boolean sameMajorMinor(String expected, String actual) {
        String left = majorMinor(expected);
        String right = majorMinor(actual);
        return !left.isEmpty() && left.equals(right);
    }

    private static String majorMinor(String version) {
        if (version == null || version.isBlank()) {
            return "";
        }
        String core = version.trim();
        int dash = core.indexOf('-');
        if (dash >= 0) {
            core = core.substring(0, dash);
        }
        String[] parts = core.split("\\.");
        if (parts.length < 2) {
            return core;
        }
        return parts[0] + "." + parts[1];
    }
}
