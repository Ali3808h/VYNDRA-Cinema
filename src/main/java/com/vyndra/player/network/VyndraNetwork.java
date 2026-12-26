package com.vyndra.player.network;

import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.lang.reflect.Method;

public final class VyndraNetwork {
    private static final String CLIENT_HANDLER = "com.vyndra.player.client.ClientDiagnostics";

    private VyndraNetwork() {}

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1")
                .playToClient(DiagRequestPayload.TYPE, DiagRequestPayload.STREAM_CODEC,
                        (payload, context) -> context.enqueueWork(() -> {
                            // Avoid a hard reference to net.minecraft.client classes on a dedicated server.
                            if (FMLEnvironment.dist.isClient()) {
                                try {
                                    Class<?> handlerClass = Class.forName(CLIENT_HANDLER);
                                    Method start = handlerClass.getMethod("start");
                                    start.invoke(null);
                                } catch (Throwable error) {
                                    System.err.println("[VYNDRA] Could not start client diagnostics: " + error);
                                    error.printStackTrace();
                                }
                            }
                        }));
    }
}
