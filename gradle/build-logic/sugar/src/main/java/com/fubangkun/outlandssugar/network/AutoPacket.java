package com.fubangkun.outlandssugar.network;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a Java {@code record} as a Minecraft 1.12.2 network packet.
 *
 * <p>The annotation processor generates an {@code IMessage} + {@code IMessageHandler} wrapper
 * with {@code ByteBuf} serialization for all record components and a central {@code AutoPackets}
 * helper for registration and sending.
 *
 * <p>The record may declare either an instance method {@code public void handle(MessageContext ctx)}
 * or a static method {@code public static void handle(MyPacket pkt, MessageContext ctx)}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface AutoPacket {
    /**
     * Which side(s) receive and handle this packet.
     */
    PacketSide side();

    /**
     * Optional explicit discriminator ID. When negative, an ID is assigned automatically in
     * deterministic alphabetical order of packet class names.
     */
    int id() default -1;

    /**
     * Whether {@code handle} should be scheduled onto the game main thread via
     * {@code FMLCommonHandler.instance().getWorldThread(ctx.netHandler)}.
     */
    boolean mainThread() default true;
}
