package io.github.theodoremeyer.simplevoicegeyser.velocity;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthTokens;
import io.github.theodoremeyer.simplevoicegeyser.velocity.geyser.GeyserForms;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.ProxyPasswordStore;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.sender.VelocityPlayer;
import net.kyori.adventure.text.Component;

import java.util.Arrays;
import java.util.List;

/**
 * Intercepts {@code /svg} on Velocity via {@link CommandExecuteEvent} only
 * (no CommandManager registration), so backend {@code /svg} commands and
 * tab-complete keep working through the proxy.
 * <p>
 * Handles proxy password store, {@code /svg token} login codes + {@code /svg reload}. Other player subcommands
 * are forwarded to the backend.
 */
public final class VelocityCommand {

    private static final String ROOT_COMMAND = "svg";
    private static final String PASSWORD_SUBCOMMAND = "pswd";
    private static final String TOKEN_SUBCOMMAND = "token";
    private static final String RELOAD_SUBCOMMAND = "reload";
    private static final String UNKNOWN_SUBCOMMAND = "Unknown subcommand. Try /svg help";

    private final VelocityPlugin plugin;
    private final ProxyPasswordStore passwordStore;
    private final GeyserForms bedrockPasswordForms;

    public VelocityCommand(VelocityPlugin plugin, ProxyPasswordStore passwordStore, GeyserForms bedrockPasswordForms) {
        this.plugin = plugin;
        this.passwordStore = passwordStore;
        this.bedrockPasswordForms = bedrockPasswordForms;
    }

    @Subscribe
    public void onCommandExecute(CommandExecuteEvent event) {
        String command = event.getCommand();
        if (command == null || command.isBlank()) {
            return;
        }

        String[] args = command.trim().split("\\s+");
        if (args.length == 0 || !ROOT_COMMAND.equalsIgnoreCase(args[0])) {
            return;
        }

        CommandSource source = event.getCommandSource();

        // Proxy-side reload (console always; players need svg.admin).
        if (args.length >= 2 && RELOAD_SUBCOMMAND.equalsIgnoreCase(args[1])) {
            event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
            runReload(source);
            return;
        }

        // The only intercepted command that consoles can use is reload.
        if (!(source instanceof Player player)) {
            event.setResult(CommandExecuteEvent.CommandResult.denied());
            source.sendMessage(Component.text("Usage (proxy console): svg reload"));
            return;
        }

        // Bare /svg: Bedrock form on proxy, otherwise forward to backend.
        if (args.length == 1) {
            if (plugin.authMode().password() && bedrockPasswordForms != null
                    && bedrockPasswordForms.openBedrockPasswordForm(player)) {
                event.setResult(CommandExecuteEvent.CommandResult.denied());
            } else {
                event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
            }
            return;
        }

        if (TOKEN_SUBCOMMAND.equalsIgnoreCase(args[1])) {
            event.setResult(CommandExecuteEvent.CommandResult.denied());
            if (plugin.authMode().token()) {
                handleTokenCommand(new VelocityPlayer(player), args);
            } else {
                player.sendMessage(Component.text(UNKNOWN_SUBCOMMAND));
            }
            return;
        }

        // Non-password subcommands stay on the backend (keeps tab-complete / UX).
        if (!PASSWORD_SUBCOMMAND.equalsIgnoreCase(args[1])) {
            event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
            return;
        }

        // Password commands belong to the proxy auth store.
        event.setResult(CommandExecuteEvent.CommandResult.denied());

        if (!plugin.authMode().password()) {
            player.sendMessage(Component.text(UNKNOWN_SUBCOMMAND));
            return;
        }

        if (args.length == 2
                && bedrockPasswordForms != null
                && bedrockPasswordForms.openBedrockPasswordForm(player)) {
            return;
        }

        handlePasswordCommand(new VelocityPlayer(player), args);
    }

    private void runReload(CommandSource source) {
        if (source instanceof Player player && !player.hasPermission("svg.admin")) {
            source.sendMessage(Component.text("You don't have permission to use this command (svg.admin)."));
            return;
        }

        VelocityPlugin.ReloadResult result = plugin.reloadProxy();
        source.sendMessage(Component.text("[SVG] Reloaded Velocity proxy config."));
        if (result.webRestarted()) {
            source.sendMessage(Component.text(
                    "[SVG] Web server restarted (bind/port/ssl changed). "
                            + "Connected web clients were disconnected and must rejoin."
            ));
        } else if (result.message() != null && result.message().toLowerCase().contains("failed")) {
            source.sendMessage(Component.text(
                    "[SVG] Config reloaded, but the web server could not be restarted. "
                            + "Check the console and restart Velocity if needed."
            ));
        } else {
            source.sendMessage(Component.text(
                    "[SVG] Web server kept running — clients/branding/shared-secret apply without disconnect."
            ));
        }
        if (result.message() != null && !result.message().isBlank()) {
            source.sendMessage(Component.text("[SVG] " + result.message()));
        }
    }

    private void handleTokenCommand(VelocityPlayer player, String[] args) {
        AuthTokens tokens = plugin.getAuthTokens();
        String action = args.length >= 3 ? args[2] : null;

        if ("new".equalsIgnoreCase(action)) {
            player.sendMessage(AuthTokens.codeMessage(tokens.newCode(player.getUniqueId(), player.getName())));
        } else if ("list".equalsIgnoreCase(action)) {
            List<AuthTokens.Session> sessions = tokens.list(player.getUniqueId());
            if (sessions.isEmpty()) {
                player.sendMessage("No saved browser logins.");
            }
            for (int i = 0; i < sessions.size(); i++) {
                player.sendMessage(AuthTokens.describe(i + 1, sessions.get(i)));
            }
        } else if ("revoke".equalsIgnoreCase(action) && args.length >= 4) {
            int number = "all".equalsIgnoreCase(args[3]) ? 0 : parseNumber(args[3]);
            if (number < 0) {
                player.sendMessage("Usage: /svg token revoke <number|all>");
                return;
            }
            int removed = tokens.revoke(player.getUniqueId(), number);
            player.sendMessage(removed == 0 ? "No such saved login." : "Removed " + removed + " saved login(s).");
        } else {
            player.sendMessage("Usage: /svg token <new | list | revoke <number|all>>");
        }
    }

    private static int parseNumber(String text) {
        try {
            int n = Integer.parseInt(text);
            return n >= 1 ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void handlePasswordCommand(VelocityPlayer player, String[] args) {
        String password = String.join(
                " ",
                Arrays.copyOfRange(args, 2, args.length)
        );

        if (password.isBlank()) {
            player.sendMessage("Usage: /svg pswd <password>");
            player.sendMessage("Password must be between 8 and 32 characters.");
            return;
        }

        if (!isPasswordLengthValid(password)) {
            player.sendMessage("Password must be between 8 and 32 characters.");
            return;
        }

        passwordStore.setPassword(
                player.getUniqueId(),
                player.getName(),
                password
        );
        player.sendMessage("Password set successfully.");
    }

    public boolean isPasswordLengthValid(String password) {
        return password != null && password.length() >= 8 && password.length() <= 32;
    }
}
