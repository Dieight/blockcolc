package com.blockcolc.iris;

import com.blockcolc.iris.mixin.DisplayBlock;
import com.blockcolc.iris.mixin.DisplayTransform;
import com.mojang.math.Transformation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import org.joml.Vector3f;

/** Presentation-only furnishings use MC block displays and the active Iris entity pipeline.
 * Their positions and sizes come from the same boxes the classic study draws. */
final class RoomFurnishings {
    record Part(String block, double x, double y, double z, float width, float height, float depth) {}
    private final List<Display.BlockDisplay> visible = new ArrayList<>();
    private ClientLevel level;
    private String revision;

    int synchronize(ClientLevel current, ViewWorld.Receipt scene) throws IOException {
        if (level == current && scene.revision().equals(revision)) return visible.size();
        if (level == current) {
            for (var part : visible) {
                if (level.getEntity(part.getId()) == part) level.removeEntity(part.getId(), Entity.RemovalReason.DISCARDED);
            }
        }
        visible.clear();
        level = current;
        var parts = scene.furnishings();
        if (parts != null) {
            if (parts.length > 1024) throw new IOException("Too many study display parts");
            int nextClientId = -1;
            for (var part : parts) {
                if (part == null || part.block == null || !part.block.matches("minecraft:[a-z0-9_]+")
                    || !Double.isFinite(part.x) || Math.abs(part.x)>32768
                    || !Double.isFinite(part.z) || Math.abs(part.z)>32768 || !(part.y>=-64 && part.y<=320)
                    || !validExtent(part.width) || !validExtent(part.height) || !validExtent(part.depth))
                    throw new IOException("Invalid study display part");
                var state = BuiltInRegistries.BLOCK.get(Identifier.parse(part.block))
                    .orElseThrow(() -> new IOException("Unknown furnishing block")).value().defaultBlockState();
                var entity = new Display.BlockDisplay(EntityTypes.BLOCK_DISPLAY, level);
                ((DisplayBlock)entity).blockcolcState(state);
                ((DisplayTransform)entity).blockcolcTransform(new Transformation(null, null,
                    new Vector3f(part.width,part.height,part.depth), null));
                entity.snapTo(part.x,part.y,part.z,0,0);
                // The integrated server assigns positive network IDs. Client-only
                // displays need their own ID before ClientLevel indexes them.
                while (level.getEntity(nextClientId) != null) nextClientId--;
                entity.setId(nextClientId--);
                level.addEntity(entity);
                if (level.getEntity(entity.getId()) != entity) throw new IOException("Study display registration failed");
                visible.add(entity);
            }
        }
        revision = scene.revision();
        return visible.size();
    }

    private static boolean validExtent(float value) { return value>0 && value<=16; }
}
