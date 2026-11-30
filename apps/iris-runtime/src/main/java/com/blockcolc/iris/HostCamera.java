package com.blockcolc.iris;

import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

final class HostCamera {
    private MappedByteBuffer view;
    private long last;

    void tick(Path path, ServerLevel level, ServerPlayer player) throws IOException {
        if (view == null) {
            if (!Files.isRegularFile(path)) return;
            try (FileChannel channel = FileChannel.open(path,StandardOpenOption.READ)) {
                if (channel.size()!=56) return;
                view=channel.map(FileChannel.MapMode.READ_ONLY,0,56);
            }
        }
        long seq=view.getLong(8);
        if(seq==0 || seq==last || view.getInt(0)!=0x42435631) return;
        double x=view.getDouble(16), y=view.getDouble(24), z=view.getDouble(32);
        float yaw=view.getFloat(40), pitch=view.getFloat(44);
        if(seq!=view.getLong(48) || seq!=view.getLong(8)) return;
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||Math.abs(x)>32768||Math.abs(z)>32768||
                y < -64||y>1024||!Float.isFinite(yaw)||!Float.isFinite(pitch)||Math.abs(pitch)>90) return;
        player.teleportTo(level,x,y,z,Set.of(),yaw,pitch,false);
        last=seq;
    }
}
