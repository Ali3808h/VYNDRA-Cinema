package com.vyndra.player.command;

import com.mojang.brigadier.CommandDispatcher;
import com.vyndra.player.network.DiagRequestPayload;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

public final class VyndraCommands {
    private VyndraCommands() {}

    public static void registerCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("vyvideo")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("diag")
                        .executes(context -> runDiagnostics(context.getSource()))));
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
