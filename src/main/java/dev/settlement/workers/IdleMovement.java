package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;

final class IdleMovement {
    static final double WALK_SPEED=.30;
    private static final double WANDER_SPEED=.68;
    private final Worker worker;
    private Path route;
    private long readyAt, endsAt;

    IdleMovement(Worker worker){this.worker=worker;}

    // Cancels only our own path. Jobs can replace its route without losing theirs.
    void stop(){
        if(route!=null&&worker.getNavigation().getPath()==route&&!worker.getNavigation().isDone()){
            worker.getNavigation().stop();
            worker.getMoveControl().setWantedPosition(worker.getX(),worker.getY(),worker.getZ(),0);
        }
        reset();
    }

    // Called after the worker itself has reset navigation for a job.
    void reset(){route=null;readyAt=endsAt=0;}

    void tick(ServerLevel level,SettlementData.Village village,long now){
        if(!worker.isOnGround()||worker.isSleeping()||worker.isInWater())return;
        var nav=worker.getNavigation();
        if(route!=null){
            if(nav.getPath()==route&&!nav.isDone()){
                if(now<endsAt&&village.contains(route.getTarget()))return;
                stop();
            }
            route=null;
            readyAt=nextWalk(now);
            return;
        }
        if(!nav.isDone())return;
        if(readyAt==0){readyAt=nextWalk(now);return;}
        if(now<readyAt)return;
        readyAt=nextWalk(now);

        var random=worker.getRandom();
        var origin=worker.blockPosition();
        // Keep the search cheap and local. No forced chunk loading and no guaranteed route
        // in a boxed-in room is required: remaining neutral in place is valid there.
        int attempts=0;
        for(int i=0;i<18&&attempts<3;i++){
            int x=random.nextInt(13)-6,z=random.nextInt(13)-6;
            if(x*x+z*z<9||x*x+z*z>40)continue;
            BlockPos point=null;
            for(int y:new int[]{0,1,-1}){
                var p=origin.offset(x,y,z);
                if(safe(level,village,p)){point=p;break;}
            }
            if(point==null)continue;
            attempts++;
            var candidate=nav.createPath(point,0);
            if(candidate==null||!candidate.canReach()||!inside(level,village,candidate))continue;
            if(!nav.moveTo(candidate,WANDER_SPEED))continue;
            route=nav.getPath();endsAt=now+120;
            return;
        }
    }

    private long nextWalk(long now){return now+70+worker.getRandom().nextInt(81);}

    private static boolean inside(ServerLevel level,SettlementData.Village village,Path candidate){
        for(int i=0;i<candidate.getNodeCount();i++){
            var n=candidate.getNode(i);
            var p=new BlockPos(n.x,n.y,n.z);
            if(!village.contains(p)||!level.hasChunkAt(p)||!level.getWorldBorder().isWithinBounds(p))return false;
            var floor=level.getBlockState(p.below());
            if(!level.getFluidState(p).isEmpty()||floor.is(Blocks.FARMLAND)||hazard(level,p)||hazard(level,p.below()))return false;
        }
        return true;
    }

    private static boolean safe(ServerLevel level,SettlementData.Village village,BlockPos p){
        if(!village.contains(p)||!level.hasChunkAt(p)||!level.getWorldBorder().isWithinBounds(p)
            ||level.isOutsideBuildHeight(p.below())||level.isOutsideBuildHeight(p.above()))return false;
        var floor=level.getBlockState(p.below());
        return floor.isFaceSturdy(level,p.below(),Direction.UP)&&!floor.is(Blocks.FARMLAND)&&!hazard(level,p.below())
            &&!hazard(level,p)&&level.getFluidState(p).isEmpty()&&level.getFluidState(p.above()).isEmpty()
            &&level.getBlockState(p).getCollisionShape(level,p).isEmpty()
            &&level.getBlockState(p.above()).getCollisionShape(level,p.above()).isEmpty();
    }

    private static boolean hazard(ServerLevel level,BlockPos p){
        var at=level.getBlockState(p);
        return at.is(Blocks.CACTUS)||at.is(Blocks.MAGMA_BLOCK)||at.is(Blocks.FIRE)||at.is(Blocks.SOUL_FIRE)
            ||at.is(Blocks.CAMPFIRE)||at.is(Blocks.SOUL_CAMPFIRE)||at.is(Blocks.POWDER_SNOW)
            ||at.is(Blocks.SWEET_BERRY_BUSH)||at.is(Blocks.WITHER_ROSE);
    }
}
