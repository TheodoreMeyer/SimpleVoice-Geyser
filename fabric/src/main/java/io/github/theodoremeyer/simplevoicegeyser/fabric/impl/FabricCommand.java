package io.github.theodoremeyer.simplevoicegeyser.fabric.impl;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import io.github.theodoremeyer.simplevoicegeyser.core.SvgCore;
import io.github.theodoremeyer.simplevoicegeyser.core.api.sender.SvgPlayer;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.CommandArgs;
import io.github.theodoremeyer.simplevoicegeyser.core.commands.CommandFlagParser;
import io.github.theodoremeyer.simplevoicegeyser.fabric.impl.sender.FabricConsole;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.lang.reflect.Field;
import java.util.Map;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public class FabricCommand {

    // CommandSourceStack has no getter for who really ran the command; /execute as swaps the entity but keeps this.
    private static final Field SOURCE = sourceField();

    private final FabricLogger logger;

    public FabricCommand(FabricLogger logger) {
        this.logger = logger;
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                register(dispatcher)
        );
    }

    private static Field sourceField() {
        try {
            Field field = CommandSourceStack.class.getDeclaredField("source");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static boolean isOwnCommand(CommandSourceStack source, ServerPlayer player) {
        try {
            return SOURCE != null && SOURCE.get(source) == player;
        } catch (IllegalAccessException e) {
            return false;
        }
    }

    private static boolean enabled(String sub) {
        return SvgCore.getCommand() != null && SvgCore.getCommand().isEnabled(sub);
    }

    private void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
                literal("svg")

                        // /svg
                        .executes(ctx ->  execute(ctx, ""))

                        // /svg help
                        .then(literal("help")
                                .executes(ctx -> execute(ctx, "help"))
                        )

                        // /svg lgroup
                        .then(literal("lgroup")
                                .executes(ctx -> execute(ctx, "lgroup"))
                        )

                        // /svg pswd <password>
                        .then(literal("pswd")
                                .requires(src -> enabled("pswd"))
                                .then(argument("password", StringArgumentType.word())
                                        .executes(ctx -> {
                                            String password = StringArgumentType.getString(ctx, "password");
                                            return execute(ctx, "pswd", args -> args.put("password", password));
                                        })
                                )
                        )

                        .then(literal("token")
                                .requires(src -> enabled("token"))
                                .executes(ctx -> execute(ctx, "token"))
                                .then(literal("new")
                                        .executes(ctx -> execute(ctx, "token", args -> args.put("action", "new")))
                                )
                                .then(literal("list")
                                        .executes(ctx -> execute(ctx, "token", args -> args.put("action", "list")))
                                )
                                .then(literal("revoke")
                                        .then(argument("target", StringArgumentType.word())
                                                .executes(ctx -> {
                                                    String target = StringArgumentType.getString(ctx, "target");
                                                    return execute(ctx, "token", args -> {
                                                        args.put("action", "revoke");
                                                        args.put("target", target);
                                                    });
                                                })
                                        )
                                )
                        )

                        // /svg jgroup <name> [password]
                        .then(literal("jgroup")
                                .then(argument("name", StringArgumentType.word())
                                        .executes(ctx -> {
                                            String name = StringArgumentType.getString(ctx, "name");
                                            return execute(ctx, "jgroup", args -> args.put("name", name));
                                        })
                                        .then(argument("password", StringArgumentType.word())
                                                .executes(ctx -> {
                                                    String name = StringArgumentType.getString(ctx, "name");
                                                    String password = StringArgumentType.getString(ctx, "password");

                                                    return execute(ctx, "jgroup", args -> {
                                                        args.put("name", name);
                                                        args.put("password", password);
                                                    });
                                                })
                                        )
                                )
                        )

                        // /svg cgroup (basic example, expand later)
                        .then(literal("cgroup")
                                // required name
                                .then(argument("name", StringArgumentType.word())

                                        // no flags case
                                        .executes(ctx -> {
                                            String name = StringArgumentType.getString(ctx, "name");

                                            return execute(ctx, "cgroup", args -> {
                                                args.put("name", name);
                                                args.put("type", "open");
                                                args.put("password", "");
                                                args.put("persistent", false);
                                            });
                                        })

                                        // flags case
                                        .then(argument("flags", StringArgumentType.greedyString())
                                                .executes(ctx -> {
                                                    String name = StringArgumentType.getString(ctx, "name");
                                                    String input = StringArgumentType.getString(ctx, "flags");

                                                    Map<String, Object> parsed = CommandFlagParser.parse(CommandFlagParser.CGROUP_FLAGS, input.split("\\s+"), 0);

                                                    return execute(ctx, "cgroup", args -> {
                                                        args.put("name", name); // authoritative source
                                                        args.putAll(parsed);
                                                    });
                                                })
                                        )
                                )
                        )

                        //Check Updates
                        .then(literal("checkUpdate")
                                .executes(ctx -> execute(ctx, "checkUpdate"))
                        )
                        .then(literal("reload")
                                .executes(ctx -> execute(ctx, "reload"))
                        )

        );
    }

    /**
     * Core executor (no args modifier)
     */
    private int execute(CommandContext<CommandSourceStack> ctx, String sub) {
        return execute(ctx, sub, args -> {});
    }

    /**
     * Core executor with args builder
     */
    private int execute(CommandContext<CommandSourceStack> ctx,
                        String sub,
                        java.util.function.Consumer<CommandArgs> argBuilder) {

        CommandSourceStack source = ctx.getSource();

        // PLAYER
        ServerPlayer playerEntity = null;
        try {
            playerEntity = source.getPlayerOrException();
        } catch (Exception ignored) {}

        CommandArgs args;

        if (playerEntity != null) {
            if ((sub.equals("pswd") || sub.equals("token")) && !isOwnCommand(source, playerEntity)) {
                source.sendFailure(Component.literal("This command must be run by the player themselves."));
                return 0;
            }
            SvgPlayer player = SvgCore.getPlayerManager().getPlayer(playerEntity.getUUID());
            if (player == null) return 1;

            args = new CommandArgs(sub, player);
        } else {
            args = new CommandArgs(sub, new FabricConsole(logger));
        }

        // Apply arguments
        argBuilder.accept(args);

        // Execute core command system
        SvgCore.getCommand().execute(args);

        return 1;
    }
}