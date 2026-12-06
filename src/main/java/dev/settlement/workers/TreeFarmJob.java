package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.ForgeEventFactory;

final class TreeFarmJob {
    enum Species {
        OAK(Blocks.OAK_SAPLING,Blocks.OAK_LOG,Blocks.OAK_LEAVES,1),
        SPRUCE(Blocks.SPRUCE_SAPLING,Blocks.SPRUCE_LOG,Blocks.SPRUCE_LEAVES,1),
        BIRCH(Blocks.BIRCH_SAPLING,Blocks.BIRCH_LOG,Blocks.BIRCH_LEAVES,1),
        JUNGLE(Blocks.JUNGLE_SAPLING,Blocks.JUNGLE_LOG,Blocks.JUNGLE_LEAVES,1),
        ACACIA(Blocks.ACACIA_SAPLING,Blocks.ACACIA_LOG,Blocks.ACACIA_LEAVES,1),
        DARK_OAK(Blocks.DARK_OAK_SAPLING,Blocks.DARK_OAK_LOG,Blocks.DARK_OAK_LEAVES,2);
        final Block seed,log,leaf;
        final int width;
        Species(Block seed,Block log,Block leaf,int width){this.seed=seed;this.log=log;this.leaf=leaf;this.width=width;}
        Item sapling(){return seed.asItem();}
        int footprint(){return width;}
        int stride(){return width+1;}
        int needed(){return width*width;}
        static Species of(int i){return i>=0&&i<values().length?values()[i]:null;}
    }
    private static final WorkPriorities.Kind DISCIPLINE=WorkPriorities.Kind.FOREST;
    private static final int MAX_LOGS=96;
    private final Worker w;
    private final EnumMap<Species,ItemStack> carried=new EnumMap<>(Species.class);
    private final Map<Integer,Long> queryAt=new HashMap<>();
    private final Map<BlockPos,Long> blocked=new HashMap<>(),rejectedStores=new HashMap<>();
    private final Set<Long> claims=new HashSet<>();
    private final ArrayDeque<BlockPos> logs=new ArrayDeque<>();
    private final WorkTools.Fetch tools=new WorkTools.Fetch();
    private WorkZones.Area zone;
    private Species species;
    private BlockPos anchor,store;
    private long strike;
    private boolean harvest;
    TreeFarmJob(Worker worker){w=worker;}
    boolean active(){return anchor!=null;}
    List<ItemStack> carried(){return carried.values().stream().filter(stack->!stack.isEmpty()).map(ItemStack::copy).toList();}
    /** Existing stacks, not copies: the normal stock-deposit path subtracts what was accepted. */
    List<ItemStack> refunds(SettlementData.Village v){
        var needed=EnumSet.noneOf(Species.class);
        if(v!=null)for(var area:v.workZones.positions(WorkZones.Kind.TREE_FARM)){
            var k=Species.of(area.option());if(k!=null)needed.add(k);
        }
        var result=new ArrayList<ItemStack>();
        for(var e:carried.entrySet())if(!needed.contains(e.getKey())&&!e.getValue().isEmpty())result.add(e.getValue());
        return result;
    }
    void save(CompoundTag n){
        var list=new ListTag();
        for(var s:carried.values())if(!s.isEmpty())list.add(s.save(new CompoundTag()));
        n.put("TreeFarmSaplings",list);
    }
    void load(CompoundTag n){
        carried.clear();
        for(var row:n.getList("TreeFarmSaplings",Tag.TAG_COMPOUND)){
            var stack=ItemStack.of((CompoundTag)row);
            for(var k:Species.values())if(stack.is(k.sapling())&&!carried.containsKey(k)){
                carried.put(k,stack);
            }
        }
    }
    void drop(){for(var s:carried.values())if(!s.isEmpty())w.spawnAtLocation(s);carried.clear();}
    void clear(SettlementData d){
        if(!active())return;
        for(var key:claims)d.reserved.remove(key,w.getUUID());
        claims.clear();logs.clear();tools.reset();
        anchor=store=null;zone=null;species=null;strike=0;harvest=false;w.stopPath();
    }
    private static List<BlockPos> feet(BlockPos a,Species k){
        var area=new ArrayList<BlockPos>(k.needed());
        for(int x=0;x<k.width;x++)for(int z=0;z<k.width;z++)area.add(a.offset(x,0,z));
        return area;
    }
    private static boolean accessible(ServerLevel l,SettlementData.Village v,WorkZones.Area z,BlockPos p){
        if(!v.contains(p)||!z.containsXZ(p)||!l.hasChunkAt(p)||l.isOutsideBuildHeight(p)||!l.getWorldBorder().isWithinBounds(p))return false;
        // A zone the owner drew stays usable even if an unrelated bell is nearby.
        for(var other:SettlementData.get(l).villages.values())
            if(other!=v&&!other.bellPacked&&(other.forest(p)
                ||other.workZones.contains(WorkZones.Kind.TREE_FARM,p)||other.workZones.contains(WorkZones.Kind.WILD_FOREST,p)
                ||other.projects.values().stream().anyMatch(project->project.cells.containsKey(p))))return false;
        return true;
    }
    private static boolean free(SettlementData d,BlockPos p,UUID self){
        long key=p.asLong();var claimant=d.reserved.get(key);
        return (claimant==null||claimant.equals(self))&&!d.buildClaims.containsKey(key)
            &&!d.mineClaims.containsKey(key)&&!d.fieldClaims.containsKey(key)&&!d.demolitionClaims.containsKey(key);
    }
    private static boolean canPlant(ServerLevel l,SettlementData d,SettlementData.Village v,WorkZones.Area z,BlockPos a,Species k,UUID self){
        return plantingIssue(l,d,v,z,a,k,self).isEmpty();
    }
    static String plantingIssue(ServerLevel l,SettlementData d,SettlementData.Village v,WorkZones.Area z,BlockPos a,Species k,UUID self){
        var seed=k.seed.defaultBlockState();
        for(var p:feet(a,k)){
            if(!accessible(l,v,z,p))return "outside";
            if(!free(d,p,self))return "claimed";
            if(!l.getBlockState(p).isAir()||!l.getFluidState(p).isEmpty())return "occupied";
            if(!seed.canSurvive(l,p))return "soil";
            // Players may plant saplings out of direct light; vanilla controls growth.
            if(!l.hasChunkAt(p.above())||!l.getBlockState(p.above()).getCollisionShape(l,p.above()).isEmpty())return "overhead";
        }
        return "";
    }
    private static boolean vertical(BlockState s,Species k){
        return s.is(k.log)&&s.getValue(RotatedPillarBlock.AXIS)==Direction.Axis.Y;
    }
    private static boolean fromOtherTrunk(ServerLevel l,BlockPos a,Species k,BlockPos p){
        int dx=p.getX()-a.getX(),dz=p.getZ()-a.getZ();
        if(dx>=0&&dx<k.width&&dz>=0&&dz<k.width)return false;
        var q=p;
        for(int y=0;y<24&&q.getY()>=a.getY()-2;y++,q=q.below()){
            if(!l.hasChunkAt(q)||!vertical(l.getBlockState(q),k))break;
            var below=q.below();
            if(l.getBlockState(below).isFaceSturdy(l,below,Direction.UP)&&!l.getBlockState(below).is(k.log))return true;
        }
        return false;
    }
    private static List<BlockPos> grown(ServerLevel l,SettlementData d,SettlementData.Village v,WorkZones.Area z,BlockPos origin,Species k,UUID self){
        var trunk=new LinkedHashSet<BlockPos>();
        boolean crown=false;
        for(var base:feet(origin,k)){
            int height=0;
            for(;height<24;height++){
                var p=base.above(height);
                if(!accessible(l,v,z,p))return List.of();
                if(!vertical(l.getBlockState(p),k))break;
                if(!free(d,p,self)||trunk.size()>=MAX_LOGS)return List.of();
                trunk.add(p);
            }
            if(height<2||height>=24)return List.of();
            for(var leaf:BlockPos.betweenClosed(base.offset(-2,height-3,-2),base.offset(2,height+1,2))){
                if(!l.hasChunkAt(leaf)||l.isOutsideBuildHeight(leaf))continue;
                var s=l.getBlockState(leaf);
                if(s.is(k.leaf)&&!s.getValue(LeavesBlock.PERSISTENT)){crown=true;break;}
            }
        }
        if(!crown)return List.of();
        // Keep ambiguous touching wood out of this job. A bounded detached branch near
        // the upper trunk is eligible, but a neighbor rooted in soil is never included.
        var out=new LinkedHashSet<>(trunk);
        var scan=new ArrayDeque<>(trunk);
        while(!scan.isEmpty()&&out.size()<MAX_LOGS){
            var p=scan.removeFirst();
            if(p.getY()<origin.getY()+2)continue;
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)for(int dy=-1;dy<=1;dy++){
                if(dx==0&&dz==0&&dy==0)continue;
                var q=p.offset(dx,dy,dz);
                if(out.contains(q)||q.getY()<origin.getY()+2||q.getY()>origin.getY()+23
                    ||q.getX()<origin.getX()-1||q.getX()>origin.getX()+k.width
                    ||q.getZ()<origin.getZ()-1||q.getZ()>origin.getZ()+k.width
                    ||!accessible(l,v,z,q)||!free(d,q,self)||!l.getBlockState(q).is(k.log)
                    ||fromOtherTrunk(l,origin,k,q))continue;
                out.add(q);scan.add(q);
            }
        }
        return out.stream().sorted(Comparator.<BlockPos>comparingInt(BlockPos::getY).reversed().thenComparingLong(BlockPos::asLong)).toList();
    }
    private record Candidate(BlockPos at,List<BlockPos> wood){}
    boolean start(ServerLevel l,SettlementData d,SettlementData.Village v,WorkZones.Area area,long now){
        if(active()||area==null||now<queryAt.getOrDefault(area.id(),0L))return false;
        area=v.workZones.get(area.id());
        if(area==null||area.kind()!=WorkZones.Kind.TREE_FARM)return false;
        var k=Species.of(area.option());if(k==null)return false;
        queryAt.values().removeIf(until->until<=now);
        queryAt.put(area.id(),now+45);
        if(WorkZones.thresholdReached(l,v,area)){queryAt.put(area.id(),now+80);return false;}
        blocked.values().removeIf(until->until<=now);
        if(!ForgeEventFactory.getMobGriefingEvent(l,w))return false;
        var choices=new ArrayList<Candidate>();var self=w.getUUID();
        int ymin=Math.max(l.getMinBuildHeight()+1,area.low().getY()-3);
        int ymax=Math.min(area.low().getY()+6,l.getMaxBuildHeight()-2);
        for(int x=area.low().getX();x+k.width-1<=area.high().getX();x+=k.stride())
            for(int z=area.low().getZ();z+k.width-1<=area.high().getZ();z+=k.stride()){
                if(!l.hasChunk(x>>4,z>>4))continue;
                BlockPos empty=null;boolean occupied=false;
                for(int y=ymax;y>=ymin;y--){
                    var a=new BlockPos(x,y,z);
                    if(blocked.containsKey(a))continue;
                    if(v.workZones.wasPlanted(area.id(),a)){
                        var state=l.getBlockState(a);
                        if(state.is(k.seed)||vertical(state,k)){
                            occupied=true;
                            if(vertical(state,k)){
                                var wood=grown(l,d,v,area,a,k,self);
                                if(!wood.isEmpty())choices.add(new Candidate(a,wood));
                            }
                            break;
                        }
                        v.workZones.forgetPlant(area.id(),a);d.setDirty();
                    }
                    if(empty==null&&canPlant(l,d,v,area,a,k,self))empty=a;
                }
                if(!occupied&&empty!=null)choices.add(new Candidate(empty,List.of()));
            }
        choices.sort(Comparator.<Candidate>comparingInt(c->c.wood.isEmpty()?1:0).thenComparingDouble(c->c.at.distSqr(w.blockPosition())));
        rejectedStores.values().removeIf(until->until<=now);
        BlockPos seedBox=null;boolean checkedStock=false;
        for(var c:choices.subList(0,Math.min(16,choices.size()))){
            boolean cutting=!c.wood.isEmpty();
            if(!cutting&&num(k)<k.needed()){
                if(w.carryRoom()<k.needed()-num(k))continue;
                if(!checkedStock){
                    checkedStock=true;int count=k.needed()-num(k);
                    seedBox=Stocks.pick(l,v,w.blockPosition(),box->Blueprints.count(box,k.sapling())>=count,rejectedStores.keySet());
                }
                if(seedBox==null)continue;
            }
            if(!near(l,c.at)&&w.pathTo(l,c.at,true)==null){blocked.put(c.at,now+160);continue;}
            zone=area;species=k;anchor=c.at;harvest=cutting;
            for(var p:feet(anchor,k))claim(d,p);
            if(cutting){logs.addAll(c.wood);for(var p:c.wood)claim(d,p);}
            store=!cutting&&num(k)<k.needed()?seedBox:null;
            w.stopPath();w.workState(cutting?"treefarm_harvest":store==null?"treefarm_plant":"treefarm_seeds");
            return true;
        }
        boolean noSeeds=checkedStock&&seedBox==null;
        if(noSeeds)queryAt.put(area.id(),now+140);
        w.workState(choices.isEmpty()?"treefarm_idle":noSeeds?"treefarm_no_seeds":"treefarm_access");
        return false;
    }
    private boolean near(ServerLevel l,BlockPos a){return w.adjacent(a,true)&&WorkNavigation.visible(l,w,w.getEyePosition(),a,true);}
    private void claim(SettlementData d,BlockPos p){d.reserved.put(p.asLong(),w.getUUID());claims.add(p.asLong());}
    private int num(Species k){var item=carried.get(k);return item==null?0:item.getCount();}
    private boolean current(SettlementData.Village v){
        return zone!=null&&zone.sameWork(v.workZones.get(zone.id()));
    }
    private boolean take(Container c){
        int missing=species.needed()-num(species);
        if(missing<0||w.carryRoom()<missing||Blueprints.count(c,species.sapling())<missing)return false;
        for(int i=0;i<c.getContainerSize()&&missing>0;i++)if(c.getItem(i).is(species.sapling())){
            var s=c.removeItem(i,missing);missing-=s.getCount();
            if(!s.isEmpty()){var prev=carried.get(species);if(prev==null||prev.isEmpty())carried.put(species,s);else prev.grow(s.getCount());}
        }
        c.setChanged();return missing==0;
    }
    void tick(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        if(!active())return;
        if(!current(v)||!accessible(l,v,zone,anchor)){clear(d);return;}
        if(store!=null){
            var c=Stocks.at(l,v,store);
            if(c==null||!Stocks.registered(l,v,store)||Blueprints.count(c,species.sapling())<species.needed()-num(species)){
                rejectedStores.put(store,now+180);queryAt.put(zone.id(),now+100);fail(d,now);return;
            }
            if(!w.reach(l,store,now,false)){if(w.travelExpired(now)){rejectedStores.put(store,now+200);fail(d,now);}return;}
            if(!take(c)){fail(d,now);return;}
            store=null;w.stopPath();w.workState("treefarm_plant");return;
        }
        if(harvest&&logs.isEmpty()){finish(d,now);return;}
        var p=harvest?logs.peekFirst():anchor;
        if(!accessible(l,v,zone,p)||!free(d,p,w.getUUID())){fail(d,now);return;}
        var state=l.getBlockState(p);
        if(harvest&&!state.is(species.log)){
            logs.removeFirst();strike=0;return;
        }
        if(harvest&&strike==0&&tools.pending(w,l,v,state,now,DISCIPLINE))return;
        if(!w.reach(l,anchor,now,true)){if(w.travelExpired(now))fail(d,now);return;}
        if(!harvest){plant(l,d,v,now);return;}
        var tool=w.workTool(state);
        if(strike==0){strike=now+w.workTicks(DISCIPLINE,WorkTools.ticks(state,l,p,tool));w.swing(InteractionHand.MAIN_HAND);return;}
        if(now<strike){if((strike-now)%14==0)w.swing(InteractionHand.MAIN_HAND);return;}
        if(!ForgeEventFactory.getMobGriefingEvent(l,w)||ForgeHooks.onBlockBreakEvent(l,GameType.SURVIVAL,FakePlayerFactory.getMinecraft(l),p)==-1){
            fail(d,now);return;
        }
        if(l.getBlockState(p).equals(state)){
            var drops=WorkTools.drops(state,l,p,l.getBlockEntity(p),w,tool);
            if(!w.canCarryAll(drops)){finish(d,now);return;}
            if(l.destroyBlock(p,false,w)){w.wearTool(tool);for(var stack:drops)w.stash(stack);w.earn(DISCIPLINE);}
        }
        logs.removeFirst();strike=0;
    }
    private void plant(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        if(num(species)<species.needed()||!canPlant(l,d,v,zone,anchor,species,w.getUUID())
            ||!ForgeEventFactory.getMobGriefingEvent(l,w)){fail(d,now);return;}
        var points=feet(anchor,species);var seed=species.seed.defaultBlockState();
        for(var p:points)if(ForgeEventFactory.onBlockPlace(w,BlockSnapshot.create(l.dimension(),l,p),Direction.UP)){fail(d,now);return;}
        if(!canPlant(l,d,v,zone,anchor,species,w.getUUID())){fail(d,now);return;}
        var done=new ArrayList<BlockPos>();
        for(var p:points){
            if(!l.setBlockAndUpdate(p,seed)){
                for(var placed:done)if(l.getBlockState(placed).equals(seed))l.removeBlock(placed,false);
                fail(d,now);return;
            }
            done.add(p);
        }
        carried.get(species).shrink(species.needed());v.workZones.planted(zone.id(),anchor);d.setDirty();
        w.swing(InteractionHand.MAIN_HAND);w.earn(DISCIPLINE);finish(d,now);
    }
    private void finish(SettlementData d,long now){clear(d);w.workState("waiting");w.defer(now+6);}
    private void fail(SettlementData d,long now){blocked.put(anchor,now+140);clear(d);w.workState("waiting");w.defer(now+12);}
}
