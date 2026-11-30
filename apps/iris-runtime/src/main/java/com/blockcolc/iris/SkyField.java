package com.blockcolc.iris;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.*;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.platform.CompareOp;
import net.minecraft.client.Camera;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Host-authored light in sky pixels of the completed Iris frame, masked by live world depth.
 * Uses the classic renderer's procedural night field and the current world atmosphere. */
public final class SkyField {
    record State(int phase, float stars, float galaxy, float aurora, float density, float gain,
                 boolean floating, List<Float> normal, List<Float> cold) {}
    private static volatile State current;
    private static long draws;
    private static GpuBuffer cube;
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
        .withLocation(Identifier.parse("blockcolc_view:pipeline/night_field"))
        .withVertexShader(Identifier.parse("blockcolc_view:core/night_field")).withFragmentShader(Identifier.parse("blockcolc_view:core/night_field"))
        .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withVertexBinding(0,DefaultVertexFormat.POSITION)
        .withCull(false).withDepthStencilState(new DepthStencilState(CompareOp.EQUAL,false))
        .withColorTargetState(new ColorTargetState(BlendFunction.ADDITIVE)).build();

    static int select(State next) throws IOException {
        if (next!=null && (next.phase<0 || next.phase>7 || !strength(next.stars) || !strength(next.galaxy)
            || !strength(next.aurora) || !(next.density>=0 && next.density<=4) || !(next.gain>=0 && next.gain<=8)
            || !direction(next.normal) || !direction(next.cold))) throw new IOException("Invalid night sky state");
        current=next;
        return next==null ? 0 : next.phase;
    }

    private static boolean strength(float n) { return n>=0 && n<=1; }
    private static boolean direction(List<Float> v) {
        return v!=null && v.size()==3 && v.stream().allMatch(x->x!=null && Float.isFinite(x) && Math.abs(x)<=1)
            && v.stream().mapToDouble(x->x*x).sum()>.5;
    }
    static long draws() { return draws; }

    private static GpuBuffer makeCube() {
        ByteBuffer data=ByteBuffer.allocateDirect(36*3*Float.BYTES).order(ByteOrder.nativeOrder());
        int[][] faces={{0,1,3,2},{4,6,7,5},{0,4,5,1},{2,3,7,6},{0,2,6,4},{1,5,7,3}};
        for (int[] face:faces) for (int i:new int[]{0,1,2,0,2,3}) {
            int v=face[i];
            for (int axis=0;axis<3;axis++) data.putFloat((v & 1<<axis)==0 ? -1f : 1f);
        }
        return RenderSystem.getDevice().createBuffer(()->"Blockcolc night sky",GpuBuffer.USAGE_VERTEX,data.flip());
    }

    public static void draw(RenderTarget target, Camera camera) {
        State sky=current;
        if (sky==null || sky.stars+sky.galaxy+sky.aurora<.001f) return;
        if (cube==null) cube=makeCube();
        var basis=new Matrix4f().setColumn(0,new Vector4f(sky.cold.get(0),sky.cold.get(1),sky.cold.get(2),0))
            .setColumn(1,new Vector4f(sky.normal.get(0),sky.normal.get(1),sky.normal.get(2),0))
            .setColumn(2,new Vector4f(sky.gain,0,0,0));
        float seconds=(System.nanoTime()%86_400_000_000_000L)*1e-9f;
        var transform=RenderSystem.getDynamicUniforms().writeTransform(camera.getViewRotationProjectionMatrix(new Matrix4f()),
            new Vector4f(sky.stars,sky.galaxy,sky.aurora,sky.density),new Vector3f(seconds,-1,sky.floating?1:0),basis);
        var command=RenderSystem.getDevice().createCommandEncoder();
        try(var pass=command.createRenderPass(()->"Blockcolc galaxy and aurora",target.getColorTextureView(),Optional.empty(),
                target.getDepthTextureView(),OptionalDouble.empty())) {
            pass.setPipeline(PIPELINE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms",transform);
            pass.setVertexBuffer(0,cube.slice());
            pass.draw(36,1,0,0);
        }
        draws++;
    }

    public static void close() {
        if(cube!=null) { cube.close(); cube=null; }
    }
}
