package dev.settlement.workers.mixin;
import dev.settlement.workers.SliceState;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=RenderChunkRegion.class,remap=false)
abstract class RegionView {
    @Inject(method={"getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;","m_8055_(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"},at=@At("HEAD"),cancellable=true,remap=false)
    void sw$block(BlockPos pos,CallbackInfoReturnable<BlockState> cir){if(SliceState.hides(pos))cir.setReturnValue(Blocks.AIR.defaultBlockState());}
    @Inject(method={"getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;","m_6425_(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"},at=@At("HEAD"),cancellable=true,remap=false)
    void sw$fluid(BlockPos pos,CallbackInfoReturnable<FluidState> cir){if(SliceState.hides(pos))cir.setReturnValue(Fluids.EMPTY.defaultFluidState());}
    @Inject(method={"getBlockEntity(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;","m_7702_(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;"},at=@At("HEAD"),cancellable=true,remap=false)
    void sw$tile(BlockPos pos,CallbackInfoReturnable<BlockEntity> cir){if(SliceState.hides(pos))cir.setReturnValue(null);}
}
