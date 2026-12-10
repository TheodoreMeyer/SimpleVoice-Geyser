package io.github.theodoremeyer.simplevoicegeyser.velocity;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import io.github.theodoremeyer.simplevoicegeyser.velocity.geyser.GeyserForms;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.ProxyPasswordStore;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.sender.VelocityPlayer;
import net.kyori.adventure.text.Component;

import java.util.Arrays;

/**
 * Intercepts {@code /svg} on Velocity via {@link CommandExecuteEvent} only
 * (no CommandManager registration), so backend {@code /svg} commands and
 * tab-complete keep working through the proxy.
 * <p>
 * Handles proxy password store + {@code /svg reload}. Other player subcommands
 * are forwarded to the backend.
 */
public final class VelocityCommand {

    private static final String ROOT_COMMAND = "svg";
    private static final String PASSWORD_SUBCOMMAND = "pswd";
    private static final String RELOAD_SUBCOMMAND = "reload";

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
            if (bedrockPasswordForms != null && bedrockPasswordForms.openBedrockPasswordForm(player)) {
                event.setResult(CommandExecuteEvent.CommandResult.denied());
            } else {
                event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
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
