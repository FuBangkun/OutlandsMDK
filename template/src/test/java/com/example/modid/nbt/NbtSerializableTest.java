package com.example.modid.nbt;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.relauncher.Side;
import org.junit.jupiter.api.Test;

class NbtSerializableTest {
    @Test
    void roundTripPreservesAllSupportedTypes() {
        UUID owner = UUID.randomUUID();
        ManaData data = new ManaData();
        data.mana = 250;
        data.active = false;
        data.level = 9;
        data.shortValue = 1234;
        data.longValue = 123456789L;
        data.floatValue = 1.25F;
        data.doubleValue = 2.5D;
        data.name = "changed";
        data.bytes = new byte[] {7, 8, 9};
        data.ints = new int[] {10, 11};
        data.owner = owner;
        data.position = new BlockPos(4, 5, 6);
        data.dimension = new ResourceLocation("the_end");
        data.extra.setString("note", "kept");
        data.side = Side.SERVER;
        data.counters = List.of(42, 43, 44);
        data.labels = List.of("x", "y");

        NBTTagCompound nbt = ManaDataNbt.write(data, new NBTTagCompound());
        ManaData restored = new ManaData();
        ManaDataNbt.read(restored, nbt);

        assertEquals(250, restored.mana);
        assertFalse(restored.active);
        assertEquals((byte) 9, restored.level);
        assertEquals((short) 1234, restored.shortValue);
        assertEquals(123456789L, restored.longValue);
        assertEquals(1.25F, restored.floatValue);
        assertEquals(2.5D, restored.doubleValue);
        assertEquals("changed", restored.name);
        assertArrayEquals(new byte[] {7, 8, 9}, restored.bytes);
        assertArrayEquals(new int[] {10, 11}, restored.ints);
        assertEquals(owner, restored.owner);
        assertEquals(data.position, restored.position);
        assertEquals(data.dimension, restored.dimension);
        assertEquals("kept", restored.extra.getString("note"));
        assertEquals(Side.SERVER, restored.side);
        assertEquals(List.of(42, 43, 44), restored.counters);
        assertEquals(List.of("x", "y"), restored.labels);
        assertEquals("not serialized", restored.cache);
    }

    @Test
    void missingKeysKeepDefaults() {
        ManaData data = new ManaData();
        ManaDataNbt.read(data, new NBTTagCompound());
        assertEquals(100, data.mana);
        assertTrue(data.active);
        assertEquals("default", data.name);
        assertEquals(UUID.fromString("00000000-0000-0000-0000-000000000001"), data.owner);
        assertEquals(Side.CLIENT, data.side);
    }

    @Test
    void uuidUsesHasUniqueIdNotHasKey() {
        UUID owner = UUID.randomUUID();
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setUniqueId("owner", owner);
        assertTrue(nbt.hasUniqueId("owner"));
        assertFalse(nbt.hasKey("owner"), "setUniqueId stores two longs, not a single key");

        ManaData data = new ManaData();
        ManaDataNbt.read(data, nbt);
        assertEquals(owner, data.owner);
    }

    @Test
    void recordRoundTrip() {
        UUID owner = UUID.randomUUID();
        ManaRecord record = new ManaRecord(owner, 75);
        NBTTagCompound nbt = ManaRecordNbt.toNbt(record);
        assertEquals(owner, ManaRecordNbt.fromNbt(nbt).owner());
        assertEquals(75, ManaRecordNbt.fromNbt(nbt).amount());
        assertEquals(new ManaRecord(null, 0), ManaRecordNbt.fromNbt(new NBTTagCompound()));
    }

    @Test
    void customKeyIsUsed() {
        ManaData data = new ManaData();
        data.mana = 33;
        NBTTagCompound nbt = ManaDataNbt.write(data, new NBTTagCompound());
        assertTrue(nbt.hasKey("mana"));
        assertFalse(nbt.hasKey("currentMana"));
    }
}
