package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.*;
import net.minecraftforge.event.ForgeEventFactory;

/** One target at a time; each completed depth layer has a real, continuous exit ladder. */
final class VolumeMine {
    static boolean designFits(ServerLevel l,MineJob.Area a,int depth){
        return a!=null&&depth>=1&&depth<=MineJob.MAX_DEPTH&&a.low().getY()==a.high().getY()&&!a.low().equals(a.high())
            &&!l.isOutsideBuildHeight(a.low().below(depth));
    }
    static boolean includes(SettlementData.Village v,BlockPos p){
        return WorkZones.mines(v).stream().anyMatch(spec->includes(spec,p));
    }
    static boolean includes(WorkZones.MineSpec spec,BlockPos p){
        return spec.volume()&&SettlementMod.inFootprint(p,spec.area().low(),spec.area().high())
            &&p.getY()<=spec.area().low().getY()&&p.getY()>spec.area().low().getY()-(spec.mode()==MinePatterns.Mode.TUNNEL?2:spec.depth());
    }
    record Shaft(BlockPos top,Direction facing,int depth){
        int bottom(){return top.getY()-depth+1;}
        BlockPos at(int y){return new BlockPos(top.getX(),y,top.getZ());}
        BlockPos wall(int y){return at(y).relative(facing.getOpposite());}
        BlockState rung(){return Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,facing);}
        boolean placed(ServerLevel l,int y){return l.hasChunkAt(at(y))&&l.getBlockState(at(y)).equals(rung());}
    }
    private static boolean loaded(ServerLevel l,BlockPos p){
        return !l.isOutsideBuildHeight(p)&&l.hasChunkAt(p)&&l.getWorldBorder().isWithinBounds(p);
    }
    static Shaft findShaft(ServerLevel l,SettlementData.Village v){
        return v.mine==null?null:findShaft(l,v,new WorkZones.MineSpec(v.mine,v.mineOrigin,v.mineDepth,v.minePattern,v.mineVolume));
    }
    private static Shaft findShaft(ServerLevel l,SettlementData.Village v,WorkZones.MineSpec spec){
        var a=spec.area();
        if(!designFits(l,a,spec.depth()))return null;
        var candidates=new ArrayList<Shaft>();int y=a.low().getY();
        for(int x=a.low().getX();x<=a.high().getX();x++){
            candidates.add(new Shaft(new BlockPos(x,y,a.low().getZ()),Direction.SOUTH,spec.depth()));
            candidates.add(new Shaft(new BlockPos(x,y,a.high().getZ()),Direction.NORTH,spec.depth()));
        }
        for(int z=a.low().getZ();z<=a.high().getZ();z++){
            candidates.add(new Shaft(new BlockPos(a.low().getX(),y,z),Direction.EAST,spec.depth()));
            candidates.add(new Shaft(new BlockPos(a.high().getX(),y,z),Direction.WEST,spec.depth()));
        }
        var mark=spec.origin()==null?a.low():spec.origin();
        candidates.removeIf(s->!SettlementMod.inFootprint(s.top.relative(s.facing),a.low(),a.high()));
        candidates.sort(Comparator.comparingDouble(s->s.top.distSqr(mark)));
        // A deeper order extends the established entrance, rather than opening a parallel shaft.
        // Validate each new step at the excavation front, not the untouched lower part in advance.
        Shaft existing=null;int longest=0;
        for(var s:candidates){
            int count=0;
            for(int ly=y;ly>=s.bottom()&&intactRung(l,s,ly);ly--)count++;
            if(count>longest){existing=s;longest=count;}
        }
        if(existing!=null)return existing;
        for(var s:candidates){
            if(!v.contains(s.wall(y))||!Defense.safeTile(l,v,s.wall(y).above()))continue;
            if(usableShaft(l,s))return s;
        }
        return null;
    }
    private static boolean intactRung(ServerLevel l,Shaft s,int y){
        var at=s.at(y);var wall=s.wall(y);
        return loaded(l,at)&&loaded(l,wall)&&l.getFluidState(wall).isEmpty()
            &&s.placed(l,y)&&s.rung().canSurvive(l,at);
    }
    private static boolean usableShaft(ServerLevel l,Shaft s){
        for(int y=s.top().getY();y>=s.bottom();y--){
            var at=s.at(y);
            if(!loaded(l,at)||!l.getFluidState(at).isEmpty())return false;
            var state=l.getBlockState(at);
            if(existingLadder(state)?!s.placed(l,y):!state.isAir()&&supportsLadder(l,at))return false;
            var wall=s.wall(y);
            if(!loaded(l,wall)||!l.getFluidState(wall).isEmpty()||!s.rung().canSurvive(l,at))return false;
        }
        return true;
    }
    private static boolean existingLadder(BlockState state){
        return state.getBlock() instanceof LadderBlock;
    }
    private static boolean supportsLadder(ServerLevel l,BlockPos at){
        for(var facing:Direction.Plane.HORIZONTAL){
            var p=at.relative(facing);
            if(!loaded(l,p))continue;
            var state=l.getBlockState(p);
            if(existingLadder(state)&&state.getValue(LadderBlock.FACING)==facing)return true;
        }
        return false;
    }
    private boolean allowed(ServerLevel l,SettlementData d,SettlementData.Village v,BlockPos at){
        if(!includes(selected,at)||!v.contains(at)||!loaded(l,at)||l.getBlockEntity(at)!=null||!l.getFluidState(at).isEmpty()
            ||d.buildClaims.containsKey(at.asLong())||d.fieldClaims.containsKey(at.asLong())
            ||d.demolitionClaims.containsKey(at.asLong())||d.reserved.containsKey(at.asLong()))return false;
        for(var other:d.villages.values()){
            if(other!=v&&includes(other,at)||other.projects.values().stream().anyMatch(x->x.cells.containsKey(at)))return false;
        }
        var state=l.getBlockState(at);
        if(!state.isAir()&&supportsLadder(l,at))return false;
        if(!state.isAir()&&!(state.is(BlockTags.DIRT)||state.is(BlockTags.SAND)||state.is(Blocks.GRAVEL)||state.is(Blocks.CLAY)
             ||state.is(Blocks.COBBLESTONE)||state.is(BlockTags.BASE_STONE_OVERWORLD)||state.is(BlockTags.BASE_STONE_NETHER)
             ||state.is(MineJob.ORES)))return false;
        if(!state.isAir()&&state.getDestroySpeed(l,at)<=-1)return false;
        if(l.getBlockState(at.above()).getBlock() instanceof FallingBlock)return false;
        for(var dir:Direction.values()){
            var p=at.relative(dir);
            if(!loaded(l,p)||!l.getFluidState(p).isEmpty())return false;
            if(dir==Direction.UP&&!includes(selected,p)&&!l.getBlockState(p).isAir()&&!Blueprints.clearable(l.getBlockState(p))&&!existingLadder(l.getBlockState(p)))return false;
        }
        return true;
    }
    private final Worker w;
    private final WorkTools.Fetch tools=new WorkTools.Fetch();
    private final MineLighting lighting=new MineLighting();
    private MinePatterns.Plan plan;
    private final MineClimb climb=new MineClimb();
    private record Obstruction(long until,String reason){}
    private static final class Scan {
        final Map<BlockPos,Obstruction> blocked=new HashMap<>();
        long next;
        String reason="mine_stair_access";
    }
    private final Map<WorkZones.MineSpec,Scan> scans=new HashMap<>();
    private final Map<BlockPos,Long> unavailableStocks=new HashMap<>();
    private Scan scan;
    private Shaft shaft;
    private BlockPos cell,source;
    private ItemStack ladders=ItemStack.EMPTY;
    private BlockState expected;
    private boolean active,placing,leaving,fetching,triedPath,triedClimb;
    private long routeUntil,finish;
    private int completed,frontY;
    VolumeMine(Worker w){this.w=w;}
    boolean active(){return active;}
    boolean climbing(){return climb.active();}
    void save(CompoundTag n){if(!ladders.isEmpty())n.put("MiningLadders",ladders.save(new CompoundTag()));}
    void load(CompoundTag n){ladders=ItemStack.of(n.getCompound("MiningLadders"));if(!ladders.is(Items.LADDER))ladders=ItemStack.EMPTY;}
    void drop(){if(!ladders.isEmpty())w.spawnAtLocation(ladders);ladders=ItemStack.EMPTY;}
    boolean hasReturn(SettlementData.Village v){return !active&&!ladders.isEmpty()&&(v==null||WorkZones.mines(v).stream().noneMatch(WorkZones.MineSpec::volume));}
    ItemStack supply(){return ladders;}
    void clear(SettlementData d){
        release(d);active=leaving=fetching=false;source=null;climb.clear(w);tools.reset();completed=0;
    }
    private void release(SettlementData d){
        if(cell!=null)d.mineClaims.remove(cell.asLong(),w.getUUID());
        cell=null;expected=null;routeUntil=finish=0;placing=triedPath=triedClimb=false;w.stopPath();
    }
    private WorkZones.MineSpec selected;
    boolean start(ServerLevel l,SettlementData d,SettlementData.Village v,long now,WorkZones.MineSpec spec){
        if(!spec.volume())return false;
        if(!Objects.equals(spec,selected)){
            selected=spec;shaft=null;plan=MinePatterns.of(spec.mode(),spec.area(),spec.depth(),spec.origin());
            scans.keySet().retainAll(WorkZones.mines(v));
            scan=scans.computeIfAbsent(spec,key->new Scan());
        }
        if(now<scan.next){w.workState(scan.reason);return false;}
        if(shaft==null||!intactRung(l,shaft,shaft.top().getY()))shaft=findShaft(l,v,spec);
        if(shaft==null||plan==null)return pause(now,"mine_no_shaft");
        if(!loaded(l,shaft.top))return pause(now,"mine_stair_access");
        completed=0;frontY=shaft.top().getY();leaving=false;lighting.newTrip();
        scan.blocked.values().removeIf(b->b.until()<=now);
        unavailableStocks.values().removeIf(t->t<=now);
        active=choose(l,d,v,now);
        return active;
    }
    private boolean pause(long now,String reason){
        scan.reason=reason;scan.next=now+30;w.workState(reason);return false;
    }
    private boolean debug(ServerLevel l){return SettlementMod.debugEnabled(l,w.getOwner());}
    private int missing(ServerLevel l){
        int n=0;for(int y=shaft.top.getY();y>=shaft.bottom();y--)if(!shaft.placed(l,y))n++;
        return n;
    }
    private boolean choose(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        var a=selected.area();
        // Blocks and installed rungs, not a cursor left from another order, define the current front.
        for(int y=frontY;y>=shaft.bottom();y--){
            frontY=y;
            var rung=shaft.at(y);
            if(!intactRung(l,shaft,y)){
                if(!loaded(l,rung))return pause(now,"mine_stair_access");
                if(!allowed(l,d,v,rung)||!shaft.rung().canSurvive(l,rung))return pause(now,"mine_stair_unsafe");
                if(d.mineClaims.containsKey(rung.asLong()))return pause(now,"mine_busy");
                if(scan.blocked.containsKey(rung))return pause(now,scan.blocked.get(rung).reason());
                if(!ladders.is(Items.LADDER)&&!debug(l)){
                    // Deliver any current load and climb out before walking to the supply chest.
                    if(w.blockPosition().getY()<=shaft.top().getY())return pause(now,"mine_ladders");
                    source=Stocks.pickSupplies(l,v,w.blockPosition(),Items.LADDER,missing(l),unavailableStocks.keySet());
                    if(source==null)return pause(now,"mine_ladders");
                    w.stopPath();w.workState("mine_ladders_fetch");return true;
                }
                return claim(l,d,rung,l.isEmptyBlock(rung));
            }
            var options=new ArrayList<BlockPos>();
            boolean unsafe=false,access=false,busy=false;
            String obstruction=null;
            for(int x=a.low().getX();x<=a.high().getX();x++)for(int z=a.low().getZ();z<=a.high().getZ();z++){
                var at=new BlockPos(x,y,z);if(at.equals(rung)||!plan.contains(at)&&!MinePatterns.access(plan,shaft,at))continue;
                if(!loaded(l,at)){access=true;continue;}
                var state=l.getBlockState(at);
                if(state.isAir()||MineLighting.fixture(state))continue;
                // A dry access ladder and its support are retained, not counted as unfinished work.
                if(l.getFluidState(at).isEmpty()&&(existingLadder(state)||supportsLadder(l,at)))continue;
                if(d.mineClaims.containsKey(at.asLong()))busy=true;
                else if(!allowed(l,d,v,at))unsafe=true;
                else if(scan.blocked.containsKey(at))obstruction=scan.blocked.get(at).reason();
                else options.add(at);
            }
            options.sort(Comparator.<BlockPos>comparingInt(p->p.distManhattan(rung)).thenComparingDouble(p->p.distSqr(w.blockPosition())));
            for(var p:options)if(claim(l,d,p,false))return true;
            if(unsafe||access||busy||obstruction!=null||!options.isEmpty())
                return pause(now,unsafe?"mine_stair_unsafe":access?"mine_stair_access":obstruction!=null?obstruction:"mine_busy");
        }
        return pause(now,"mine_volume_complete");
    }
    private boolean claim(ServerLevel l,SettlementData d,BlockPos p,boolean place){
        if(d.mineClaims.putIfAbsent(p.asLong(),w.getUUID())!=null)return false;
        cell=p;placing=place;expected=l.getBlockState(p);w.stopPath();w.workState(place?"mine_ladder_place":"mine_work");return true;
    }
    private boolean ready(ServerLevel l){
        if(!WorkerGroundNavigation.stableForWork(w))return false;
        if(w.distanceToSqr(Vec3.atCenterOf(cell))>10.9||w.distanceToSqr(Vec3.atCenterOf(cell))<.17)return false;
        if(!placing&&w.getBoundingBox().intersects(new AABB(cell.above())))return false;
        return WorkNavigation.visible(l,w,w.getEyePosition(),cell,true);
    }
    private boolean findApproach(ServerLevel l,SettlementData.Village v,long now){
        if(ready(l))return true;
        if(routeUntil!=0&&!w.getNavigation().isDone()&&now<routeUntil)return false;
        if(routeUntil!=0){w.stopPath();routeUntil=0;}
        var stands=workStands(l,v);
        if(!triedPath){
            triedPath=true;
            var route=approach(l,v,stands);
            if(route!=null&&w.getNavigation().moveTo(route,1)){
                routeUntil=now+Worker.travelBudget(route,120);return false;
            }
        }
        // A fresh lower layer frequently has no landing at target Y. Prefer a
        // real working position on one of the intact layers, including above it.
        if(!triedClimb){
            triedClimb=true;
            int first=Math.min(shaft.top().getY()+1,cell.getY()+2);
            int last=Math.max(shaft.bottom(),cell.getY()-1);
            for(int y=first;y>=last;y--){
                var result=climb.begin(w,l,v,shaft.top,shaft.facing,y,now,stands::contains);
                if(result==MineClimb.Result.WALKING)return false;
            }
        }
        routeUntil=now;
        return false;
    }
    private Set<BlockPos> workStands(ServerLevel l,SettlementData.Village v){
        Set<BlockPos> stands=new LinkedHashSet<>();
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-1;dy<=2;dy++){
            if(dx*dx+dz*dz>5||dx==0&&dz==0)continue;
            var p=cell.offset(dx,dy,dz);
            if(!loaded(l,p)||!loaded(l,p.below())||!loaded(l,p.above()))continue;
            var feet=Vec3.atBottomCenterOf(p);
            if(feet.distanceToSqr(Vec3.atCenterOf(cell))<=10.5
                 &&Defense.safeTile(l,v,p)&&!WorkerGroundNavigation.blockedFoot(l,p)
                 &&WorkNavigation.visible(l,w,feet.add(0,w.getEyeHeight(),0),cell,true))stands.add(p);
        }
        return stands;
    }
    private Path approach(ServerLevel l,SettlementData.Village v,Set<BlockPos> stands){
        if(stands.isEmpty())return null;
        var path=w.getNavigation().createPath(stands,0);
        if(path==null||!path.canReach())return null;
        for(int i=0;i<path.getNodeCount();i++){
            var n=path.getNode(i);var p=new BlockPos(n.x,n.y,n.z);
            if(!loaded(l,p)||!v.contains(p)||!l.getFluidState(p).isEmpty())return null;
        }
        return path;
    }
    void tick(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        if(climb.active()){
            var action=climb.tick(w,l,v,now);
            if(action==MineClimb.Result.WALKING)return;
            routeUntil=0;
            if(action==MineClimb.Result.BLOCKED){
                if(leaving){clear(d);pause(now,"mine_stair_access");}
                else fail(d,now,"mine_stair_access");
                return;
            }
        }
        if(leaving){exit(l,d,v,now);return;}
        if(!WorkZones.mineActive(v,selected)){leave(l,d,v,now);return;}
        if(source!=null){
            var box=Stocks.at(l,v,source);
            if(box==null||!Stocks.registered(l,v,source)||w.travelExpired(now)){unavailableStocks.put(source,now+100);clear(d);pause(now,"blocked_stock");return;}
            if(!w.reach(l,source,now,false))return;
            int need=missing(l);
            if(need>0&&w.carryRoom()==0){clear(d);pause(now,"stock_full");return;}
            if(need>0){
                ladders=Blueprints.take(box,Items.LADDER,Math.min(need,w.carryRoom()));
                if(ladders.isEmpty()){unavailableStocks.put(source,now+100);clear(d);pause(now,"mine_ladders");return;}
            }
            source=null;w.stopPath();
            if(!choose(l,d,v,now)){clear(d);return;}
        }
        if(finish==0&&w.blockPosition().getY()>shaft.top.getY()&&lighting.fetch(w,l,v,now)){routeUntil=0;triedPath=triedClimb=false;return;}
        if(cell==null){leave(l,d,v,now);return;}
        if(!loaded(l,cell)){fail(d,now,"mine_stair_access");return;}
        if(!expected.equals(l.getBlockState(cell))||!w.getUUID().equals(d.mineClaims.get(cell.asLong()))
            ||!allowed(l,d,v,cell)){fail(d,now,"mine_stair_unsafe");return;}
        if(!placing&&finish==0&&w.blockPosition().getY()>=shaft.top.getY()&&tools.pending(w,l,v,expected,now,WorkPriorities.Kind.MINE)){fetching=true;return;}
        if(fetching){fetching=false;routeUntil=0;triedPath=triedClimb=false;}
        if(!findApproach(l,v,now)){if(!climb.active()&&routeUntil!=0&&now>=routeUntil)fail(d,now,"mine_stair_access");return;}
        w.getNavigation().stop();w.getLookControl().setLookAt(cell.getX()+.5,cell.getY()+.5,cell.getZ()+.5);
        var tool=placing?ItemStack.EMPTY:w.workTool(expected);
        if(finish==0){finish=now+(placing?9:w.workTicks(WorkPriorities.Kind.MINE,WorkTools.ticks(expected,l,cell,tool)));w.swing(InteractionHand.MAIN_HAND);return;}
        if(now<finish)return;
        if(!ForgeEventFactory.getMobGriefingEvent(l,w)){fail(d,now,"mine_stair_unsafe");return;}
        if(placing){
            var state=shaft.rung();
            if(!l.isEmptyBlock(cell)||!state.canSurvive(l,cell)||!ladders.is(Items.LADDER)&&!debug(l)
                ||ForgeEventFactory.onBlockPlace(w,BlockSnapshot.create(l.dimension(),l,cell),shaft.facing)
                ||!l.setBlockAndUpdate(cell,state)){fail(d,now,"mine_ladders");return;}
            if(!debug(l))ladders.shrink(1);
        }else{
            if(!l.getEntitiesOfClass(LivingEntity.class,new AABB(cell.above())).isEmpty()
                ||ForgeHooks.onBlockBreakEvent(l,GameType.SURVIVAL,FakePlayerFactory.getMinecraft(l),cell)==-1){fail(d,now,"mine_stair_unsafe");return;}
            var drops=l.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)?WorkTools.drops(expected,l,cell,null,w,tool):List.<ItemStack>of();
            if(!w.canCarryAll(drops)||!l.destroyBlock(cell,false,w)){fail(d,now,"stock_full");return;}
            w.earn(WorkPriorities.Kind.MINE);w.wearTool(tool);for(var item:drops)w.stash(item);completed++;
        }
        var last=cell;boolean needsRung=!placing&&cell.equals(shaft.at(cell.getY()));
        if(!placing&&!needsRung)lighting.place(w,l,last,p->plan.contains(p)||MinePatterns.access(plan,shaft,p)||p.equals(shaft.at(p.getY())));
        release(d);
        if(needsRung){claim(l,d,last,true);return;}
        if(completed<12&&choose(l,d,v,now))return;
        leave(l,d,v,now);
    }
    private void fail(SettlementData d,long now,String why){
        if(cell!=null)scan.blocked.put(cell,new Obstruction(now+200,why));
        release(d);leaving=true;pause(now,why);
    }
    private void leave(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        release(d);leaving=true;exit(l,d,v,now);
    }
    private void exit(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        if(w.blockPosition().getY()>=shaft.top.getY()+1){
            clear(d);w.workState(w.hasHaul()?"carry":now<scan.next?scan.reason:"waiting");w.defer(now+6);return;
        }
        var it=climb.begin(w,l,v,shaft.top,shaft.facing,shaft.top.getY()+1,now);
        if(it==MineClimb.Result.BLOCKED){clear(d);pause(now,"mine_stair_access");}
        else w.workState("mine_exit");
    }
}
