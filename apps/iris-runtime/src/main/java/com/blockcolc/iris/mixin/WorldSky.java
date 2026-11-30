package com.blockcolc.iris.mixin;

import com.blockcolc.iris.SkyField;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class WorldSky {
    @Shadow @Final private RenderTarget mainRenderTarget;
    @Shadow @Final private Camera mainCamera;

    // Iris finishes the shader pack's composite inside LevelRenderer.render.
    // This point still has the world depth, before Minecraft clears it for the HUD.
    @Inject(method="renderLevel",at=@At(value="INVOKE",shift=At.Shift.AFTER,
        target="Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lorg/joml/Matrix4fc;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z)V"))
    private void drawNight(DeltaTracker time, CallbackInfo info) {
        SkyField.draw(mainRenderTarget,mainCamera);
    }

    @Inject(method="close",at=@At("HEAD"))
    private void closeNight(CallbackInfo info) { SkyField.close(); }
}
