package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Blocks;

/** Opt-in practice around a placed vanilla target; no live targets or ammunition needed. */
final class TrainingJob {
    private final Worker w;
    private BlockPos target;
    private long checkAt,expires,practiceAt;
    private int swings;
    TrainingJob(Worker w){this.w=w;}
    boolean active(){return target!=null;}
    void clear(){
        if(target!=null){target=null;w.stopPath();}
        swings=0;practiceAt=0;
    }
    boolean start(ServerLevel l,SettlementData.Village v,long now){
        if(now<checkAt||active()||v.wartime)return false;
        checkAt=now+100;
        var origin=w.blockPosition();
        double nearest=Double.MAX_VALUE;
        for(var p:BlockPos.betweenClosed(origin.offset(-12,-3,-12),origin.offset(12,3,12))){
            if(!l.hasChunkAt(p)||!v.contains(p)||!l.getBlockState(p).is(Blocks.TARGET))continue;
            double distance=origin.distSqr(p);
            if(distance<nearest){nearest=distance;target=p.immutable();}
        }
        if(target==null)return false;
        w.stopPath();expires=now+260;w.workState("training");return true;
    }
    void tick(ServerLevel l,SettlementData.Village v,long now){
        if(target==null)return;
        if(v.wartime||now>=expires||!v.contains(target)||!l.hasChunkAt(target)||!l.getBlockState(target).is(Blocks.TARGET)){
            clear();checkAt=now+160;w.defer(now+4);return;
        }
        if(!w.reach(l,target,now,false)){
            if(w.travelExpired(now)){clear();checkAt=now+200;}
            return;
        }
        w.getLookControl().setLookAt(target.getX()+.5,target.getY()+.5,target.getZ()+.5);
        if(now<practiceAt)return;
        practiceAt=now+20;w.swing(InteractionHand.MAIN_HAND);
        if(++swings==5){w.earn(WorkPriorities.Kind.TRAIN);clear();checkAt=now+240;w.defer(now+4);}
    }
}
