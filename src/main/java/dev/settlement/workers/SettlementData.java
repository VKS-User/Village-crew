package dev.settlement.workers;
import net.minecraft.nbt.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import java.util.*;

final class SettlementData extends SavedData {
    static final int SIZE=128;
    final Map<UUID,Village> villages=new HashMap<>();
    final Map<Long,UUID> buildClaims=new HashMap<>();
    final Map<Long,UUID> reserved=new HashMap<>();
    final Map<Long,UUID> mineClaims=new HashMap<>();
    final Map<Long,UUID> demolitionClaims=new HashMap<>();
    final Map<UUID,UUID> animalClaims=new HashMap<>();
    final Map<Long,UUID> fieldClaims=new HashMap<>();
    static SettlementData get(ServerLevel level){
        return level.getDataStorage().computeIfAbsent(SettlementData::load,SettlementData::new,"settlementworkers");
    }
    Village get(UUID p){return villages.get(p);}
    void create(UUID p,BlockPos bell){villages.put(p,new Village(bell,SettlementOptions.chunks()));setDirty();}
    int countWorkers(UUID p){return villages.containsKey(p)?villages.get(p).workerNumbers.size():0;}
    void add(UUID p,UUID w){var v=get(p);v.workerNumbers.put(w,++v.serial);setDirty();}
    void remove(UUID p,UUID w){var v=get(p);if(v!=null&&v.workerNumbers.remove(w)!=null){v.individual.remove(w);v.personalSchedule.remove(w);v.personalChests.remove(w);v.invalidateWarehouses();setDirty();}}
    boolean bellIsTaken(BlockPos b,UUID p){return villages.entrySet().stream().anyMatch(e->!e.getKey().equals(p)&&e.getValue().bell.equals(b));}
    static BlockPos otherChest(net.minecraft.world.level.Level l,BlockPos p){
        if(!l.hasChunkAt(p))return p;
        var s=l.getBlockState(p);
        if(!(s.getBlock() instanceof ChestBlock)||s.getValue(ChestBlock.TYPE)==ChestType.SINGLE)return p;
        var other=p.relative(ChestBlock.getConnectedDirection(s));
        if(!l.hasChunkAt(other))return p;
        var paired=l.getBlockState(other);
        return paired.is(s.getBlock())&&paired.getValue(ChestBlock.TYPE)!=ChestType.SINGLE
            &&other.relative(ChestBlock.getConnectedDirection(paired)).equals(p)?other:p;
    }
    boolean relocate(UUID owner,BlockPos to){
        var v=get(owner);if(v==null||bellIsTaken(to,owner))return false;
        if(v.bell.equals(to))return true;
        if(v.raid.phase!=SettlementRaids.IDLE)return false;
        var edge=new Village(to,v.chunks);
        java.util.function.Predicate<BlockPos> out=p->p!=null&&!edge.contains(p);
        if(out.test(v.stock)||out.test(v.table)||out.test(v.low)||out.test(v.high)||v.extraStocks.stream().anyMatch(out)
            ||v.personalChests.values().stream().anyMatch(out)
            ||v.workZones.all().stream().anyMatch(z->out.test(z.low())||out.test(z.high()))
            ||v.field!=null&&(out.test(v.field.low())||out.test(v.field.high()))
            ||v.paddock!=null&&(out.test(v.paddock.low())||out.test(v.paddock.high()))
            ||v.mine!=null&&(out.test(v.mine.low())||out.test(v.mine.high()))
            ||v.warehouses.values().stream().anyMatch(z->out.test(z.low())||out.test(z.high()))
            ||v.crafts.values().stream().anyMatch(o->out.test(o.station))
            ||v.projects.values().stream().anyMatch(q->q.cells.keySet().stream().anyMatch(out))
            ||v.demolition!=null&&v.demolition.cells.keySet().stream().anyMatch(out))return false;
        v.bell=to.immutable();v.invalidateWarehouses();setDirty();return true;
    }
    boolean stockIsTaken(ServerLevel l,BlockPos b,UUID p){
        return villages.entrySet().stream().anyMatch(e->!e.getKey().equals(p)&&(Stocks.registered(l,e.getValue(),b)||PersonalStorage.privateAt(l,e.getValue(),b)));
    }
    boolean setForest(UUID p,BlockPos a,BlockPos b){
        int x0=Math.min(a.getX(),b.getX()), x1=Math.max(a.getX(),b.getX());
        int z0=Math.min(a.getZ(),b.getZ()), z1=Math.max(a.getZ(),b.getZ());
        for(var e:villages.entrySet()){
            var q=e.getValue();
            if(!e.getKey().equals(p)&&q.low!=null&&x1>=q.low.getX()&&x0<=q.high.getX()&&z1>=q.low.getZ()&&z0<=q.high.getZ())return false;
        }
        var v=get(p);v.low=new BlockPos(x0,Math.min(a.getY(),b.getY()),z0);v.high=new BlockPos(x1,Math.max(a.getY(),b.getY()),z1);setDirty(); return true;
    }
    boolean setField(UUID own,Fields.Plot f){
        var v=get(own);
        if(v==null||f!=null&&(!v.contains(f.low())||!v.contains(f.high())||
            villages.entrySet().stream().anyMatch(e->!e.getKey().equals(own)&&e.getValue().field!=null&&e.getValue().field.overlaps(f))))return false;
        v.field=f;setDirty();return true;
    }
    boolean setMine(UUID own,MineJob.Area mine){
        var v=get(own);
        if(v==null||mine!=null&&(!v.contains(mine.low())||!v.contains(mine.high())||
            villages.entrySet().stream().anyMatch(e->!e.getKey().equals(own)&&e.getValue().mine!=null&&e.getValue().mine.overlaps(mine))))return false;
        v.mine=mine;v.mineOrigin=null;v.mineVolume=false;setDirty();return true;
    }
    boolean setPaddock(UUID owner,Husbandry.Paddock area){
        var v=get(owner);
        if(v==null||area!=null&&(!v.contains(area.low())||!v.contains(area.high())
            ||villages.entrySet().stream().anyMatch(e->!e.getKey().equals(owner)&&e.getValue().paddock!=null&&e.getValue().paddock.overlaps(area))))return false;
        v.paddock=area;setDirty();return true;
    }
    @Override public CompoundTag save(CompoundTag out){
        var list=new ListTag();
        villages.forEach((p,v)->{var n=new CompoundTag();n.putUUID("Owner",p);n.putLong("Bell",v.bell.asLong());n.putInt("Chunks",v.chunks);n.putBoolean("BellPacked",v.bellPacked);
            if(v.stock!=null)n.putLong("Stock",v.stock.asLong());
            n.putLongArray("ExtraStocks",v.extraStocks.stream().mapToLong(BlockPos::asLong).toArray());
            if(v.low!=null){n.putLong("Low",v.low.asLong());n.putLong("High",v.high.asLong());}
            if(v.field!=null)n.put("Field",v.field.save());n.putIntArray("Priorities",v.priorities.snapshot());
            if(v.mine!=null){n.put("Mine",v.mine.save());if(v.mineOrigin!=null)n.putLong("MineOrigin",v.mineOrigin.asLong());}
            if(v.demolition!=null)n.put("Demolition",v.demolition.save());
            if(v.paddock!=null)n.put("Paddock",v.paddock.save());
            n.put("SettlementRaid",v.raid.save());
            n.put("WorkZones",v.workZones.save());n.put("PersonalSchedule",v.personalSchedule.save());n.putString("VillageName",v.name);n.putByteArray("Schedule",v.schedule.hours.clone());n.putBoolean("Routine",v.routine);n.putBoolean("TestMode",v.testMode);n.putBoolean("Wartime",v.wartime);n.putInt("MineDepth",v.mineDepth);n.putByte("MinePattern",(byte)v.minePattern.ordinal());n.putBoolean("MineVolume",v.mineVolume);
            n.putInt("Serial",v.serial);n.putInt("BuildSerial",v.buildSerial);
            if(v.table!=null)n.putLong("Table",v.table.asLong());
            n.putInt("CraftSerial",v.craftSerial);
            var cs=new ListTag();v.crafts.values().forEach(o->cs.add(o.save()));n.put("CraftOrders",cs);
            n.putInt("WarehouseSerial",v.warehouseSerial);
            var warehouseList=new ListTag();v.warehouses.values().forEach(z->warehouseList.add(z.save()));n.put("Warehouses",warehouseList);
            var ps=new ListTag();v.projects.values().forEach(q->ps.add(q.save()));n.put("Projects",ps);n.putIntArray("CompletedProjects",v.completedProjects.stream().mapToInt(Integer::intValue).toArray());
            var ws=new ListTag();v.workerNumbers.forEach((w,id)->{var t=new CompoundTag();t.putUUID("Worker",w);t.putInt("Number",id);if(v.personalChests.containsKey(w))t.putLong("PersonalChest",v.personalChests.get(w).asLong());if(v.individual.containsKey(w))t.putIntArray("Priorities",v.individual.get(w).snapshot());ws.add(t);});n.put("Workers",ws);list.add(n);});
        out.putInt("WorkPriorityFormat",2);out.put("Villages",list);return out;
    }
    static SettlementData load(CompoundTag tag){
        var data=new SettlementData();
        boolean legacyPriorities=tag.getInt("WorkPriorityFormat")<2;
        for(var entry:tag.getList("Villages",Tag.TAG_COMPOUND)){
            var n=(CompoundTag)entry;
            var v=new Village(BlockPos.of(n.getLong("Bell")),n.contains("Chunks")?n.getInt("Chunks"):8);
            v.bellPacked=n.getBoolean("BellPacked");
            if(n.contains("Stock"))v.stock=BlockPos.of(n.getLong("Stock"));
            for(long a:n.getLongArray("ExtraStocks"))if(v.extraStocks.size()<Stocks.CAP-1)v.extraStocks.add(BlockPos.of(a));
            v.warehouseSerial=Math.max(0,n.getInt("WarehouseSerial"));
            for(var raw:n.getList("Warehouses",Tag.TAG_COMPOUND)){
                if(v.warehouses.size()>=Warehouse.CAP)break;
                var w=Warehouse.Zone.load((CompoundTag)raw);
                if(w!=null&&v.contains(w.low())&&v.contains(w.high())&&!v.warehouses.containsKey(w.id())
                    &&v.warehouses.values().stream().noneMatch(w::overlaps)){
                    v.warehouses.put(w.id(),w);v.warehouseSerial=Math.max(v.warehouseSerial,w.id());
                }
            }
            if(n.contains("Low")&&n.contains("High")){v.low=BlockPos.of(n.getLong("Low"));v.high=BlockPos.of(n.getLong("High"));}
            if(n.contains("Table"))v.table=BlockPos.of(n.getLong("Table"));
            v.craftSerial=n.getInt("CraftSerial");
            for(var t:n.getList("CraftOrders",Tag.TAG_COMPOUND)){var o=Crafting.Order.read((CompoundTag)t);if(o!=null&&v.crafts.size()<Crafting.CAP)v.crafts.put(o.id,o);}
            if(n.contains("Field")){var f=Fields.Plot.load(n.getCompound("Field"));if(f!=null&&v.contains(f.low())&&v.contains(f.high()))v.field=f;}
            if(n.contains("Mine")){var m=MineJob.Area.load(n.getCompound("Mine"));if(m!=null&&v.contains(m.low())&&v.contains(m.high()))v.mine=m;}
            if(n.contains("Demolition",Tag.TAG_COMPOUND)) v.demolition=Demolition.Order.load(n.getCompound("Demolition"),v);
            if(n.contains("Paddock",Tag.TAG_COMPOUND)){
                var area=Husbandry.Paddock.load(n.getCompound("Paddock"));
                if(area!=null&&v.contains(area.low())&&v.contains(area.high()))v.paddock=area;
            }
            if(v.mine!=null&&n.contains("MineOrigin",Tag.TAG_LONG)){var p=BlockPos.of(n.getLong("MineOrigin"));if(v.mine.contains(p))v.mineOrigin=p;}
            v.raid=SettlementRaids.State.load(n.getCompound("SettlementRaid"));
            v.workZones.load(n.getCompound("WorkZones"),v);
            if(!n.contains("WorkZones")&&v.low!=null&&v.high!=null&&v.contains(v.low)&&v.contains(v.high)
                &&v.workZones.add(WorkZones.Kind.WILD_FOREST,v.low,v.high,0,0)!=null){v.low=null;v.high=null;}v.name=SettlementFactions.clean(n.getString("VillageName"));v.personalSchedule.load(n.getCompound("PersonalSchedule"));v.schedule.load(n.getByteArray("Schedule"));v.routine=n.getBoolean("Routine");v.testMode=n.getBoolean("TestMode");v.wartime=n.getBoolean("Wartime");v.mineDepth=Math.max(0,Math.min(24,n.getInt("MineDepth")));v.minePattern=MinePatterns.Mode.of(n.getByte("MinePattern"));v.mineVolume=v.mine!=null&&v.mineDepth>0&&n.getBoolean("MineVolume");
            v.priorities.load(n.getIntArray("Priorities"),legacyPriorities);
            v.serial=n.getInt("Serial");v.buildSerial=n.getInt("BuildSerial");
            for(int id:n.getIntArray("CompletedProjects"))if(id>0&&v.completedProjects.size()<12)v.completedProjects.add(id);
            for(var raw:n.getList("Projects",Tag.TAG_COMPOUND)){var q=Blueprints.Project.load((CompoundTag)raw);if(!q.cells.isEmpty()&&v.projects.size()<Blueprints.CAP)v.projects.put(q.id,q);}
            for(var item:n.getList("Workers",Tag.TAG_COMPOUND)){var w=(CompoundTag)item;var worker=w.getUUID("Worker");v.workerNumbers.put(worker,w.getInt("Number"));
                if(w.contains("PersonalChest",Tag.TAG_LONG)){var personal=BlockPos.of(w.getLong("PersonalChest"));if(v.contains(personal))v.personalChests.put(worker,personal);}
                if(w.contains("Priorities"))v.individual.computeIfAbsent(worker,x->new WorkPriorities()).load(w.getIntArray("Priorities"),legacyPriorities);}
            data.villages.put(n.getUUID("Owner"),v);
        }
        return data;
    }
    static final class Village {
        SettlementRaids.State raid=new SettlementRaids.State();
        MinePatterns.Mode minePattern=MinePatterns.Mode.VOLUME;
        MineJob.Area mine;BlockPos mineOrigin;boolean routine,testMode,wartime,mineVolume;int mineDepth;
        Demolition.Order demolition;
        Husbandry.Paddock paddock;
        String name="";
        final PerResidentSchedule personalSchedule=new PerResidentSchedule();
        final WorkZones workZones=new WorkZones();
        final Routine.Schedule schedule=new Routine.Schedule();
        Fields.Plot field;final WorkPriorities priorities=new WorkPriorities();
        BlockPos bell,stock,low,high,table;int serial,buildSerial,craftSerial;
        final LinkedHashSet<BlockPos> extraStocks=new LinkedHashSet<>();
        final LinkedHashMap<Integer,Warehouse.Zone> warehouses=new LinkedHashMap<>();
        int warehouseSerial;
        long warehouseCacheExpiry=Long.MIN_VALUE;
        List<BlockPos> warehouseCache=List.of();
        void invalidateWarehouses(){warehouseCacheExpiry=Long.MIN_VALUE;warehouseCache=List.of();}
        final LinkedHashMap<Integer,Crafting.Order> crafts=new LinkedHashMap<>();
        UUID crafter;
        final ArrayDeque<Integer> completedProjects=new ArrayDeque<>();
        final LinkedHashMap<Integer,Blueprints.Project> projects=new LinkedHashMap<>();
        final Map<Long,Long> buildBlocked=new HashMap<>();
        final Map<UUID,Integer> workerNumbers=new HashMap<>();
        final Map<UUID,BlockPos> personalChests=new HashMap<>();
        final Map<UUID,WorkPriorities> individual=new HashMap<>();
        WorkPriorities prioritiesFor(UUID worker){return individual.getOrDefault(worker,priorities);}
        void priority(UUID worker,int job,int level){
            individual.computeIfAbsent(worker,k->{var copy=new WorkPriorities();copy.load(priorities.snapshot());return copy;}).set(job,level);
        }
        final int chunks;
        boolean bellPacked;
        Village(BlockPos b){this(b,8);}
        Village(BlockPos b,int chunks){bell=b;this.chunks=Math.max(3,Math.min(8,chunks));}
        int size(){return chunks*16;}
        int minX(){return ((bell.getX()>>4)-chunks/2)<<4;}
        int minZ(){return ((bell.getZ()>>4)-chunks/2)<<4;}
        boolean contains(BlockPos p){return p.getX()>=minX()&&p.getX()<minX()+size()&&p.getZ()>=minZ()&&p.getZ()<minZ()+size();}
        boolean forest(BlockPos p){return low!=null&&p.getX()>=low.getX()&&p.getX()<=high.getX()&&p.getZ()>=low.getZ()&&p.getZ()<=high.getZ();}
        AABB box(){return new AABB(minX(),bell.getY()-1,minZ(),minX()+size(),bell.getY()+3,minZ()+size());}
    }
}
