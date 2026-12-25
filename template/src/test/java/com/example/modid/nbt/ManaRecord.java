package com.example.modid.nbt;

import io.github.fubangkun.outlandssugar.nbt.NbtField;
import io.github.fubangkun.outlandssugar.nbt.NbtSerializable;
import java.util.UUID;

/** Record fixture with a custom key. */
@NbtSerializable
public record ManaRecord(@NbtField("owner") UUID owner, int amount) {}
