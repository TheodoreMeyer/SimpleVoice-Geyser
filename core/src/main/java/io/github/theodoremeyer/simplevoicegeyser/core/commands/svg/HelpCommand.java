package io.github.theodoremeyer.simplevoicegeyser.core.commands.svg;

import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.chat.SvgColor;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.Sender;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.CommandArgs;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.SubCommand;

/**
 * Represents /svg help
 */
public final class HelpCommand implements SubCommand {

    /**
     * Create a no-arg instance of this class
     */
    public HelpCommand() {}

    /**
     * Get sub command name
     * @return help
     */
    @Override
    public String name() {
        return "help";
    }

    /**
     * Execute this sub command
     * @param args args to execute with
     * @return success
     */
    @Override
    public boolean execute(CommandArgs args) {
        Sender sender = args.getSender();
        sender.sendMessage(SvgCore.getPrefix() + SvgColor.AQUA + " " + SvgColor.BOLD + "Commands");
        sender.sendMessage(SvgColor.GRAY + "----------------------------------");

        if (SvgCore.getCommand().isEnabled("pswd")) {
            sender.sendMessage(SvgColor.YELLOW + "/svg pswd <password> "
                    + SvgColor.GRAY + "- Set your voice chat password");
        }

        if (SvgCore.getCommand().isEnabled("token")) {
            sender.sendMessage(SvgColor.YELLOW + "/svg token <new|list|revoke <n|all>> "
                    + SvgColor.GRAY + "- Get a web login code or manage saved logins");
        }

        sender.sendMessage(SvgColor.YELLOW + "/svg cgroup -name <name> [-t type] [-p password] [-ps] "
                + SvgColor.GRAY + "- Create a voice chat svg");

        sender.sendMessage(SvgColor.YELLOW + "/svg jgroup <name> [password] "
                + SvgColor.GRAY + "- Join a voice chat svg");

        sender.sendMessage(SvgColor.YELLOW + "/svg lgroup "
                + SvgColor.GRAY + "- Leave your current svg");

        sender.sendMessage(SvgColor.YELLOW + "/svg help "
                + SvgColor.GRAY + "- Show this help menu");

        sender.sendMessage(SvgColor.YELLOW + "/svg reload "
                + SvgColor.GRAY + "- Reload the plugin");

        sender.sendMessage(SvgColor.YELLOW + "/svg checkUpdate "
                + SvgColor.GRAY + "- Check for a update on modrinth");

        return true;
    }
}