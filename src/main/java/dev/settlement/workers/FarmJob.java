package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.*;
import net.minecraftforge.event.ForgeEventFactory;

final class FarmJob {
    private enum Action { WATER, CLEAR, HARVEST, SOW }
    private record Bed(BlockPos soil,BlockPos target){}
    private final Worker worker;
    private Fields.Plot plot;
    private BlockPos soil,target,source;
    private Action action;
    private long finish;
    private final Map<BlockPos,Long> blocked=new HashMap<>();
    private ItemStack seedBatch=ItemStack.EMPTY;
    private boolean returnSeeds;
    private int seedQuota;
    boolean hasSeed(Item item){return !returnSeeds&&seedBatch.is(item)||worker.hasItem(item);}
    private void useSeed(Item item){if(!returnSeeds&&seedBatch.is(item))seedBatch.shrink(1);else worker.consume(item);}
    void checkSeedUse(SettlementData.Village v){
        if(!seedBatch.isEmpty()&&(WorkZones.fields(v).stream().noneMatch(f->seedBatch.is(f.crop().seed))||v.prioritiesFor(worker.getUUID()).get(WorkPriorities.Kind.FARM)==0))returnSeeds=true;
    }
    int carried(){return seedBatch.getCount();}
    void drainSeeds(){if(!seedBatch.isEmpty())returnSeeds=true;}
    boolean hasReturn(){return returnSeeds&&!seedBatch.isEmpty();}
    ItemStack returnCargo(){return seedBatch;}
    void unload(ServerLevel l,SettlementData.Village v,BlockPos at,Container c){if(hasReturn())PersonalStorage.deposit(l,v,worker,at,c,seedBatch);if(seedBatch.isEmpty())returnSeeds=false;}
    static boolean debugCreative(ServerLevel l,Worker w){return SettlementMod.debugEnabled(l,w.getOwner());}
    void save(CompoundTag n){if(!seedBatch.isEmpty())n.put("FarmSeedBatch",seedBatch.save(new CompoundTag()));n.putBoolean("ReturnFarmSeeds",returnSeeds);}
    void load(CompoundTag n){seedBatch=ItemStack.of(n.getCompound("FarmSeedBatch"));returnSeeds=n.getBoolean("ReturnFarmSeeds");}
    void drop(){if(!seedBatch.isEmpty())worker.spawnAtLocation(seedBatch);seedBatch=ItemStack.EMPTY;}
    FarmJob(Worker w){worker=w;}
    boolean active(){return soil!=null;}
    WorkPriorities.Kind discipline(){return action==Action.HARVEST?WorkPriorities.Kind.HARVEST:WorkPriorities.Kind.FARM;}
    boolean seekingSeeds(){return active()&&action==Action.SOW&&source!=null;}
    void clear(SettlementData d){harvested=0;clearCell(d);}
    private void clearCell(SettlementData d){
        if(soil!=null)d.fieldClaims.remove(soil.asLong(),worker.getUUID());
        soil=target=source=null;plot=null;finish=0;action=null;seedQuota=0;worker.stopPath();
    }

    private int harvested;
    private static final int CROP_BATCH=8;
    private boolean startWork(SettlementData d,Fields.Plot f,Bed bed,Action work,BlockPos depot,int demand){
        if(d.fieldClaims.putIfAbsent(bed.soil.asLong(),worker.getUUID())!=null)return false;
        soil=bed.soil;target=bed.target;source=depot;plot=f;action=work;seedQuota=demand;worker.stopPath();
        worker.workState(switch(work){
            case WATER -> "farm_water";
            case CLEAR -> "farm_clear";
            case HARVEST -> "farm_harvest";
            case SOW -> depot==null?"farm_sow":"farm_seed";
        });
        return true;
    }

    private static boolean weeds(BlockState state){
        return state.is(Blocks.GRASS)||state.is(Blocks.TALL_GRASS)||state.is(Blocks.FERN)||state.is(Blocks.LARGE_FERN);
    }
    private static boolean loaded(ServerLevel l,BlockPos p){
        return !l.isOutsideBuildHeight(p)&&l.hasChunkAt(p)&&l.getWorldBorder().isWithinBounds(p);
    }
    private static boolean canWork(SettlementData d,SettlementData.Village v,BlockPos p){
        if(d.buildClaims.containsKey(p.asLong())||d.mineClaims.containsKey(p.asLong())||d.demolitionClaims.containsKey(p.asLong())
            ||d.reserved.containsKey(p.asLong()))return false;
        return v.projects.values().stream().noneMatch(q->q.active&&q.cells.containsKey(p));
    }
    private boolean candidate(ServerLevel l,SettlementData d,SettlementData.Village v,Fields.Plot f,BlockPos p){
        return !blocked.containsKey(p)&&!d.fieldClaims.containsKey(p.asLong())&&loaded(l,p)&&loaded(l,p.above())
            &&Fields.ground(l,p,f.crop())&&canWork(d,v,p)&&canWork(d,v,p.above());
    }

    private boolean startClearing(ServerLevel l,SettlementData d,SettlementData.Village v,long now,Fields.Plot f){
        if(f==null)return false;
        blocked.values().removeIf(t->t<=now);
        BlockPos closest=null;double distance=Double.MAX_VALUE;
        for(var a:BlockPos.betweenClosed(f.low(),f.high())){
            if(!candidate(l,d,v,f,a))continue;
            var state=l.getBlockState(a.above());
            if(!weeds(state)||state.hasProperty(DoublePlantBlock.HALF)&&state.getValue(DoublePlantBlock.HALF)!=DoubleBlockHalf.LOWER)continue;
            if(state.hasProperty(DoublePlantBlock.HALF)&&(!loaded(l,a.above(2))||!canWork(d,v,a.above(2))))continue;
            double d2=a.distSqr(worker.blockPosition());
            if(d2<distance){closest=a.immutable();distance=d2;}
        }
        return closest!=null&&startWork(d,f,new Bed(closest,closest.above()),Action.CLEAR,null,0);
    }
    boolean startIrrigation(ServerLevel l,SettlementData d,SettlementData.Village v,long now){return startIrrigation(l,d,v,now,v.field);}
    private boolean startIrrigation(ServerLevel l,SettlementData d,SettlementData.Village v,long now,Fields.Plot f){
        if(f==null||!f.crop().tilled())return false;
        blocked.values().removeIf(t->t<=now);
        for(int x:Fields.irrigationAxis(f.low().getX(),f.high().getX()))
            for(int z:Fields.irrigationAxis(f.low().getZ(),f.high().getZ())){
                var p=new BlockPos(x,f.low().getY(),z);
                if(!candidate(l,d,v,f,p)||!Fields.safeSource(l,f,p)||!Fields.benefits(l,f,p)
                    ||f.crop().fruit!=null&&BlockPos.betweenClosedStream(f.low(),f.high()).count()<3)continue;
                if(startWork(d,f,new Bed(p,p),Action.WATER,null,0))return true;
            }
        return false;
    }
    boolean startPreparation(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        return startPreparation(l,d,v,now,v.field);
    }
    private boolean startPreparation(ServerLevel l,SettlementData d,SettlementData.Village v,long now,Fields.Plot f){
        return startClearing(l,d,v,now,f)||startIrrigation(l,d,v,now,f);
    }

    private int fieldCursor;
    boolean start(ServerLevel l,SettlementData d,SettlementData.Village v,long now,boolean harvesting){
        var plots=WorkZones.fields(v);if(plots.isEmpty())return false;
        int from=Math.floorMod(fieldCursor++,plots.size());
        for(int i=0;i<plots.size();i++){
            var f=plots.get((i+from)%plots.size());
            if(!harvesting&&WorkZones.fieldSaturated(l,v,f))continue;
            if(seedBatch.isEmpty()||seedBatch.is(f.crop().seed)||harvesting)
                if(start(l,d,v,now,harvesting,f))return true;
        }
        if(!harvesting&&!seedBatch.isEmpty())returnSeeds=true;
        return false;
    }
    private boolean start(ServerLevel l,SettlementData d,SettlementData.Village v,long now,boolean harvesting,Fields.Plot f){
        blocked.values().removeIf(t->t<=now);
        var plant=new ArrayList<Bed>();boolean dry=false,dark=false,layout=false;
        if(harvesting)return continueHarvest(l,d,v,now,f);
        for(var a:BlockPos.betweenClosed(f.low(),f.high())){
            if(!candidate(l,d,v,f,a))continue;
            var crop=l.getBlockState(a.above());
            if(!crop.isAir()||!l.getFluidState(a.above()).isEmpty())continue;
            if(f.crop().tilled()&&!lit(l,a.above())){dark=true;continue;}
            if(f.crop().tilled()&&!l.getBlockState(a).is(Blocks.FARMLAND)&&!Fields.water(l,a)){dry=true;continue;}
            if(!plantSpace(l,f,a)){layout=true;continue;}
            plant.add(new Bed(a.immutable(),a.above()));
        }
        var byDistance=Comparator.<Bed>comparingDouble(b->b.soil.distSqr(worker.blockPosition()));
        plant.sort(byDistance);
        if(startPreparation(l,d,v,now,f))return true;
        if(!plant.isEmpty()){
            BlockPos seedBox=null;boolean free=debugCreative(l,worker);
            if(!free&&!hasSeed(f.crop().seed))
                seedBox=Stocks.pickSupplies(l,v,worker.blockPosition(),f.crop().seed,plant.size(),blocked.keySet());
            if(free||seedBox!=null||hasSeed(f.crop().seed))
                for(var bed:plant)if(startWork(d,f,bed,Action.SOW,seedBox,plant.size()))return true;
        }
        worker.workState(!plant.isEmpty()?"farm_no_seed":dry?"farm_dry":dark?"farm_dark":layout?"farm_layout":"farm_wait");return false;
    }

    private static boolean stemBed(Fields.Plot f,BlockPos at){
        return ((at.getX()-f.low().getX()+at.getZ()-f.low().getZ())&1)==0;
    }
    private static boolean plantSpace(ServerLevel l,Fields.Plot f,BlockPos p){
        var crop=f.crop();
        if(crop.isColumn()){
            for(var side:Direction.Plane.HORIZONTAL)if(!loaded(l,p.relative(side)))return false;
            return crop.plant.defaultBlockState().canSurvive(l,p.above());
        }
        if(crop.fruit==null)return true;
        if(!stemBed(f,p))return false;
        // Reserve alternating beds for fruit, including strips only one block wide.
        for(var side:Direction.Plane.HORIZONTAL){
            var n=p.relative(side);
            if(!f.contains(n)||!loaded(l,n)||!loaded(l,n.above()))continue;
            var above=l.getBlockState(n.above());
            if(Fields.ground(l,n,crop)&&(above.isAir()||weeds(above)||above.is(crop.fruit)))return true;
        }
        return false;
    }

    private static BlockPos harvestAt(ServerLevel l,Fields.Plot f,BlockPos p,BlockState state){
        var crop=f.crop();var base=p.above();
        if(crop.block!=null)return state.is(crop.block)&&crop.block.isMaxAge(state)?base:null;
        if(crop.fruit!=null&&state.is(crop.fruit)){
            for(var side:Direction.Plane.HORIZONTAL){
                var root=p.relative(side);
                if(!f.contains(root)||!loaded(l,root.above()))continue;
                var stem=l.getBlockState(root.above());
                if(stem.is(crop.attached)&&stem.getValue(HorizontalDirectionalBlock.FACING)==side.getOpposite()
                    ||stem.is(crop.plant)&&stem.getValue(StemBlock.AGE)==7)return base;
            }
        }
        if(crop.isColumn()&&state.is(crop.plant)){
            var upper=base;
            // Cut the top segment first; never lose the base or bypass protection on higher, player-built stacks.
            for(int y=1;y<=3;y++){
                var above=base.above(y);
                if(!loaded(l,above))return null;
                if(!l.getBlockState(above).is(crop.plant))return upper.equals(base)?null:upper;
                upper=above;
            }
        }
        return null;
    }

    private static boolean lit(ServerLevel l,BlockPos p){return l.getRawBrightness(p,0)>=8||l.canSeeSky(p);}
    private void fail(SettlementData d,long now,String reason){
        if(soil!=null)blocked.put(soil,now+90);
        clear(d);worker.workState(reason);worker.defer(now+12);
    }
    void tick(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        if(!WorkZones.fieldActive(v,plot)||!loaded(l,soil)||!loaded(l,soil.above())||!loaded(l,target)
            ||!canWork(d,v,soil)||!canWork(d,v,soil.above())||!canWork(d,v,target)
            ||!worker.getUUID().equals(d.fieldClaims.get(soil.asLong()))){fail(d,now,"farm_wait");return;}
        var crop=plot.crop();var plant=soil.above();var state=l.getBlockState(plant);
        if(!Fields.ground(l,soil,crop)){fail(d,now,"farm_wait");return;}
        switch(action){
            case WATER -> {if(!Fields.safeSource(l,plot,soil)){fail(d,now,"farm_dry");return;}}
            case CLEAR -> {if(!weeds(state)){fail(d,now,"farm_wait");return;}}
            case HARVEST -> {if(!target.equals(harvestAt(l,plot,soil,state))){fail(d,now,"farm_wait");return;}}
            case SOW -> {
                if(!state.isAir()||!l.getFluidState(plant).isEmpty()||!plantSpace(l,plot,soil)){
                    fail(d,now,"farm_wait");return;
                }
            }
        }
        if(source!=null&&debugCreative(l,worker)){source=null;worker.stopPath();}
        if(source!=null){
            var c=Stocks.at(l,v,source);
            if(c==null||!Stocks.registered(l,v,source)||!Worker.contains(c,crop.seed)){fail(d,now,"farm_no_seed");return;}
            if(!reach(l,source,now,false)){if(worker.travelExpired(now)){blocked.put(source,now+120);fail(d,now,"blocked_stock");}return;}
            int sharing=1+l.getEntitiesOfClass(Worker.class,v.box().inflate(12,64,12),
                w->w!=worker&&worker.getOwner().equals(w.getOwner())&&w.seekingFarmSeeds()).size();
            int available=Blueprints.count(c,crop.seed);
            int demand=Math.min(available,seedQuota+sharing-1);
            int want=Math.min(worker.carryRoom(),Math.max(1,(demand+sharing-1)/sharing));
            if(want<=0){fail(d,now,"stock_full");return;}
            var stack=Blueprints.take(c,crop.seed,want);
            if(stack.isEmpty()){fail(d,now,"farm_no_seed");return;}
            seedBatch=stack;returnSeeds=false;source=null;worker.stopPath();worker.workState("farm_sow");return;
        }

        // Higher stalks may be two blocks above the worker's feet; the same line-of-sight
        // and navigation checks still apply to the actual block being cut.
        var approach=action==Action.WATER?soil.above():target;
        if(!reach(l,approach,now,true)){if(worker.travelExpired(now))fail(d,now,"farm_path");return;}
        if(finish==0){finish=now+worker.workTicks(discipline(),action==Action.HARVEST?14:20);worker.swing(InteractionHand.MAIN_HAND);return;}
        if(now<finish)return;
        if(!ForgeEventFactory.getMobGriefingEvent(l,worker)){fail(d,now,"farm_protected");return;}
        switch(action){
            case WATER -> {
                if(!Fields.benefits(l,plot,soil)){clear(d);return;}
                if(!mayBreak(l,soil)||!mayPlace(l,soil)){fail(d,now,"farm_protected");return;}
                if(!l.setBlockAndUpdate(soil,Blocks.WATER.defaultBlockState())){fail(d,now,"farm_dry");return;}
            }
            case CLEAR -> {
                if(state.hasProperty(DoublePlantBlock.HALF)){
                    var pair=state.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.LOWER?plant.above():plant.below();
                    if(!loaded(l,pair)||!canWork(d,v,pair)||l.getBlockState(pair).is(state.getBlock())&&!mayBreak(l,pair)){
                        fail(d,now,"farm_protected");return;
                    }
                }
                if(!mayBreak(l,plant)){fail(d,now,"farm_protected");return;}
                l.destroyBlock(plant,false,worker);
            }
            case HARVEST -> {
                if(!mayBreak(l,target)){fail(d,now,"farm_protected");return;}
                var harvest=l.getBlockState(target);
                var drops=Block.getDrops(harvest,l,target,l.getBlockEntity(target),worker,ItemStack.EMPTY);
                if(!worker.canCarryAll(drops)){fail(d,now,"stock_full");return;}
                if(l.destroyBlock(target,false,worker)){worker.earn(WorkPriorities.Kind.HARVEST);for(var stack:drops)worker.stash(stack);}
            }
            case SOW -> {
                boolean free=debugCreative(l,worker);
                if(!hasSeed(crop.seed)&&!free){fail(d,now,"farm_no_seed");return;}
                if(crop.tilled()&&!lit(l,plant)){fail(d,now,"farm_dark");return;}
                if(!mayPlace(l,plant)){fail(d,now,"farm_protected");return;}
                if(crop.tilled()&&!l.getBlockState(soil).is(Blocks.FARMLAND)){
                    if(!Fields.water(l,soil)){fail(d,now,"farm_dry");return;}
                    if(!mayBreak(l,soil)||!mayPlace(l,soil)){fail(d,now,"farm_protected");return;}
                    if(!l.setBlockAndUpdate(soil,Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7))){
                        fail(d,now,"farm_wait");return;
                    }
                }
                var newPlant=crop.plant.defaultBlockState();
                if(!newPlant.canSurvive(l,plant)){fail(d,now,"farm_layout");return;}
                if(l.setBlockAndUpdate(plant,newPlant)){if(!free)useSeed(crop.seed);worker.earn(WorkPriorities.Kind.FARM);}
            }
        }
        var completed=action;var completedPlot=plot;
        clearCell(d);
        if(completed==Action.HARVEST&&++harvested<CROP_BATCH&&continueHarvest(l,d,v,now,completedPlot))return;
        clear(d);worker.workState(worker.hasHaul()?"carry_crop":"waiting");worker.defer(now+5);
    }
    private boolean continueHarvest(ServerLevel l,SettlementData d,SettlementData.Village v,long now,Fields.Plot f){
        if(!WorkZones.fieldActive(v,f)||v.prioritiesFor(worker.getUUID()).get(WorkPriorities.Kind.HARVEST)==0
            ||WorkZones.fieldSaturated(l,v,f))return false;
        blocked.values().removeIf(t->t<=now);var ripe=new ArrayList<Bed>();
        for(var at:BlockPos.betweenClosed(f.low(),f.high())){
            if(!candidate(l,d,v,f,at))continue;
            var target=harvestAt(l,f,at,l.getBlockState(at.above()));
            if(target!=null&&canWork(d,v,target))ripe.add(new Bed(at.immutable(),target.immutable()));
        }
        ripe.sort(Comparator.comparingDouble(b->b.soil.distSqr(worker.blockPosition())));
        for(var bed:ripe)if(startWork(d,f,bed,Action.HARVEST,null,0))return true;
        return false;
    }
    private boolean mayBreak(ServerLevel l,BlockPos p){
        return ForgeHooks.onBlockBreakEvent(l,GameType.SURVIVAL,FakePlayerFactory.getMinecraft(l),p)!=-1;
    }
    private boolean mayPlace(ServerLevel l,BlockPos p){
        return !ForgeEventFactory.onBlockPlace(worker,BlockSnapshot.create(l.dimension(),l,p),Direction.UP);
    }
    private boolean reach(ServerLevel l,BlockPos p,long now,boolean field){
        if(!field&&Stocks.isChest(l,p))return worker.reach(l,p,now,false);
        if(worker.adjacent(p,field)){
            Vec3 center=Vec3.atCenterOf(p).add(0,field?-.22:0,0);
            var h=l.clip(new ClipContext(worker.getEyePosition(),center,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,worker));
            if(h.getType()!=HitResult.Type.BLOCK||h.getBlockPos().equals(p)||field&&h.getBlockPos().equals(p.below()))return worker.reach(l,p,now,field);
        }
        return worker.stationWalk(l,p,now,field);
    }
}
