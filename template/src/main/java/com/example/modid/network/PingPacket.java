package com.example.modid.network;

import com.example.modid.ExampleMod;
import io.github.fubangkun.outlandssugar.network.AutoPacket;
import io.github.fubangkun.outlandssugar.network.PacketSide;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

@AutoPacket(side = PacketSide.SERVER)
public record PingPacket(int count, String message, BlockPos pos) {
    public void handle(MessageContext ctx) {
        ExampleMod.LOGGER.info(
                "Received PingPacket({}, {}, {}) from {}",
                count,
                message,
                pos,
                ctx.getServerHandler().player.getName());
    }
}
