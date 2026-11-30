package com.blockcolc.iris.mixin;

import com.mojang.math.Transformation;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Display.class)
public interface DisplayTransform {
    @Invoker("setTransformation") void blockcolcTransform(Transformation transformation);
}
