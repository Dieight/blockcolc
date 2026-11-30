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
    private String source;
    private byte[] identity;
    private ViewWorld.Camera lastPose;

    void reset() { last=0; lastPose=null; }

    void tick(Path path, String expected, ServerLevel level, ServerPlayer player) throws Exception {
        if(!java.util.Objects.equals(expected,source)) {
            source=expected;
            identity=expected==null?null:java.security.MessageDigest.getInstance("SHA-256")
                .digest(expected.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            last=0;
            lastPose=null;
            view=null;
        }
        if (view == null) {
            if (!Files.isRegularFile(path)) return;
            try (FileChannel channel = FileChannel.open(path,StandardOpenOption.READ)) {
                long size=channel.size();
                if (size!=(identity==null?56:88)) return;
                view=channel.map(FileChannel.MapMode.READ_ONLY,0,size);
            }
        }
        long seq=view.getLong(8);
        if(seq==0 || seq==last || view.getInt(0)!=(identity==null?0x42435631:0x42435632)) return;
        if(identity!=null) for(int i=0;i<identity.length;i++) if(view.get(56+i)!=identity[i]) return;
        double x=view.getDouble(16), y=view.getDouble(24), z=view.getDouble(32);
        float yaw=view.getFloat(40), pitch=view.getFloat(44);
        if(seq!=view.getLong(48) || seq!=view.getLong(8)) return;
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||Math.abs(x)>32768||Math.abs(z)>32768||
                y < -64||y>1024||!Float.isFinite(yaw)||!Float.isFinite(pitch)||Math.abs(pitch)>90) return;
        var pose=new ViewWorld.Camera(x,y,z,yaw,pitch);
        if (!pose.equals(lastPose)) {
            player.teleportTo(level,x,y,z,Set.of(),yaw,pitch,false);
            lastPose=pose;
        }
        last=seq;
    }
}
