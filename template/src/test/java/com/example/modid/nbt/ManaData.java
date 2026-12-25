package com.example.modid.nbt;

import io.github.fubangkun.outlandssugar.nbt.NbtField;
import io.github.fubangkun.outlandssugar.nbt.NbtIgnore;
import io.github.fubangkun.outlandssugar.nbt.NbtSerializable;
import java.util.List;
import java.util.UUID;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.relauncher.Side;

/** Fixture covering the NBT types the processor generates code for. */
@NbtSerializable
public final class ManaData {
    @NbtField("mana")
    int mana = 100;

    boolean active = true;
    byte level = 2;
    short shortValue = 3;
    long longValue = 4L;
    float floatValue = 5.5F;
    double doubleValue = 6.5D;
    String name = "default";
    byte[] bytes = {1, 2, 3};
    int[] ints = {4, 5};
    UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000001");
    BlockPos position = new BlockPos(1, 2, 3);
    ItemStack stack = ItemStack.EMPTY;
    ResourceLocation dimension = new ResourceLocation("overworld");
    NBTTagCompound extra = new NBTTagCompound();
    Side side = Side.CLIENT;
    List<Integer> counters = List.of(7, 8);
    List<String> labels = List.of("a", "b");

    @NbtIgnore String cache = "not serialized";
}
