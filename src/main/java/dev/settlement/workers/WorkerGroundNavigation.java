package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.control.JumpControl;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class WorkerGroundNavigation extends GroundPathNavigation {
    WorkerGroundNavigation(Mob w,Level l){super(w,l);setCanOpenDoors(true);}
    static boolean barrier(BlockGetter l,BlockPos p){
        var s=l.getBlockState(p);
        return s.is(BlockTags.FENCES)||s.is(BlockTags.WALLS)||s.getBlock() instanceof FenceGateBlock&&!s.getValue(FenceGateBlock.OPEN);
    }
    static boolean blockedFoot(Level l,BlockPos p){return !l.hasChunkAt(p)||barrier(l,p)||barrier(l,p.below());}
    private static boolean dry(Level l,BlockPos p){
        return !l.isOutsideBuildHeight(p)&&l.hasChunkAt(p)&&l.getWorldBorder().isWithinBounds(p)&&l.getFluidState(p).isEmpty();
    }
    private static boolean rung(Level l,BlockPos p){
        if(!dry(l,p))return false;
        var state=l.getBlockState(p);
        return state.is(Blocks.LADDER)&&state.canSurvive(l,p);
    }
    private static boolean headroom(Level l,BlockPos p){
        return dry(l,p)&&dry(l,p.above())&&(rung(l,p)||l.getBlockState(p).getCollisionShape(l,p).isEmpty())
            &&(rung(l,p.above())||l.getBlockState(p.above()).getCollisionShape(l,p.above()).isEmpty());
    }
    private static boolean shaft(Level l,BlockPos p){
        // The one clear cell immediately above a ladder is the dismount tile.
        return headroom(l,p)&&(rung(l,p)||rung(l,p.below()));
    }
    private static boolean stand(Level l,BlockPos p){
        return headroom(l,p)&&!blockedFoot(l,p)&&l.getBlockState(p.below()).isFaceSturdy(l,p.below(),Direction.UP);
    }
    static boolean stableForWork(Mob w){
        var at=w.blockPosition();
        return dry(w.level,at)&&(rung(w.level,at)||w.isOnGround()&&!blockedFoot(w.level,at)
            &&w.level.getBlockState(at.below()).isFaceSturdy(w.level,at.below(),Direction.UP));
    }
    boolean traversingLadder(){return getPath()!=null&&!getPath().isDone()&&shaft(level,mob.blockPosition());}
    @Override protected boolean canUpdatePath(){return super.canUpdatePath()||shaft(level,mob.blockPosition());}
    @Override protected PathFinder createPathFinder(int cap){
        nodeEvaluator=new WalkNodeEvaluator(){
            private Node ladderNode(BlockPos p){
                var n=getNode(p);n.type=BlockPathTypes.WALKABLE;n.costMalus=0;return n;
            }
            @Override public Node getStart(){
                var p=mob.blockPosition();
                return shaft(WorkerGroundNavigation.this.level,p)?ladderNode(p):super.getStart();
            }
            private int add(Node[] out,int n,BlockPos p){
                for(int i=0;i<n;i++)if(out[i].x==p.getX()&&out[i].y==p.getY()&&out[i].z==p.getZ())return n;
                var node=ladderNode(p);
                if(n<out.length&&!node.closed)out[n++]=node;
                return n;
            }
            @Override public int getNeighbors(Node[] out,Node from){
                var level=WorkerGroundNavigation.this.level;var here=new BlockPos(from.x,from.y,from.z);
                boolean onShaft=shaft(level,here);
                int count=super.getNeighbors(out,from),kept=0;
                for(int i=0;i<count;i++){
                    var to=out[i];var next=new BlockPos(to.x,to.y,to.z);
                    if(blockedFoot(level,next)||to.y<from.y-1)continue;
                    if(onShaft&&(to.y!=from.y||!stand(level,next)))continue;
                    if(to.x!=from.x&&to.z!=from.z){
                        int y=Math.min(from.y,to.y);
                        if(blockedFoot(level,new BlockPos(to.x,y,from.z))||blockedFoot(level,new BlockPos(from.x,y,to.z)))continue;
                    }
                    out[kept++]=to;
                }
                if(onShaft){
                    if(rung(level,here)&&shaft(level,here.above()))kept=add(out,kept,here.above());
                    if(rung(level,here.below())&&shaft(level,here.below()))kept=add(out,kept,here.below());
                }
                for(var side:Direction.Plane.HORIZONTAL){
                    var next=here.relative(side);
                    if(onShaft?stand(level,next):shaft(level,next)&&stand(level,here))kept=add(out,kept,next);
                }
                return kept;
            }
        };
        nodeEvaluator.setCanPassDoors(true);return new PathFinder(nodeEvaluator,cap);
    }
    private BlockPos ladderTarget;
    private double ladderDistance;
    private int ladderStall;
    private Path inspectedPath;
    private final java.util.BitSet expectedLadder=new java.util.BitSet();
    private void inspect(Path p){
        inspectedPath=p;expectedLadder.clear();
        if(p!=null)for(int i=p.getNextNodeIndex();i<p.getNodeCount();i++)
            if(shaft(level,p.getNodePos(i)))expectedLadder.set(i);
    }
    @Override public boolean moveTo(Path p,double speed){
        boolean ok=super.moveTo(p,speed);
        if(getPath()!=inspectedPath)inspect(getPath());
        return ok;
    }
    @Override public void stop(){super.stop();ladderTarget=null;ladderStall=0;inspect(null);}
    @Override protected boolean canMoveDirectly(Vec3 from,Vec3 to){return false;}
    @Override public void tick(){
        var p=getPath();
        if(p==null||p.isDone()){super.tick();return;}
        var current=mob.blockPosition();var next=p.getNextNodePos();
        if(p!=inspectedPath)inspect(p);
        if(expectedLadder.get(p.getNextNodeIndex())&&!shaft(level,next)){stop();return;}
        if(blockedFoot(level,next)||next.getY()<current.getY()-1){stop();return;}
        if(!shaft(level,current)&&!shaft(level,next)){
            if(ladderTarget!=null&&!stand(level,next)){stop();return;}
            ladderTarget=null;super.tick();return;
        }
        // Only travel between actual ladder cells (or a real landing). If a
        // rung is removed after planning, never continue across the empty shaft.
        if(!shaft(level,next)&&!stand(level,next)||!shaft(level,current)&&!stand(level,current)){stop();return;}
        tick++;
        var target=Vec3.atBottomCenterOf(next);
        var delta=target.subtract(mob.position());double distance=delta.length();
        if(!next.equals(ladderTarget)||distance<ladderDistance-.015){ladderTarget=next;ladderDistance=distance;ladderStall=0;}
        else if(++ladderStall>24){stop();return;}
        if(distance<.055){p.advance();ladderTarget=null;return;}
        mob.getMoveControl().setWantedPosition(mob.getX(),mob.getY(),mob.getZ(),0);
        mob.getLookControl().setLookAt(target.x,target.y+mob.getEyeHeight(),target.z);
        var move=delta.scale(Math.min(.22,distance)/distance);
        if(!level.noCollision(mob,mob.getBoundingBox().move(move)))return;
        mob.move(MoverType.SELF,move);
        mob.setDeltaMovement(Vec3.ZERO);
        mob.fallDistance=0;
        if(target.distanceToSqr(mob.position())<.003025){p.advance();ladderTarget=null;}
    }
    static JumpControl jumpGuard(Mob m){
        return new JumpControl(m){
            @Override public void jump(){
                if(m.isOnGround()&&!m.isInWater()&&hitsBarrier(m)){m.getNavigation().stop();return;}
                super.jump();
            }
        };
    }
    private static boolean hitsBarrier(Mob m){
        var move=m.getMoveControl();
        double dx=move.getWantedX()-m.getX(),dz=move.getWantedZ()-m.getZ(),d=Math.hypot(dx,dz);if(d<.02)return false;
        var bb=m.getBoundingBox();
        var foot=new AABB(bb.minX,bb.minY+.02,bb.minZ,bb.maxX,bb.minY+1.01,bb.maxZ);
        var l=m.level;
        for(double dist:new double[]{.18,.34,.52}){
            double step=Math.min(dist,d)/d;
            var swept=foot.move(dx*step,0,dz*step).inflate(.01);
            var low=new BlockPos(swept.minX,swept.minY-1,swept.minZ);var high=new BlockPos(swept.maxX,swept.maxY,swept.maxZ);
            for(var p:BlockPos.betweenClosed(low,high)){
                if(!l.hasChunkAt(p)||!barrier(l,p))continue;
                for(var box:l.getBlockState(p).getCollisionShape(l,p).toAabbs())if(swept.intersects(box.move(p.getX(),p.getY(),p.getZ())))return true;
            }
        }
        return false;
    }
}
