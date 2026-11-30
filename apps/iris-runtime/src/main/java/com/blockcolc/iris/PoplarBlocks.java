package com.blockcolc.iris;

import java.util.Set;
import java.util.function.Function;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockBehaviour.Properties;
import net.minecraft.world.level.block.state.properties.BlockSetType;

/** Native mosaic settlements include poplars. The pinned MC 26.2 registry
 * predates these blocks. Preserve their states, shapes and three autumn colors. */
public final class PoplarBlocks implements ModInitializer {
    private static final Set<String> NAMES=Set.of("poplar_log","poplar_planks","poplar_door",
        "orange_poplar_leaves","red_poplar_leaves","yellow_poplar_leaves");

    @Override public void onInitialize() {
        if (!Boolean.getBoolean("blockcolc.iris.view")) return;
        register("poplar_log",Blocks.BIRCH_LOG,RotatedPillarBlock::new);
        register("poplar_planks",Blocks.BIRCH_PLANKS,Block::new);
        register("poplar_door",Blocks.BIRCH_DOOR,Door::new);
        for(String color:new String[]{"orange","red","yellow"})
            register(color+"_poplar_leaves",Blocks.AZALEA_LEAVES,p->new TintedParticleLeavesBlock(.01f,p));
    }

    private static void register(String name,Block prototype,Function<Properties,Block> factory) {
        var id=ResourceKey.create(Registries.BLOCK,Identifier.fromNamespaceAndPath("blockcolc_view",name));
        Registry.register(BuiltInRegistries.BLOCK,id,factory.apply(Properties.ofFullCopy(prototype).setId(id)));
    }

    private static final class Door extends DoorBlock {
        Door(Properties properties) { super(BlockSetType.BIRCH,properties); }
    }

    static String resolve(String state) {
        if(!state.startsWith("minecraft:")) return state;
        int end=state.indexOf('[');
        String name=state.substring(10,end<0 ? state.length() : end);
        return NAMES.contains(name) ? "blockcolc_view:"+state.substring(10) : state;
    }
}
