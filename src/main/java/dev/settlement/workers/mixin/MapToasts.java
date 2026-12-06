package dev.settlement.workers.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.settlement.workers.SliceState;
import net.minecraft.client.gui.components.toasts.ToastComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=ToastComponent.class,remap=false)
abstract class MapToasts {
    @Inject(method={"render(Lcom/mojang/blaze3d/vertex/PoseStack;)V","m_94920_(Lcom/mojang/blaze3d/vertex/PoseStack;)V"},
        at=@At("HEAD"),cancellable=true,remap=false)
    private void settlementworkers$deferToasts(PoseStack pose,CallbackInfo ci){
        if(SliceState.camera)ci.cancel();
    }
}
