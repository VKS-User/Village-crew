package dev.settlement.workers;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.ForgeEventFactory;

final class MineLighting {
    private BlockPos source;
    private boolean checked;
    void newTrip(){source=null;checked=false;}
    static boolean fixture(BlockState s){return s.is(Blocks.TORCH)||s.is(Blocks.WALL_TORCH)||s.is(Blocks.SOUL_TORCH)||s.is(Blocks.SOUL_WALL_TORCH);}
    boolean fetch(Worker w,ServerLevel l,SettlementData.Village v,long now){
        if(w.hasItem(Items.TORCH)){source=null;checked=true;return false;}
        if(source==null){
            if(checked)return false;
            checked=true;source=Stocks.pickSupplies(l,v,w.blockPosition(),Items.TORCH,6,Set.of());
            if(source==null)return false;
            w.stopPath();
        }
        var c=Stocks.at(l,v,source);
        if(c==null||!Worker.contains(c,Items.TORCH)||w.travelExpired(now)){source=null;w.stopPath();return false;}
        if(!w.reach(l,source,now,false))return true;
        int limit=Math.min(6,w.carryRoom());
        if(limit>0){var load=Blueprints.take(c,Items.TORCH,limit);if(!load.isEmpty())w.stash(load);}
        source=null;w.stopPath();return false;
    }
    void place(Worker w,ServerLevel l,BlockPos at,Predicate<BlockPos> plannedBreak){
        if(!w.hasItem(Items.TORCH)||!l.hasChunkAt(at)||!l.isEmptyBlock(at)||!l.getFluidState(at).isEmpty()
            ||l.getRawBrightness(at,0)>=8||!ForgeEventFactory.getMobGriefingEvent(l,w))return;
        for(var f:Direction.Plane.HORIZONTAL){
            var wall=at.relative(f.getOpposite());
            if(!l.hasChunkAt(wall)||plannedBreak.test(wall))continue;
            if(tryPlace(w,l,at,Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING,f),f))return;
        }
        if(!plannedBreak.test(at.below()))tryPlace(w,l,at,Blocks.TORCH.defaultBlockState(),Direction.UP);
    }
    private static boolean tryPlace(Worker w,ServerLevel l,BlockPos at,BlockState s,Direction face){
        if(!s.canSurvive(l,at)||ForgeEventFactory.onBlockPlace(w,BlockSnapshot.create(l.dimension(),l,at),face)||!l.setBlockAndUpdate(at,s))return false;
        w.consume(Items.TORCH);return true;
    }
}
