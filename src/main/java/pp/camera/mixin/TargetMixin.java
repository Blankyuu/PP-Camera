package pp.camera.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import pp.camera.Offscreen;

@Mixin(Minecraft.class)
abstract class TargetMixin {
    @Inject(method="close",at=@At("HEAD"))
    private void ppCameraClose(org.spongepowered.asm.mixin.injection.callback.CallbackInfo info){
        pp.camera.Camera.closeWriter();
    }

    @Inject(method="getMainRenderTarget",at=@At("HEAD"),cancellable=true)
    private void ppCameraTarget(CallbackInfoReturnable<RenderTarget> result){
        RenderTarget target=Offscreen.current();
        if(target!=null) result.setReturnValue(target);
    }
}
