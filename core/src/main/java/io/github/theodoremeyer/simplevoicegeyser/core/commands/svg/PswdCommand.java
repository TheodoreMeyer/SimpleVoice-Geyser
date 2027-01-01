package io.github.theodoremeyer.simplevoicegeyser.core.commands.svg;

import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.chat.SvgColor;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.Sender;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.CommandArgs;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.SubCommand;
import io.github.theodoremeyer.simplevoicegeyser.core.geyser.FormHandler;
import io.github.theodoremeyer.simplevoicegeyser.core.geyser.GeyserHook;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;

import java.util.UUID;

/**
 * represents /svg pswd
 * TODO: Secure from seeing password in logs
 */
public final class PswdCommand implements SubCommand {

    private final FormHandler formHandler;

    /**
     * Create the default password command
     */
    public PswdCommand() {
        this.formHandler = GeyserHook.getFormHandler();
    }

    /**
     * name of sub command
     * @return pswd
     */
    @Override
    public String name() {
        return "pswd";
    }

    @Override
    public boolean enabled() {
        return JettyWebSocket.AUTHENTICATOR.mode().password();
    }

    /**
     * Execute this sub command
     * @param args args to execute with
     * @return success
     */
    @Override
    public boolean execute(CommandArgs args) {
        Sender sender = args.getSender();

        if (!(sender instanceof SvgPlayer player)) {
            sender.sendMessage(SvgCore.getPrefix() + SvgColor.RED +
                    "Only players can set their password.");
            return true;
        }

        String password = args.get("password");

        if (password == null || password.isBlank()) {
            UUID uuid = player.getUniqueId();
            if (GeyserHook.isBedrock(uuid) != null && GeyserHook.isBedrock(uuid)) {
                formHandler.setPassword(player);
            } else {
                sender.sendMessage(SvgCore.getPrefix() + SvgColor.RED +
                        "Usage: /svg pswd <password>");
            }
           return true;
        }

        SvgCore.getPasswordManager().setPassword(player, password);
        JettyWebSocket.AUTHENTICATOR.clearFailures(player.getName());
        return true;
    }
}