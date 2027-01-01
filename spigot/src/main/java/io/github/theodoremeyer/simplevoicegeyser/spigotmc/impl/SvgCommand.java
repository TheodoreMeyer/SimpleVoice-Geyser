package io.github.theodoremeyer.simplevoicegeyser.spigotmc.impl;

import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.Sender;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.CommandArgs;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.CommandFlagParser;
import io.github.theodoremeyer.simplevoicegeyser.core.geyser.GeyserHook;
import io.github.theodoremeyer.simplevoicegeyser.spigotmc.impl.sender.BukkitConsole;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.checkerframework.checker.nullness.qual.NonNull;

import java.util.*;


public class SvgCommand implements CommandExecutor, TabCompleter {

    //-----
    //COMMAND EXECUTION
     //-----
    @Override
    public boolean onCommand(@NonNull CommandSender sender, @NonNull Command command,
                             @NonNull String s, String @NonNull [] args) {

        if (sender instanceof Player p) {
            SvgPlayer player = SvgCore.getPlayerManager().getPlayer(p.getUniqueId());

            if (player == null) {
                sender.sendMessage("Unable to find the SvgPlayer instance for you. Please try again.");
                return true;
            }

            return onCommand(player, args);

        } else if (sender instanceof ConsoleCommandSender) {
            return onCommand(new BukkitConsole(), args);
        } else {
            sender.sendMessage("Only players and console can use this command.");
            return true;
        }
    }

    public boolean onCommand(Sender sender, String[] args) {

        if (args.length == 0) {
            return SvgCore.getCommand().formOrHelp(sender);
        }

        String sub = args[0];

        // Parse args into CommandArgs
        CommandArgs parsedArgs = parseArgs(new CommandArgs(sub, sender), sub, args);

        if (mayRunPasswordCommand(parsedArgs)) {
            return SvgCore.getCommand().execute(parsedArgs);
        }

        // command handled by mayRunPasswordCommand
        return true;
    }

    /**
     * Spigot-style argument parsing layer
     */
    private CommandArgs parseArgs(CommandArgs out, String sub, String[] args) {

        switch (sub) {
            case "pswd" -> {
                if (args.length < 2) {
                    break;
                }

                boolean hasConfirmation = args.length >= 3 && args[args.length - 1].equalsIgnoreCase("confirm");
                int passwordEnd = hasConfirmation ? args.length - 1 : args.length;
                // Spaces are allowed anywhere in the password, including at either end, to match Velocity
                out.put("password", String.join(" ", Arrays.copyOfRange(args, 1, passwordEnd)));
                if (hasConfirmation) {
                    out.put("confirm", true);
                }
            }

            case "token" -> {
                if (args.length >= 2) {
                    out.put("action", args[1]);
                }
                if (args.length >= 3) {
                    out.put("target", args[2]);
                }
            }

            case "jgroup" -> {
                if (args.length >= 2) {
                    out.put("name", args[1]);
                }
                if (args.length >= 3) {
                    out.put("password", args[2]);
                }
            }

            case "cgroup" -> {
                if (args.length >= 2) {
                    out.put("name", args[1]);
                    out.putAll(CommandFlagParser.parse(CommandFlagParser.CGROUP_FLAGS, Arrays.copyOfRange(args, 2, args.length), 0));
                }
            }
        }

        return out;
    }

    /**
     * Require 'confirm' before /svg pswd with a typed password runs
     * @param args args passed by executor
     * @return if the command may run, false after warning the player to confirm
     */
    private boolean mayRunPasswordCommand(CommandArgs args) {
        if (!args.sub().equalsIgnoreCase("pswd") || !(args.getSender() instanceof SvgPlayer p)
                || !SvgCore.getCommand().isEnabled("pswd")) {
            return true;
        }

        // No password typed: nothing to warn about. PswdCommand opens the Bedrock form or prints usage.
        if (args.get("password") == null) return true;

        //TODO: do not print password to console and drop warning (issues 78 and 84)
        String warning = "WARNING: Passwords entered through this command may appear in console/logs.";
        if (Boolean.TRUE.equals(GeyserHook.isBedrock(p.getUniqueId()))) {
            warning += " For safer setup, use /svg pswd without arguments to open a form.";
        }
        p.sendMessage(SvgCore.getPrefix() + warning);

        if (!args.has("confirm")) {
            p.sendMessage(SvgCore.getPrefix() +
                    "Please add 'confirm' to the end of the command to confirm this command execution.");
            return false;
        }

        return true;
    }

    //---------------
    // TAB COMPLETION
    //---------------
    @Override
    public List<String> onTabComplete(@NonNull CommandSender sender, @NonNull Command command,
                                      @NonNull String alias, String[] args) {

        if (args.length == 1) {
            return suggestSubcommands(args[0], sender);
        }

        String sub = args[0].toLowerCase();

        return switch (sub) {
            case "cgroup" -> suggestCreateGroup(args);
            case "token" -> args.length == 2 && SvgCore.getCommand().isEnabled("token")
                    ? filter(args[1], List.of("new", "list", "revoke"))
                    : Collections.emptyList();
            default -> Collections.emptyList();
        };
    }

    private List<String> suggestSubcommands(String input, CommandSender sender) {
        List<String> suggestions = new ArrayList<>(filter(input, List.of("help", "lgroup", "jgroup", "cgroup")));
        for (String sub : List.of("pswd", "token")) {
            if (SvgCore.getCommand().isEnabled(sub)) {
                suggestions.addAll(filter(input, List.of(sub)));
            }
        }
        if (sender.hasPermission("svg.admin")) {
            suggestions.addAll(filter(input, List.of("checkUpdate", "reload")));
        }
        return suggestions;
    }

    private List<String> suggestCreateGroup(String[] args) {

        // /svg cgroup <name>
        if (args.length == 2) {
            return Collections.emptyList();
        }

        return suggestFlags(args);
    }

    private List<String> filter(String input, List<String> options) {
        String lower = input.toLowerCase();
        return options.stream()
                .filter(opt -> opt.toLowerCase().startsWith(lower))
                .toList();
    }

    private List<String> suggestFlags(String[] args) {

        String current = args[args.length - 1].toLowerCase();

        Map<String, Boolean> flags = Map.of(
                "-t", true,
                "-p", true,
                "-ps", false
        );

        Set<String> used = new HashSet<>();

        for (String arg : args) {
            if (flags.containsKey(arg.toLowerCase())) {
                used.add(arg.toLowerCase());
            }
        }

        // If previous arg expects value → don't suggest flags
        if (args.length >= 2) {
            String prev = args[args.length - 2].toLowerCase();
            if (flags.getOrDefault(prev, false)) {
                return Collections.emptyList();
            }
        }

        return flags.keySet().stream()
                .filter(flag -> !used.contains(flag))
                .filter(flag -> flag.startsWith(current))
                .toList();
    }
}


