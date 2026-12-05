package com.example.modid.nbt;

import com.fubangkun.outlandssugar.nbt.NbtField;
import com.fubangkun.outlandssugar.nbt.NbtSerializable;
import java.util.UUID;

/** Record fixture with a custom key. */
@NbtSerializable
public record ManaRecord(@NbtField("owner") UUID owner, int amount) {}
