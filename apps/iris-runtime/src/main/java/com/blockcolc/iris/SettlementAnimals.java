package com.blockcolc.iris;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.gamerules.GameRules;

final class SettlementAnimals {
    record Animal(int id, String species, double x, double y, double z, float yaw) {}
    private static final String TAG="blockcolc_settlement_animal";
    private final Map<UUID, Animal> expected = new HashMap<>();
    private long sweepAt = Long.MAX_VALUE;

    private static EntityType<?> type(String species) throws IOException {
        return switch(species) {
            case "cow" -> EntityTypes.COW;
            case "horse" -> EntityTypes.HORSE;
            case "pig" -> EntityTypes.PIG;
            case "sheep" -> EntityTypes.SHEEP;
            case "salmon" -> EntityTypes.SALMON;
            case "silverfish" -> EntityTypes.COD; // Native freshwater fish, not Minecraft's hostile silverfish.
            case "tropicalfish" -> EntityTypes.TROPICAL_FISH;
            case "gull","swallow","finch" -> EntityTypes.PARROT;
            default -> throw new IOException("Unknown settlement animal: "+species);
        };
    }

    void replace(ServerLevel level, Animal[] animals) throws IOException {
        var next = new LinkedHashMap<UUID,Animal>();
        if (animals != null) {
            if (animals.length>64) throw new IOException("Too many settlement animals");
            for (Animal a:animals) {
                if (a.id<1 || a.id>64 || !Double.isFinite(a.x) || !Double.isFinite(a.y) || !Double.isFinite(a.z)
                    || !Float.isFinite(a.yaw) || Math.abs(a.x)>32768 || Math.abs(a.z)>32768 || a.y< -64 || a.y>320)
                    throw new IOException("Invalid animal position");
                type(a.species);
                UUID uuid=UUID.nameUUIDFromBytes(("blockcolc-animal/"+a.id+"/"+a.species+"/"+a.x+"/"+a.y+"/"+a.z).getBytes(StandardCharsets.UTF_8));
                if (next.put(uuid,a)!=null) throw new IOException("Duplicate animal");
            }
        }
        level.getGameRules().set(GameRules.SPAWN_MOBS,false,level.getServer());
        expected.clear(); expected.putAll(next);
        reconcile(level);
        sweepAt=level.getGameTime()+20;
    }

    private void reconcile(ServerLevel level) throws IOException {
        clearRetired(level);
        var sections=((com.blockcolc.iris.mixin.ServerEntitySections)level).blockcolcEntitySections();
        for (var entry:expected.entrySet()) {
            Animal a=entry.getValue();
            Entity existing=level.getEntityInAnyDimension(entry.getKey());
            if (existing!=null && !existing.entityTags().contains(TAG)) throw new IOException("Animal identity collision");
            if (sections.isLoaded(entry.getKey())) continue;
            var chunk=new net.minecraft.world.level.ChunkPos(((int)Math.floor(a.x))>>4,((int)Math.floor(a.z))>>4);
            if(!level.areEntitiesActuallyLoadedAndTicking(chunk)) continue;
            var entity=type(a.species).create(level,EntitySpawnReason.COMMAND);
            if (!(entity instanceof Mob mob)) throw new IOException("Animal unavailable");
            mob.setUUID(entry.getKey());
            mob.addTag(TAG); mob.addTag("blockcolc_"+a.species); mob.setPersistenceRequired();
            mob.snapTo(a.x,a.y,a.z,a.yaw,0);
            if (!level.addFreshEntity(mob)) throw new IOException("Could not spawn settlement animal "+a.id+" "+a.species);
        }
    }

    void tick(ServerLevel level) throws IOException {
        if (level.getGameTime()<sweepAt) return;
        reconcile(level);
        sweepAt=level.getGameTime()+20;
    }

    private void clearRetired(ServerLevel level) {
        var old=new ArrayList<Entity>();
        for(Entity entity:level.getAllEntities())
            if(entity.entityTags().contains(TAG) && !expected.containsKey(entity.getUUID())) old.add(entity);
        old.forEach(Entity::discard);
    }
}
