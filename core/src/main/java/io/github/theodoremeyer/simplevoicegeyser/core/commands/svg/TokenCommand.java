package io.github.theodoremeyer.simplevoicegeyser.core.commands.svg;

import io.github.theodoremeyer.simplevoicegeyser.common.auth.AuthTokens;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.chat.SvgColor;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.Sender;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.CommandArgs;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.SubCommand;
import io.github.theodoremeyer.simplevoicegeyser.core.server.servlets.JettyWebSocket;

import java.util.List;

public final class TokenCommand implements SubCommand {

    public TokenCommand() {}

    @Override
    public String name() {
        return "token";
    }

    @Override
    public boolean execute(CommandArgs args) {
        Sender sender = args.getSender();

        if (!(sender instanceof SvgPlayer player)) {
            reply(sender, SvgColor.RED + "Only players can use login codes.");
            return true;
        }
        if (!JettyWebSocket.AUTHENTICATOR.isTokenMode()) {
            reply(sender, SvgColor.RED + "Token login is off. This server uses passwords: /svg pswd <password>");
            return true;
        }

        AuthTokens tokens = JettyWebSocket.AUTHENTICATOR.tokens();
        String action = args.get("action");

        if (action == null) {
            reply(sender, AuthTokens.codeMessage(tokens.newCode(player.getUniqueId(), player.getName()), player.getName()));
        } else if (action.equalsIgnoreCase("list")) {
            List<AuthTokens.Session> sessions = tokens.list(player.getUniqueId());
            if (sessions.isEmpty()) {
                reply(sender, "No saved browser logins.");
            }
            for (int i = 0; i < sessions.size(); i++) {
                reply(sender, AuthTokens.describe(i + 1, sessions.get(i)));
            }
        } else if (action.equalsIgnoreCase("revoke")) {
            revoke(sender, tokens, player, args.get("target"));
        } else {
            reply(sender, SvgColor.RED + "Usage: /svg token [list | revoke <number|all>]");
        }
        return true;
    }

    private void revoke(Sender sender, AuthTokens tokens, SvgPlayer player, String target) {
        int number;
        if ("all".equalsIgnoreCase(target)) {
            number = 0;
        } else {
            try {
                number = Integer.parseInt(target == null ? "" : target);
            } catch (NumberFormatException e) {
                number = -1;
            }
            if (number < 1) {
                reply(sender, SvgColor.RED + "Usage: /svg token revoke <number|all>");
                return;
            }
        }
        int removed = tokens.revoke(player.getUniqueId(), number);
        reply(sender, removed == 0 ? "No such saved login." : "Removed " + removed + " saved login(s).");
    }

    private static void reply(Sender sender, String message) {
        sender.sendMessage(SvgCore.getPrefix() + message);
    }
}
