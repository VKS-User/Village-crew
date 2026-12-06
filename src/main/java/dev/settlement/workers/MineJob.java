package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.ForgeEventFactory;

final class MineJob {
    static final int MAX_DEPTH=24, HORIZONTAL_CAP=32;
    static final TagKey<Block> ORES=BlockTags.create(new ResourceLocation("forge","ores"));
    record Area(BlockPos low,BlockPos high) {
        boolean contains(BlockPos p){return p.getX()>=low.getX()&&p.getX()<=high.getX()&&p.getY()>=low.getY()&&p.getY()<=high.getY()&&p.getZ()>=low.getZ()&&p.getZ()<=high.getZ();}
        boolean overlaps(Area o){return high.getX()>=o.low.getX()&&o.high.getX()>=low.getX()&&high.getY()>=o.low.getY()&&o.high.getY()>=low.getY()&&high.getZ()>=o.low.getZ()&&o.high.getZ()>=low.getZ();}
        CompoundTag save(){var n=new CompoundTag();n.putLong("A",low.asLong());n.putLong("B",high.asLong());return n;}
        static Area load(CompoundTag n){return of(BlockPos.of(n.getLong("A")),BlockPos.of(n.getLong("B")));}
        static Area of(BlockPos a,BlockPos b){
            long dx=Math.abs((long)a.getX()-b.getX()), dy=Math.abs((long)a.getY()-b.getY()), dz=Math.abs((long)a.getZ()-b.getZ());
            // Old volumetric quarries keep the original limit; new horizontal marks can fit a long stair.
            int horizontalCap=dy==0?HORIZONTAL_CAP:8;
            if(dx>=horizontalCap||dz>=horizontalCap||dy>=8)return null;
            return new Area(new BlockPos(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ())),
                new BlockPos(Math.max(a.getX(),b.getX()),Math.max(a.getY(),b.getY()),Math.max(a.getZ(),b.getZ())));
        }
    }

    /** Marks ground, not free air: the entry feet are one block above the selected Y. */
    record Stair(Area area,int depth,Direction direction,BlockPos entry) {
        static Stair of(Area area,int depth){return of(area,depth,null);}
        static Stair of(Area area,int depth,BlockPos origin){
            if(area==null||depth<1||depth>MAX_DEPTH||area.low.getY()!=area.high.getY())return null;
            int width=area.high.getX()-area.low.getX(),length=area.high.getZ()-area.low.getZ();
            if(Math.max(width,length)<depth)return null;
            boolean east=width>=length;
            if(origin!=null&&area.contains(origin)){
                boolean forward=east?origin.getX()-area.low.getX()<=width/2:origin.getZ()-area.low.getZ()<=length/2;
                var dir=east?(forward?Direction.EAST:Direction.WEST):(forward?Direction.SOUTH:Direction.NORTH);
                var edge=east?new BlockPos(forward?area.low.getX():area.high.getX(),area.low.getY(),origin.getZ())
                    :new BlockPos(origin.getX(),area.low.getY(),forward?area.low.getZ():area.high.getZ());
                return new Stair(area,depth,dir,edge.above());
            }
            var entry=area.low.offset(east?0:width/2,1,east?length/2:0);
            return new Stair(area,depth,east?Direction.EAST:Direction.SOUTH,entry);
        }
        BlockPos feet(int step){return entry.relative(direction,step).below(step);}
        /** Tall enough for jumping back up without hitting the ceiling on the lower step. */
        static final int CLEARANCE=3;
        boolean includes(BlockPos p){
            int step=(p.getX()-entry.getX())*direction.getStepX()+(p.getZ()-entry.getZ())*direction.getStepZ();
            if(step<1||step>depth)return false;
            var feet=feet(step);
            return feet.getX()==p.getX()&&feet.getZ()==p.getZ()
                &&p.getY()>=feet.getY()&&p.getY()<feet.getY()+CLEARANCE;
        }
    }

    private final Worker w;
    private final VolumeMine volume;
    private final MineLighting lighting=new MineLighting();
    private MinePatterns.Plan tunnel;
    private final WorkTools.Fetch tools=new WorkTools.Fetch();
    private Area area;
    private BlockPos origin;
    private int depth,batch;
    private BlockPos cell,stairStand;
    private BlockState block;
    private long until,strike;
    private final Map<BlockPos,Long> blocked=new HashMap<>();
    private final Map<BlockPos,String> reasons=new HashMap<>();
    private boolean fetching;
    MineJob(Worker w){this.w=w;volume=new VolumeMine(w);}
    boolean active(){return cell!=null||volume.active();}
    boolean climbing(){return volume.climbing();}
    void save(CompoundTag n){volume.save(n);}
    void load(CompoundTag n){volume.load(n);}
    void drop(){volume.drop();}
    boolean refundLadders(SettlementData.Village v){return volume.hasReturn(v);}
    ItemStack ladderCargo(){return volume.supply();}
    void clear(SettlementData d){
        if(volume.active())volume.clear(d);
        if(cell!=null)d.mineClaims.remove(cell.asLong(),w.getUUID());
        cell=stairStand=null;until=strike=0;fetching=false;tools.reset();w.stopPath();
    }

    private boolean bounded(ServerLevel l,SettlementData.Village v,BlockPos p){
        return v.contains(p)&&!l.isOutsideBuildHeight(p)&&l.hasChunkAt(p)&&l.getWorldBorder().isWithinBounds(p);
    }
    private boolean eligible(ServerLevel l,SettlementData d,SettlementData.Village v,BlockPos p,boolean stair){
        long key=p.asLong();
        if(!bounded(l,v,p)||l.isOutsideBuildHeight(p.above())||d.buildClaims.containsKey(key)||d.fieldClaims.containsKey(key)
            ||d.demolitionClaims.containsKey(key)||d.reserved.containsKey(key)||l.getBlockEntity(p)!=null||!l.getFluidState(p).isEmpty())return false;
        for(var other:d.villages.values()){
            if(!other.contains(p))continue;
            if(other.projects.values().stream().anyMatch(q->q.cells.containsKey(p)))return false;
            if(other!=v&&VolumeMine.includes(other,p))return false;
            if(other!=v&&other.mine!=null){
                var path=Stair.of(other.mine,other.mineDepth,other.mineOrigin);
                if(other.mineVolume?VolumeMine.includes(other,p):path!=null?path.includes(p):other.mine.contains(p))return false;
            }
        }
        var b=l.getBlockState(p);
        boolean rock=b.is(BlockTags.MINEABLE_WITH_PICKAXE)
            &&(b.is(BlockTags.BASE_STONE_OVERWORLD)||b.is(BlockTags.BASE_STONE_NETHER)||b.is(ORES)||b.is(Blocks.COBBLESTONE));
        boolean soil=stair&&(b.is(BlockTags.DIRT)||b.is(BlockTags.SAND)||b.is(Blocks.GRAVEL)||b.is(Blocks.CLAY))
            &&!b.is(Blocks.FARMLAND);
        // Use the real tool for drops and speed; hands may remove unsuitable ore, but yield no drops.
        if(!(rock||soil)||b.getDestroySpeed(l,p)<0)return false;
        if(l.getBlockState(p.above()).getBlock() instanceof FallingBlock)return false;
        for(var side:Direction.values()){
            var at=p.relative(side);
            if(!l.hasChunkAt(at)||!l.getFluidState(at).isEmpty())return false;
        }
        return true;
    }

    private boolean sees(ServerLevel l,Vec3 eye,BlockPos p,boolean stair){
        var hit=l.clip(new ClipContext(eye,Vec3.atCenterOf(p),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,w));
        return hit.getType()==HitResult.Type.BLOCK&&hit.getBlockPos().equals(p)&&(stair||hit.getDirection().getAxis().isHorizontal());
    }
    private boolean ready(ServerLevel l,BlockPos p){
        if(stairStand!=null&&(Math.abs(w.getY()-stairStand.getY())>.25
            ||w.position().distanceToSqr(Vec3.atBottomCenterOf(stairStand))>1.6))return false;
        return w.isOnGround()&&w.blockPosition().getY()>=p.getY()-2&&w.distanceToSqr(Vec3.atCenterOf(p))<=10.25
            &&sees(l,w.getEyePosition(),p,stairStand!=null);
    }
    private boolean hazard(BlockState b){
        return b.is(Blocks.MAGMA_BLOCK)||b.is(Blocks.CACTUS)||b.is(Blocks.FIRE)||b.is(Blocks.SOUL_FIRE)
            ||b.is(Blocks.CAMPFIRE)||b.is(Blocks.SOUL_CAMPFIRE)||b.is(Blocks.POWDER_SNOW)
            ||b.is(Blocks.SWEET_BERRY_BUSH)||b.is(Blocks.WITHER_ROSE);
    }
    private boolean floor(ServerLevel l,SettlementData.Village v,BlockPos feet){
        var p=feet.below();
        if(!bounded(l,v,p)||!l.getFluidState(p).isEmpty())return false;
        var b=l.getBlockState(p);
        return !hazard(b)&&!(b.getBlock() instanceof FallingBlock)&&b.isFaceSturdy(l,p,Direction.UP);
    }
    private boolean clearAir(ServerLevel l,SettlementData.Village v,BlockPos p){
        return bounded(l,v,p)&&l.getFluidState(p).isEmpty()&&!hazard(l.getBlockState(p))
            &&l.getBlockState(p).getCollisionShape(l,p).isEmpty();
    }
    private boolean standSafe(ServerLevel l,SettlementData.Village v,BlockPos feet){
        return floor(l,v,feet)&&clearAir(l,v,feet)&&clearAir(l,v,feet.above());
    }
    private Path quarryPath(ServerLevel l,SettlementData.Village v,BlockPos p){
        Set<BlockPos> stands=new HashSet<>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int y=-1;y<=1;y++){
            if(x*x+z*z>5||x==0&&z==0)continue;
            var q=p.offset(x,y,z);
            if(!area.contains(q.below())&&standSafe(l,v,q)
                &&sees(l,Vec3.atBottomCenterOf(q).add(0,w.getEyeHeight(),0),p,false))stands.add(q);
        }
        return stands.isEmpty()?null:w.getNavigation().createPath(stands,0);
    }
    private Path route(ServerLevel l,SettlementData.Village v){
        var path=stairStand==null?quarryPath(l,v,cell):w.getNavigation().createPath(stairStand,0);
        if(path==null||!path.canReach())return null;
        for(int i=0;i<path.getNodeCount();i++){
            var node=path.getNode(i);
            var p=new BlockPos(node.x,node.y,node.z);
            if(!bounded(l,v,p)||!l.getFluidState(p).isEmpty()||hazard(l.getBlockState(p))
                ||hazard(l.getBlockState(p.below())))return null;
        }
        return path;
    }

    private WorkZones.MineSpec selected;
    private int mineCursor;
    boolean start(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        var mines=WorkZones.mines(v);if(mines.isEmpty())return false;
        int from=Math.floorMod(mineCursor++,mines.size());
        String best="mine_wait";
        for(int i=0;i<mines.size();i++){
            w.workState("mine_wait");
            if(start(l,d,v,now,mines.get((i+from)%mines.size())))return true;
            if(mineStatusRank(w.status())>mineStatusRank(best))best=w.status();
        }
        w.workState(best);return false;
    }
    private static int mineStatusRank(String state){
        return switch(state){
            case "mine_wait" -> 0;
            case "mine_stair_complete","mine_volume_complete" -> 1;
            case "mine_busy" -> 2;
            default -> 3;
        };
    }
    private boolean start(ServerLevel l,SettlementData d,SettlementData.Village v,long now,WorkZones.MineSpec spec){
        if(spec.volume()&&spec.mode()!=MinePatterns.Mode.TUNNEL)return volume.start(l,d,v,now,spec);
        tunnel=spec.volume()?MinePatterns.of(spec.mode(),spec.area(),spec.depth(),spec.origin()):null;
        if(spec.volume()&&tunnel==null)return false;
        lighting.newTrip();selected=spec;
        area=spec.area();depth=spec.depth();origin=spec.origin();batch=0;blocked.values().removeIf(t->t<=now);reasons.keySet().retainAll(blocked.keySet());
        return depth>0&&tunnel==null?startStair(l,d,v,now):startQuarry(l,d,v,now);
    }
    private boolean startQuarry(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        var candidates=new ArrayList<BlockPos>();
        for(var p:BlockPos.betweenClosed(tunnel==null?area.low():area.low().below(),area.high())){
            if(blocked.containsKey(p)||d.mineClaims.containsKey(p.asLong())||tunnel!=null&&!tunnel.contains(p)||!eligible(l,d,v,p,tunnel!=null))continue;
            for(var side:Direction.Plane.HORIZONTAL){
                var face=p.relative(side);
                if(l.getBlockState(face).getCollisionShape(l,face).isEmpty()){candidates.add(p.immutable());break;}
            }
        }
        candidates.sort(Comparator.<BlockPos>comparingInt(p->-p.getY()).thenComparingDouble(p->p.distSqr(w.blockPosition())));
        for(var p:candidates.subList(0,Math.min(16,candidates.size()))){
            var path=ready(l,p)?null:quarryPath(l,v,p);
            if(!ready(l,p)&&(path==null||!path.canReach())){blocked.put(p,now+120);continue;}
            if(assign(l,d,p,null))return true;
        }
        w.workState("mine_wait");return false;
    }
    private boolean startStair(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        var plan=Stair.of(area,depth,origin);
        if(plan==null){w.workState("mine_small");return false;}
        if(!standSafe(l,v,plan.entry)){w.workState("mine_stair_access");return false;}
        for(int step=1;step<=depth;step++){
            var feet=plan.feet(step);
            if(!floor(l,v,feet)){w.workState("mine_stair_unsafe");return false;}
            // Work strictly from the entrance: clear the head first, then expose the lower tread.
            for(int y=Stair.CLEARANCE-1;y>=0;y--){
                var p=feet.above(y);
                if(clearAir(l,v,p))continue;
                if(d.mineClaims.containsKey(p.asLong())){w.workState("mine_busy");return false;}
                if(blocked.containsKey(p)){w.workState(reasons.getOrDefault(p,"mine_stair_unsafe"));return false;}
                if(!eligible(l,d,v,p,true)){w.workState("mine_stair_unsafe");return false;}
                var approach=plan.feet(step-1);
                if(!standSafe(l,v,approach)){w.workState("mine_stair_access");return false;}
                return assign(l,d,p,approach);
            }
        }
        w.workState("mine_stair_complete");return false;
    }
    private boolean assign(ServerLevel l,SettlementData d,BlockPos p,BlockPos previousTread){
        if(d.mineClaims.putIfAbsent(p.asLong(),w.getUUID())!=null)return false;
        cell=p;stairStand=previousTread;block=l.getBlockState(p);until=strike=0;
        w.stopPath();w.workState("mine_work");return true;
    }

    void tick(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        if(volume.active()){volume.tick(l,d,v,now);return;}
        boolean stair=stairStand!=null;
        if(!WorkZones.mineActive(v,selected)||!bounded(l,v,cell)||!w.getUUID().equals(d.mineClaims.get(cell.asLong()))
            ||!l.getBlockState(cell).equals(block)){clear(d);return;}
        if(!eligible(l,d,v,cell,stair||tunnel!=null)||stair&&!standSafe(l,v,stairStand)){retry(d,now,stair?"mine_stair_unsafe":"mine_wait");return;}
        if(strike==0&&tunnel!=null&&lighting.fetch(w,l,v,now)){until=0;return;}
        if(strike==0&&tools.pending(w,l,v,block,now,WorkPriorities.Kind.MINE)){fetching=true;return;}
        if(fetching){fetching=false;until=0;}
        if(!ready(l,cell)){
            if(until==0){
                var path=route(l,v);
                if(path==null||!w.getNavigation().moveTo(path,1)){retry(d,now,stair?"mine_stair_access":"mine_wait");return;}
                until=now+Worker.travelBudget(path,180);
            }else if(now>=until||w.getNavigation().isDone())retry(d,now,stair?"mine_stair_access":"mine_wait");
            return;
        }
        w.getNavigation().stop();w.getLookControl().setLookAt(cell.getX()+.5,cell.getY()+.55,cell.getZ()+.5);
        // Never take a floor from underneath someone.
        if(!l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(cell.above())).isEmpty()){
            retry(d,now,stair?"mine_stair_unsafe":"mine_wait");return;
        }
        var tool=w.workTool(block);
        if(strike==0){strike=now+w.workTicks(WorkPriorities.Kind.MINE,WorkTools.ticks(block,l,cell,tool));w.swing(InteractionHand.MAIN_HAND);return;}
        if(now<strike){if((strike-now)%12==0)w.swing(InteractionHand.MAIN_HAND);return;}
        if(!ForgeEventFactory.getMobGriefingEvent(l,w)||ForgeHooks.onBlockBreakEvent(l,GameType.SURVIVAL,FakePlayerFactory.getMinecraft(l),cell)==-1){
            retry(d,now,stair?"mine_stair_unsafe":"mine_wait");return;
        }
        var drops=WorkTools.drops(block,l,cell,null,w,tool);
        if(!w.canCarryAll(drops)){retry(d,now,"stock_full");return;}
        if(l.destroyBlock(cell,false,w)){w.earn(WorkPriorities.Kind.MINE);for(var s:drops)w.stash(s);w.wearTool(tool);if(tunnel!=null)lighting.place(w,l,cell,tunnel::contains);}
        clear(d);
        // Accumulate a few blocks before hauling, so one stair does not cause a stock trip per block.
        if(++batch<6&&(stair?startStair(l,d,v,now):startQuarry(l,d,v,now))){w.defer(now+4);return;}
        w.workState(w.hasHaul()?"carry":"waiting");w.defer(now+5);
    }
    private void retry(SettlementData d,long now,String reason){blocked.put(cell,now+160);reasons.put(cell,reason);clear(d);w.workState(reason);w.defer(now+10);}
}
