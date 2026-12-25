package com.example.modid.registry;

import io.github.fubangkun.outlandssugar.registry.AutoRegister;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;

/** Example block registration. The class annotation registers every public static final field. */
@AutoRegister
public final class ModBlocks {
    public static final Block EXAMPLE_BLOCK = new Block(Material.ROCK);

    /** Kept unregistered to show how to exclude a field from the class scan. */
    @AutoRegister.Skip public static final Block MANUAL_BLOCK = new Block(Material.WOOD);

    private ModBlocks() {}
}
