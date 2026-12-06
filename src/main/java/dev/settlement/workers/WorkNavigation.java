package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.*;
import java.util.*;

final class WorkNavigation {
    private static final double[][] FACE={{.5,.57,.5},{.5,.88,.5},{.12,.62,.5},{.88,.62,.5},{.5,.62,.12},{.5,.62,.88}};
    private final Worker w;
    private BlockPos goal;
    private boolean sideTask,failed;
    private Path route;
    private final Set<BlockPos> tried=new HashSet<>();
    private int attempts,node;
    private long nextPlan,hardEnd,pathEnd,lastProgress;
    private Vec3 sample;
    WorkNavigation(Worker w){this.w=w;}
    boolean failed(){return failed;}
    void reset(){goal=null;route=null;tried.clear();attempts=0;failed=false;}
    Path find(ServerLevel l,BlockPos p,boolean side,Set<BlockPos> omit){
        var stands=w.workStands(l,p,side);stands.removeAll(omit);
        var path=stands.isEmpty()?null:w.getNavigation().createPath(stands,0);
        return path!=null&&path.canReach()?path:null;
    }
    private void target(BlockPos p,boolean side,long now){
        if(Objects.equals(goal,p)&&sideTask==side)return;
        reset();w.getNavigation().stop();goal=p.immutable();sideTask=side;
        nextPlan=now;hardEnd=now+Math.min(1350,300+(long)(Math.sqrt(p.distSqr(w.blockPosition()))*16));
    }
    private void use(Path path,long now){
        tried.add(path.getTarget().immutable());
        double speed=w.status().equals("carry")?1+.04*w.professions.level(WorkPriorities.Kind.HAUL):1;
        if(!w.getNavigation().moveTo(path,speed)){route=null;return;}
        route=path;node=path.getNextNodeIndex();lastProgress=now;sample=w.position();pathEnd=now+Worker.travelBudget(path,180);
    }
    void adopt(BlockPos p,boolean side,long now,Path path){target(p,side,now);attempts++;use(path,now);}
    void advance(ServerLevel l,BlockPos p,boolean side,long now){
        if(p==null||!l.hasChunkAt(p)||l.isOutsideBuildHeight(p)||!l.getWorldBorder().isWithinBounds(p)){reset();w.getNavigation().stop();failed=true;return;}
        target(p,side,now);
        if(failed)return;
        if(now>=hardEnd){failed=true;w.getNavigation().stop();return;}
        if(route!=null){
            if(route.getNextNodeIndex()>node||sample.distanceToSqr(w.position())>.09){lastProgress=now;node=route.getNextNodeIndex();sample=w.position();}
            var actual=w.getNavigation().getPath();
            if(actual!=null&&actual!=route&&actual.canReach()&&actual.getTarget().equals(route.getTarget())){route=actual;node=route.getNextNodeIndex();}
            if(actual!=null&&!w.getNavigation().isDone()&&now<pathEnd&&now-lastProgress<55)return;
            w.getNavigation().stop();route=null;nextPlan=now+6;
        }
        if(now<nextPlan)return;
        if(attempts>=4){failed=true;return;}
        attempts++;var chosen=find(l,p,side,tried);
        if(chosen!=null)use(chosen,now);
        if(route==null)nextPlan=now+8;
    }
    static boolean visible(ServerLevel l,Worker w,Vec3 eye,BlockPos p,boolean side){
        boolean floor=side&&l.getBlockState(p).getCollisionShape(l,p).isEmpty();
        for(var q:FACE){
            var h=l.clip(new ClipContext(eye,new Vec3(p.getX()+q[0],p.getY()+q[1],p.getZ()+q[2]),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,w));
            if(h.getType()==HitResult.Type.MISS||h.getBlockPos().equals(p)||floor&&h.getBlockPos().equals(p.below()))return true;
        }
        return false;
    }
}
