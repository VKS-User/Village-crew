package dev.settlement.workers;

import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.Vec3;

final class MineClimb {
    enum Result { WALKING, DONE, BLOCKED }
    private BlockPos top,from,to;
    private Direction facing;
    private long deadline;
    private int phase,originY,finalY;
    boolean active(){return phase!=0;}
    private static boolean loaded(ServerLevel l,SettlementData.Village v,BlockPos p){
        return v.contains(p)&&!l.isOutsideBuildHeight(p)&&l.hasChunkAt(p)&&l.getWorldBorder().isWithinBounds(p);
    }
    private static boolean stand(ServerLevel l,SettlementData.Village v,BlockPos p){
        if(!loaded(l,v,p)||!loaded(l,v,p.below())||!loaded(l,v,p.above()))return false;
        return Defense.safeTile(l,v,p)&&!WorkerGroundNavigation.blockedFoot(l,p);
    }
    private BlockPos rung(int y){return new BlockPos(top.getX(),y,top.getZ());}
    private BlockPos landing(ServerLevel l,SettlementData.Village v,int y,java.util.function.Predicate<BlockPos> accept){
        var r=rung(y);
        var order=y>top.getY()?new Direction[]{facing.getOpposite(),facing.getClockWise(),facing.getCounterClockWise(),facing}
            :new Direction[]{facing,facing.getClockWise(),facing.getCounterClockWise(),facing.getOpposite()};
        for(var dir:order){var p=r.relative(dir);if(stand(l,v,p)&&accept.test(p))return p;}return null;
    }
    private boolean intact(ServerLevel l,SettlementData.Village v,int a,int b){
        for(int y=Math.min(a,b);y<=Math.min(top.getY(),Math.max(a,b));y++){
            var p=rung(y);if(!loaded(l,v,p)||!l.getFluidState(p).isEmpty())return false;
            var s=l.getBlockState(p);if(!s.is(Blocks.LADDER)||s.getValue(LadderBlock.FACING)!=facing||!s.canSurvive(l,p))return false;
        }return true;
    }
    Result begin(Worker w,ServerLevel l,SettlementData.Village v,BlockPos shaftTop,Direction inward,int arrivalY,long now){
        return begin(w,l,v,shaftTop,inward,arrivalY,now,p->true);
    }
    Result begin(Worker w,ServerLevel l,SettlementData.Village v,BlockPos shaftTop,Direction inward,int arrivalY,long now,
            java.util.function.Predicate<BlockPos> accept){
        var feet=w.blockPosition();int fromY=feet.getY();
        top=shaftTop;facing=inward;originY=fromY;finalY=arrivalY;
        boolean onRung=feet.getX()==top.getX()&&feet.getZ()==top.getZ();
        if(fromY>top.getY()+2)return Result.BLOCKED;
        if(arrivalY==fromY&&w.isOnGround()&&!onRung&&accept.test(feet))return Result.DONE;
        from=landing(l,v,fromY,p->true);to=landing(l,v,arrivalY,accept);
        if(to==null||!intact(l,v,fromY,arrivalY))return Result.BLOCKED;
        w.stopPath();deadline=now+120+14L*Math.abs(arrivalY-fromY);
        if(onRung){phase=3;return Result.WALKING;}
        if(from==null)return Result.BLOCKED;
        if(at(w,from)){phase=2;return Result.WALKING;}
        var path=w.getNavigation().createPath(from,0);
        if(path==null||!path.canReach())return Result.BLOCKED;
        for(int i=0;i<path.getNodeCount();i++){
            var n=path.getNode(i);var p=new BlockPos(n.x,n.y,n.z);
            if(!loaded(l,v,p)||!l.getFluidState(p).isEmpty())return Result.BLOCKED;
        }
        if(!w.getNavigation().moveTo(path,1))return Result.BLOCKED;
        deadline+=Worker.travelBudget(path,100);phase=1;return Result.WALKING;
    }
    Result tick(Worker w,ServerLevel l,SettlementData.Village v,long now){
        if(phase==0)return Result.DONE;
        if(now>deadline||!intact(l,v,originY,finalY)||!stand(l,v,to)){clear(w);return Result.BLOCKED;}
        if(phase==1){
            if(!at(w,from)){if(w.getNavigation().isDone()){clear(w);return Result.BLOCKED;}return Result.WALKING;}
            w.stopPath();phase=2;
        }
        if(phase==2&&step(w,l,Vec3.atBottomCenterOf(rung(originY))))phase=3;
        if(phase==3&&step(w,l,Vec3.atBottomCenterOf(rung(finalY))))phase=4;
        if(phase==4&&step(w,l,Vec3.atBottomCenterOf(to))){clear(w);return Result.DONE;}
        return Result.WALKING;
    }
    void clear(Worker w){if(phase!=0)w.stopPath();phase=0;}
    private static boolean at(Worker w,BlockPos p){return Vec3.atBottomCenterOf(p).distanceToSqr(w.position())<.18;}
    private static boolean step(Worker w,ServerLevel l,Vec3 target){
        var delta=target.subtract(w.position());double distance=delta.length();if(distance<.025)return true;
        var move=delta.scale(Math.min(.17,distance)/distance);if(!l.noCollision(w,w.getBoundingBox().move(move)))return false;
        w.move(MoverType.SELF,move);w.setDeltaMovement(Vec3.ZERO);w.fallDistance=0;return distance<.17;
    }
}
