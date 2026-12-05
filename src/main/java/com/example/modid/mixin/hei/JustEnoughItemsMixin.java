package com.example.modid.mixin.hei;

import com.example.modid.ExampleMod;
import mezz.jei.JustEnoughItems;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = JustEnoughItems.class)
public class JustEnoughItemsMixin {
    @Inject(method = "preInit", at = @At("HEAD"))
    public void print(FMLPreInitializationEvent event, CallbackInfo ci) {
        ExampleMod.LOGGER.info("Hello world");
    }
}
