package com.example.modid.registry;

import io.github.fubangkun.outlandssugar.registry.AutoRegister;
import net.minecraft.item.Item;

/** Example item registration with an explicit registry name that differs from the field name. */
public final class ModItems {
    @AutoRegister("example_item")
    public static final Item CUSTOM_ITEM = new Item();

    private ModItems() {}
}
