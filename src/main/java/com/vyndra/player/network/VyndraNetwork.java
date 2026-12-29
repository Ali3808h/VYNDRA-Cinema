package com.vyndra.player.network;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.lang.reflect.Method;

public final class VyndraNetwork {
    private static final String DIAG_HANDLER = "com.vyndra.player.client.ClientDiagnostics";
    private static final String ACCESS_HANDLER = "com.vyndra.player.block.ScreenAccess";
    private static final String PLAYBACK_HANDLER = "com.vyndra.player.client.ClientPlayback";

    private VyndraNetwork() {}

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToClient(DiagRequestPayload.TYPE, DiagRequestPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> callClient(DIAG_HANDLER, "start", new Class<?>[0])));
        registrar.playToClient(PlayVideoPayload.TYPE, PlayVideoPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> callClient(PLAYBACK_HANDLER, "playFromServer",
                        new Class<?>[] {String.class, boolean.class, long.class, boolean.class},
                        payload.source(), payload.loop(), payload.offsetMs(), payload.shared())));
        registrar.playToClient(StopVideoPayload.TYPE, StopVideoPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> callClient(PLAYBACK_HANDLER, "stop", new Class<?>[0])));
        registrar.playToClient(TrustSyncPayload.TYPE, TrustSyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> callClient(ACCESS_HANDLER, "setClientTrust",
                        new Class<?>[] {String.class}, payload.owners())));
        // client -> server (these were missing before: the "Shared" mode buttons had nothing to talk to)
        registrar.playToServer(ShareRequestPayload.TYPE, ShareRequestPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer sp) SharedPlayback.request(sp, payload.source(), payload.loop());
                }));
        registrar.playToServer(ShareStopPayload.TYPE, ShareStopPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer sp) SharedPlayback.requestStop(sp);
                }));
        registrar.playToServer(ScreenBuildPayload.TYPE, ScreenBuildPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer sp) com.vyndra.player.block.ScreenBuilder.handle(sp, payload);
                }));
        registrar.playToServer(ScreenActionPayload.TYPE, ScreenActionPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer sp) com.vyndra.player.block.ScreenAccess.handleAction(sp, payload);
                }));
    }

    /** Avoids a hard reference to net.minecraft.client classes on a dedicated server. */
    private static void callClient(String className, String methodName, Class<?>[] types, Object... args) {
        if (!FMLEnvironment.dist.isClient()) return;
        try {
            Class<?> handlerClass = Class.forName(className);
            Method method = handlerClass.getMethod(methodName, types);
            method.invoke(null, args);
        } catch (Throwable error) {
            System.err.println("[VYNDRA] Client handler " + className + "." + methodName + " failed: " + error);
            error.printStackTrace();
        }
    }
}
