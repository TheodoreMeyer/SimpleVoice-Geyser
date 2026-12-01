package io.github.theodoremeyer.simplevoicegeyser.velocity;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import io.github.theodoremeyer.simplevoicegeyser.velocity.geyser.GeyserForms;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.data.ProxyPasswordStore;
import io.github.theodoremeyer.simplevoicegeyser.velocity.impl.sender.VelocityPlayer;
import net.kyori.adventure.text.Component;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Velocity {@code /svg} command + legacy chat intercept for password forms.
 * <p>
 * {@code /svg reload} reloads proxy {@code config.yml} and restarts the proxy
 * web server (console always allowed; players need {@code svg.admin}).
 * Password commands stay on the proxy store; other player subcommands can still
 * be forwarded to the backend via the chat intercept path when useful.
 */
public final class VelocityCommand implements SimpleCommand {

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

    @Override
    public void execute(Invocation invocation) {
        CommandSource source = invocation.source();
        String[] args = invocation.arguments();

        if (args.length == 0) {
            if (source instanceof Player player
                    && bedrockPasswordForms != null
                    && bedrockPasswordForms.openBedrockPasswordForm(player)) {
                return;
            }
            source.sendMessage(Component.text("Usage: /svg reload | /svg pswd <password>"));
            return;
        }

        if (RELOAD_SUBCOMMAND.equalsIgnoreCase(args[0])) {
            runReload(source);
            return;
        }

        if (PASSWORD_SUBCOMMAND.equalsIgnoreCase(args[0])) {
            if (!(source instanceof Player player)) {
                source.sendMessage(Component.text("Password can only be set by an online player."));
                return;
            }
            if (args.length == 1
                    && bedrockPasswordForms != null
                    && bedrockPasswordForms.openBedrockPasswordForm(player)) {
                return;
            }
            handlePasswordCommand(new VelocityPlayer(player), prependRoot(args));
            return;
        }

        source.sendMessage(Component.text("Unknown subcommand. Usage: /svg reload | /svg pswd <password>"));
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length <= 1) {
            String partial = args.length == 0 ? "" : args[0].toLowerCase();
            return List.of(RELOAD_SUBCOMMAND, PASSWORD_SUBCOMMAND).stream()
                    .filter(s -> s.startsWith(partial))
                    .toList();
        }
        return List.of();
    }

    @Override
    public CompletableFuture<List<String>> suggestAsync(Invocation invocation) {
        return CompletableFuture.completedFuture(suggest(invocation));
    }

    @Override
    public boolean hasPermission(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length >= 1 && RELOAD_SUBCOMMAND.equalsIgnoreCase(args[0])) {
            CommandSource source = invocation.source();
            return !(source instanceof Player) || source.hasPermission("svg.admin");
        }
        return true;
    }

    /**
     * Keep intercepting player chat for {@code /svg pswd} so Bedrock forms still win
     * before anything is forwarded, and so bare {@code /svg} can open the form.
     */
    @Subscribe
    public void onCommandExecute(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player player)) {
            return;
        }

        String command = event.getCommand();
        if (command == null || command.isBlank()) {
            return;
        }

        String[] args = command.trim().split("\\s+");
        if (args.length == 0 || !ROOT_COMMAND.equalsIgnoreCase(args[0])) {
            return;
        }

        // Registered SimpleCommand already owns reload; deny duplicate forward.
        if (args.length >= 2 && RELOAD_SUBCOMMAND.equalsIgnoreCase(args[1])) {
            event.setResult(CommandExecuteEvent.CommandResult.denied());
            runReload(player);
            return;
        }

        if (args.length == 1) {
            if (bedrockPasswordForms != null && bedrockPasswordForms.openBedrockPasswordForm(player)) {
                event.setResult(CommandExecuteEvent.CommandResult.denied());
            } else {
                event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
            }
            return;
        }

        if (!PASSWORD_SUBCOMMAND.equalsIgnoreCase(args[1])) {
            event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
            return;
        }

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

    /** Convert SimpleCommand args {@code [pswd, ...]} into intercept-style {@code [svg, pswd, ...]}. */
    private static String[] prependRoot(String[] args) {
        String[] full = new String[args.length + 1];
        full[0] = ROOT_COMMAND;
        System.arraycopy(args, 0, full, 1, args.length);
        return full;
    }
}
