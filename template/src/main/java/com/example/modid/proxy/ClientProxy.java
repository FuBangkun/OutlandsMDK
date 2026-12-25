package com.example.modid.proxy;

import com.example.modid.ExampleMod;
import com.example.modid.Reference;
import io.github.fubangkun.outlandssugar.side.ClientOnly;
import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;

@ClientOnly
public class ClientProxy implements IProxy {
    @Override
    public void init(FMLInitializationEvent event) {
        ExampleMod.LOGGER.info(
                "[{}] window width = {}", Reference.MOD_ID, Minecraft.getMinecraft().displayWidth);
    }
}
