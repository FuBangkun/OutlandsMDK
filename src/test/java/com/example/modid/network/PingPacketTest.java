package com.example.modid.network;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

class PingPacketTest {
    @Test
    void roundTripSerialization() {
        PingPacket original = new PingPacket(42, "hello outlands", new BlockPos(10, 64, -20));
        PingPacketMessage outgoing = (PingPacketMessage) AutoPackets.toMessage(original);

        ByteBuf buffer = Unpooled.buffer();
        outgoing.toBytes(buffer);

        PingPacketMessage incoming = new PingPacketMessage();
        incoming.fromBytes(buffer);

        assertEquals(original, incoming.getPacket());
    }
}
