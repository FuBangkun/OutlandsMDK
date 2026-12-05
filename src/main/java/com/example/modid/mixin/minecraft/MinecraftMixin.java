package com.example.modid.mixin.minecraft;

import com.example.modid.ExampleMod;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla mixin example. No refmap is needed: the plugin rewrites the selector to its SRG name when
 * it reobfuscates the jar.
 */
@Mixin(Minecraft.class)
public class MinecraftMixin {
    @Inject(method = "createDisplay", at = @At("HEAD"))
    public void inject(CallbackInfo ci) {
        ExampleMod.LOGGER.info("Mixin succeed!");
    }
}
