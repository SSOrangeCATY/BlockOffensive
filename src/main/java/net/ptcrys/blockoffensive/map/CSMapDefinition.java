package net.ptcrys.blockoffensive.map;

import net.ptcrys.fpsmatch.core.capability.CapabilityMap;
import net.ptcrys.fpsmatch.core.data.AreaData;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Map;

record CSMapDefinition(String mapName, AreaData mapArea, ResourceLocation serverLevel,
                       Map<String, JsonElement> capabilities, Map<String, CapabilityMap.Wrapper> teams) {

    static final Codec<CSMapDefinition> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf("mapName").forGetter(CSMapDefinition::mapName),
            AreaData.CODEC.fieldOf("mapArea").forGetter(CSMapDefinition::mapArea),
            ResourceLocation.CODEC.fieldOf("serverLevel").forGetter(CSMapDefinition::serverLevel),
            CapabilityMap.Wrapper.DATA_CODEC.fieldOf("capabilities").forGetter(CSMapDefinition::capabilities),
            Codec.unboundedMap(Codec.STRING, CapabilityMap.Wrapper.CODEC)
                    .fieldOf("teams").forGetter(CSMapDefinition::teams))
            .apply(instance, CSMapDefinition::new));
}
