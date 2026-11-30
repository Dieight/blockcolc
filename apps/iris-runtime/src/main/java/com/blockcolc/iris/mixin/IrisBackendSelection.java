package com.blockcolc.iris.mixin;

import com.mojang.blaze3d.opengl.GlBackend;
import com.mojang.blaze3d.systems.GpuBackend;
import net.minecraft.client.PreferredGraphicsApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PreferredGraphicsApi.class)
abstract class IrisBackendSelection {
    @Inject(method = "getBackendsToTry", at = @At("HEAD"), cancellable = true)
    private void selectIrisBackend(CallbackInfoReturnable<GpuBackend[]> info) {
        if (Boolean.getBoolean("blockcolc.iris.view")) {
            info.setReturnValue(new GpuBackend[]{new GlBackend()});
        }
    }
}
