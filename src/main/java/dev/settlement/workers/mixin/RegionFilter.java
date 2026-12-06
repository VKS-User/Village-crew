package dev.settlement.workers.mixin;

import dev.settlement.workers.MapVisuals;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=RenderChunkRegion.class,remap=false)
abstract class RegionFilter {
    @Unique
    private static final ThreadLocal<Boolean> settlementworkers$readingRoofSupport=new ThreadLocal<>();

    @Inject(method={"getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;","m_8055_(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"},
        at=@At("RETURN"),cancellable=true,remap=false)
    private void settlementworkers$filter(BlockPos p,CallbackInfoReturnable<BlockState> cir){
        var state=cir.getReturnValue();
        if(state.isAir()||!MapVisuals.mayHide(p,state)||settlementworkers$readingRoofSupport.get()!=null)return;
        settlementworkers$readingRoofSupport.set(Boolean.TRUE);
        try{
            var region=(RenderChunkRegion)(Object)this;
            if(MapVisuals.hides(p,state,region::getBlockState))cir.setReturnValue(Blocks.AIR.defaultBlockState());
        }finally{
            settlementworkers$readingRoofSupport.remove();
        }
    }
}
