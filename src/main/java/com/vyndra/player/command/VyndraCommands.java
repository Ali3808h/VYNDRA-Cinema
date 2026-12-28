package com.vyndra.player.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.vyndra.player.network.DiagRequestPayload;
import com.vyndra.player.network.PlayVideoPayload;
import com.vyndra.player.network.StopVideoPayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public final class VyndraCommands {
    private VyndraCommands() {}

    public static void registerCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        // /vytrust add|remove <player>, /vytrust list : let friends control your screens (no operator needed)
        dispatcher.register(Commands.literal("vytrust")
                .then(Commands.literal("add").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> trust(context, true))))
                .then(Commands.literal("remove").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> trust(context, false))))
                .then(Commands.literal("list").executes(context -> {
                    ServerPlayer me = context.getSource().getPlayerOrException();
                    StringBuilder sb = new StringBuilder();
                    for (java.util.UUID id : com.vyndra.player.block.Trust.trustedOf(me.getUUID())) {
                        ServerPlayer p = context.getSource().getServer().getPlayerList().getPlayer(id);
                        if (sb.length() > 0) sb.append(", ");
                        sb.append(p != null ? p.getGameProfile().getName() : id.toString());
                    }
                    String text = sb.length() == 0 ? "nobody" : sb.toString();
                    context.getSource().sendSuccess(() -> Component.literal("[VYNDRA] Players who may control your screens: " + text), false);
                    return 1;
                })));
        dispatcher.register(Commands.literal("vyvideo")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("diag")
                        .executes(context -> runDiagnostics(context.getSource())))
                // /vyvideo play <targets> <file name | http(s) URL | pattern>
                .then(Commands.literal("play")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("source", StringArgumentType.greedyString())
                                        .executes(context -> play(context, false)))))
                .then(Commands.literal("playloop")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("source", StringArgumentType.greedyString())
                                        .executes(context -> play(context, true)))))
                .then(Commands.literal("stop")
                        .then(Commands.argument("targets", EntityArgument.players())
                                .executes(VyndraCommands::stop)))
                // /vyvideo share <link>  : everybody sees it (late joiners too); /vyvideo unshare stops it for everybody
                .then(Commands.literal("share")
                        .then(Commands.argument("source", StringArgumentType.greedyString())
                                .executes(context -> share(context, false))))
                .then(Commands.literal("shareloop")
                        .then(Commands.argument("source", StringArgumentType.greedyString())
                                .executes(context -> share(context, true))))
                .then(Commands.literal("unshare")
                        .executes(context -> {
                            com.vyndra.player.network.SharedPlayback.stopAll();
                            context.getSource().sendSuccess(() -> Component.literal("[VYNDRA] Shared video stopped for everybody."), true);
                            return 1;
                        })));
    }

    private static int trust(CommandContext<CommandSourceStack> context, boolean add) throws CommandSyntaxException {
        ServerPlayer me = context.getSource().getPlayerOrException();
        ServerPlayer other = EntityArgument.getPlayer(context, "player");
        if (other.getUUID().equals(me.getUUID())) {
            context.getSource().sendFailure(Component.literal("[VYNDRA] That is you."));
            return 0;
        }
        if (add) com.vyndra.player.block.Trust.add(me.getUUID(), other.getUUID());
        else com.vyndra.player.block.Trust.remove(me.getUUID(), other.getUUID());
        com.vyndra.player.block.Trust.sync(other);
        String name = other.getGameProfile().getName();
        context.getSource().sendSuccess(() -> Component.literal(add
                ? "[VYNDRA] " + name + " may now control your screens."
                : "[VYNDRA] " + name + " can no longer control your screens."), false);
        return 1;
    }

    private static int play(CommandContext<CommandSourceStack> context, boolean loop) throws CommandSyntaxException {
        Collection<ServerPlayer> targets = EntityArgument.getPlayers(context, "targets");
        String source = StringArgumentType.getString(context, "source").trim();
        if (source.isEmpty() || source.length() > 1000 || source.indexOf('\n') >= 0 || source.indexOf('\r') >= 0) {
            context.getSource().sendFailure(Component.literal("[VYNDRA] Invalid source (empty, too long or multi-line)."));
            return 0;
        }
        for (ServerPlayer player : targets) {
            PacketDistributor.sendToPlayer(player, new PlayVideoPayload(source, loop, 0L, false));
        }
        int count = targets.size();
        context.getSource().sendSuccess(() -> Component.literal("[VYNDRA] Play requested for " + count + " player(s)."), false);
        return count;
    }

    private static int share(CommandContext<CommandSourceStack> context, boolean loop) {
        String reason = com.vyndra.player.network.SharedPlayback.start(StringArgumentType.getString(context, "source"), loop);
        if (reason != null) {
            context.getSource().sendFailure(Component.literal("[VYNDRA] Not shared: " + reason + "."));
            return 0;
        }
        context.getSource().sendSuccess(() -> Component.literal("[VYNDRA] Shared with everybody."), true);
        return 1;
    }

    private static int stop(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        Collection<ServerPlayer> targets = EntityArgument.getPlayers(context, "targets");
        for (ServerPlayer player : targets) {
            PacketDistributor.sendToPlayer(player, StopVideoPayload.INSTANCE);
        }
        int count = targets.size();
        context.getSource().sendSuccess(() -> Component.literal("[VYNDRA] Stop requested for " + count + " player(s)."), false);
        return count;
    }

    private static int runDiagnostics(CommandSourceStack source) {
        List<ServerPlayer> recipients = new ArrayList<>();

        if (source.getEntity() instanceof ServerPlayer player) {
            recipients.add(player);
        } else {
            // Command blocks and functions have no direct player entity. In that case,
            // request diagnostics from every currently connected client.
            recipients.addAll(source.getServer().getPlayerList().getPlayers());
        }

        if (recipients.isEmpty()) {
            source.sendFailure(Component.literal("[VYNDRA] No connected player client is available to run local FFmpeg diagnostics."));
            return 0;
        }

        int sent = 0;
        for (ServerPlayer player : recipients) {
            try {
                PacketDistributor.sendToPlayer(player, DiagRequestPayload.INSTANCE);
                sent++;
            } catch (RuntimeException error) {
                source.sendFailure(Component.literal("[VYNDRA] Could not send diagnostics request to "
                        + player.getGameProfile().getName() + ": " + error));
            }
        }

        final int requested = sent;
        source.sendSuccess(() -> Component.literal("[VYNDRA] Diagnostics requested from " + requested
                + " client(s). Each client prints its own report in chat and writes latest.log."), false);
        return sent;
    }
}
