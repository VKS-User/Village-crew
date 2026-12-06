package dev.settlement.workers.mixin;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.settlement.workers.SliceState;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=GameRenderer.class,remap=false)
abstract class CameraMotion {
    @Inject(method={"bobView(Lcom/mojang/blaze3d/vertex/PoseStack;F)V","m_109138_(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"},
        at=@At("HEAD"),cancellable=true,remap=false)
    void sw$walk(PoseStack stack,float time,CallbackInfo ci){if(SliceState.camera)ci.cancel();}
    @Inject(method={"bobHurt(Lcom/mojang/blaze3d/vertex/PoseStack;F)V","m_109117_(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"},
        at=@At("HEAD"),cancellable=true,remap=false)
    void sw$hurt(PoseStack stack,float time,CallbackInfo ci){if(SliceState.camera)ci.cancel();}
}
