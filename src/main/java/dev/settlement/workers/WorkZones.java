package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Persistent 2D layers; the origin Y is a reference level, not a second selection axis. */
final class WorkZones {
    static final int CAP=64, PER_KIND=12, MAX_THRESHOLD=65536;
    enum Kind { WILD_FOREST, TREE_FARM, FIELD, MINE, PADDOCK, HUNT, FISH, FORAGE }
    record Area(int id,Kind kind,BlockPos low,BlockPos high,BlockPos origin,int option,long settings,int threshold){
        Area(int id,Kind kind,BlockPos low,BlockPos high,BlockPos origin,int option,long settings){
            this(id,kind,low,high,origin,option,settings,0);
        }
        Area withThreshold(int amount){return new Area(id,kind,low,high,origin,option,settings,amount);}
        boolean sameWork(Area other){
            return other!=null&&id==other.id&&kind==other.kind&&option==other.option&&settings==other.settings
                &&low.equals(other.low)&&high.equals(other.high)&&origin.equals(other.origin);
        }
        boolean containsXZ(BlockPos at){return at!=null&&at.getX()>=low.getX()&&at.getX()<=high.getX()&&at.getZ()>=low.getZ()&&at.getZ()<=high.getZ();}
        boolean overlaps(Area o){return low.getX()<=o.high.getX()&&high.getX()>=o.low.getX()&&low.getZ()<=o.high.getZ()&&high.getZ()>=o.low.getZ();}
        Fields.Plot field(){return Fields.of(low,high,Fields.CROPS[option]);}
        MineSpec mine(){return new MineSpec(new MineJob.Area(low,high),origin,option,MinePatterns.Mode.of((int)settings),true);}
        Husbandry.Paddock pen(){
            var p=Husbandry.Paddock.of(low,high);
            for(var k:Husbandry.Species.values())p=p.withKeep(k,(int)((settings>>>(5*k.ordinal()))&31L));
            return p;
        }
    }
    record MineSpec(MineJob.Area area,BlockPos origin,int depth,MinePatterns.Mode mode,boolean volume){}
    private final Map<Integer,Area> zones=new LinkedHashMap<>();
    private final Map<Integer,Set<Long>> plantings=new HashMap<>();
    private int serial;
    static Area shape(int id,Kind k,BlockPos a,BlockPos b,int option,long settings){
        if(k==null||a==null||b==null||id<1)return null;
        int cap=k==Kind.PADDOCK?16:k==Kind.WILD_FOREST?128:k==Kind.HUNT?64:32;
        long width=Math.abs((long)a.getX()-b.getX())+1,length=Math.abs((long)a.getZ()-b.getZ())+1;
        if(width>cap||length>cap)return null;
        var lo=new BlockPos(Math.min(a.getX(),b.getX()),a.getY(),Math.min(a.getZ(),b.getZ()));
        var hi=new BlockPos(Math.max(a.getX(),b.getX()),a.getY(),Math.max(a.getZ(),b.getZ()));
        if(k==Kind.MINE&&(lo.equals(hi)||option<1||option>MineJob.MAX_DEPTH||settings<0||settings>=MinePatterns.Mode.values().length))return null;
        if(k==Kind.FIELD&&(option<0||option>=Fields.CROPS.length||Fields.of(lo,hi,Fields.CROPS[option])==null))return null;
        if(k==Kind.TREE_FARM&&(option<0||option>=TreeFarmJob.Species.values().length))return null;
        if(k==Kind.FORAGE&&(option<0||option>2))return null;
        if(k==Kind.PADDOCK)for(var type:Husbandry.Species.values())if(((settings>>>(5*type.ordinal()))&31L)>24)return null;
        return new Area(id,k,lo,hi,a.immutable(),option,settings);
    }
    Area add(Kind k,BlockPos a,BlockPos b,int option,long settings){
        if(zones.size()>=CAP||positions(k).size()>=PER_KIND||serial>=Integer.MAX_VALUE)return null;
        var z=shape(serial+1,k,a,b,option,settings);if(z==null)return null;
        if(zones.values().stream().anyMatch(old->exclusive(old.kind,z.kind)&&old.overlaps(z)))return null;
        serial++;zones.put(z.id,z);return z;
    }
    static boolean exclusive(Kind a,Kind b){return a==b||a==Kind.WILD_FOREST&&b==Kind.TREE_FARM||b==Kind.WILD_FOREST&&a==Kind.TREE_FARM;}
    Area get(int id){return zones.get(id);}
    void clear(){zones.clear();plantings.clear();}
    boolean remove(int id){plantings.remove(id);return zones.remove(id)!=null;}
    List<Area> all(){return List.copyOf(zones.values());}
    List<Area> positions(Kind k){return zones.values().stream().filter(z->z.kind==k).toList();}
    boolean contains(Kind k,BlockPos p){return zones.values().stream().anyMatch(z->z.kind==k&&z.containsXZ(p));}
    boolean configure(int id,int option,long settings){
        var old=get(id);if(old==null)return false;
        // A newly selected species does not authorize removal of trees planted for another species.
        boolean speciesChange=old.kind==Kind.TREE_FARM&&old.option!=option;
        var next=new Area(id,old.kind,old.low,old.high,old.origin,option,settings,old.threshold);
        if(shape(id,old.kind,old.low,old.high,option,settings)==null)return false;
        if(speciesChange)plantings.remove(id);zones.put(id,next);return true;
    }
    static boolean supportsThreshold(Kind k){
        return k==Kind.FISH||k==Kind.FIELD||k==Kind.TREE_FARM||k==Kind.PADDOCK;
    }
    boolean setThreshold(int id,int amount){
        var old=get(id);if(old==null||!supportsThreshold(old.kind)||amount<0||amount>MAX_THRESHOLD)return false;
        zones.put(id,old.withThreshold(amount));return true;
    }
    private static Item cropProduct(Fields.Crop crop){
        return switch(crop){
            case WHEAT->Items.WHEAT;
            case CARROT->Items.CARROT;
            case POTATO->Items.POTATO;
            case BEET->Items.BEETROOT;
            case PUMPKIN->Items.PUMPKIN;
            case MELON->Items.MELON_SLICE;
            case CANE->Items.SUGAR_CANE;
            case CACTUS->Items.CACTUS;
        };
    }
    private static boolean product(ItemStack stack,Area area,Item exact){
        if(stack.isEmpty())return false;
        return switch(area.kind){
            case FISH->stack.is(Items.COD)||stack.is(Items.SALMON)||stack.is(Items.TROPICAL_FISH)||stack.is(Items.PUFFERFISH);
            case PADDOCK->stack.getItem() instanceof BlockItem b&&b.getBlock().defaultBlockState().is(BlockTags.WOOL);
            case FIELD,TREE_FARM->stack.is(exact);
            default->false;
        };
    }
    static boolean thresholdReached(ServerLevel l,SettlementData.Village v,Area area){
        if(area==null||!supportsThreshold(area.kind)||area.threshold<=0)return false;
        Item exact=area.kind==Kind.FIELD?cropProduct(Fields.CROPS[area.option])
            :area.kind==Kind.TREE_FARM?TreeFarmJob.Species.of(area.option).log.asItem():Items.AIR;
        int remaining=area.threshold;
        for(var pos:Stocks.available(l,v)){
            if(!Stocks.registered(l,v,pos))continue;
            var c=Stocks.at(l,v,pos);
            if(c==null)continue;
            for(int i=0;i<c.getContainerSize();i++){
                var stack=c.getItem(i);
                if(product(stack,area,exact)&&(remaining-=stack.getCount())<=0)return true;
            }
        }
        return false;
    }
    static boolean fieldSaturated(ServerLevel l,SettlementData.Village v,Fields.Plot plot){
        for(var area:v.workZones.positions(Kind.FIELD))if(area.threshold>0&&area.field().equals(plot))
            return thresholdReached(l,v,area);
        return false;
    }
    static boolean woolSaturated(ServerLevel l,SettlementData.Village v,Husbandry.Paddock pen){
        for(var area:v.workZones.positions(Kind.PADDOCK))if(area.threshold>0&&area.pen().equals(pen))
            return thresholdReached(l,v,area);
        return false;
    }
    boolean wasPlanted(int zone,BlockPos at){return plantings.getOrDefault(zone,Set.of()).contains(at.asLong());}
    void planted(int zone,BlockPos at){
        var z=get(zone);if(z==null||z.kind!=Kind.TREE_FARM||!z.containsXZ(at))return;
        var set=plantings.computeIfAbsent(zone,x->new HashSet<>());if(set.size()<1024)set.add(at.asLong());
    }
    void forgetPlant(int zone,BlockPos at){var set=plantings.get(zone);if(set!=null)set.remove(at.asLong());}
    static List<Fields.Plot> fields(SettlementData.Village v){
        var r=new ArrayList<Fields.Plot>();if(v.field!=null)r.add(v.field);
        for(var z:v.workZones.positions(Kind.FIELD))r.add(z.field());return r;
    }
    static List<Husbandry.Paddock> pens(SettlementData.Village v){
        var r=new ArrayList<Husbandry.Paddock>();if(v.paddock!=null)r.add(v.paddock);
        for(var z:v.workZones.positions(Kind.PADDOCK))r.add(z.pen());return r;
    }
    static List<MineSpec> mines(SettlementData.Village v){
        var r=new ArrayList<MineSpec>();
        if(v.mine!=null)r.add(new MineSpec(v.mine,v.mineOrigin,v.mineDepth,v.minePattern,v.mineVolume));
        for(var z:v.workZones.positions(Kind.MINE))r.add(z.mine());return r;
    }
    static boolean fieldActive(SettlementData.Village v,Fields.Plot p){return p!=null&&fields(v).contains(p);}
    static boolean penActive(SettlementData.Village v,Husbandry.Paddock p){return p!=null&&pens(v).contains(p);}
    static boolean mineActive(SettlementData.Village v,MineSpec p){return p!=null&&mines(v).contains(p);}
    CompoundTag save(){
        var n=new CompoundTag();n.putInt("Serial",serial);var list=new ListTag();
        for(var z:zones.values()){
            var x=new CompoundTag();x.putInt("Id",z.id);x.putString("Kind",z.kind.name());x.putLong("Low",z.low.asLong());x.putLong("High",z.high.asLong());
            x.putLong("Origin",z.origin.asLong());x.putInt("Option",z.option);x.putLong("Settings",z.settings);if(z.threshold>0)x.putInt("Threshold",z.threshold);
            if(plantings.containsKey(z.id))x.putLongArray("Plants",plantings.get(z.id).stream().mapToLong(Long::longValue).toArray());list.add(x);
        }
        n.put("Areas",list);return n;
    }
    void load(CompoundTag n,SettlementData.Village v){
        zones.clear();plantings.clear();serial=Math.max(0,n.getInt("Serial"));
        for(var t:n.getList("Areas",Tag.TAG_COMPOUND)){
            if(zones.size()>=CAP)break;
            var x=(CompoundTag)t;Kind k;
            try{k=Kind.valueOf(x.getString("Kind"));}catch(IllegalArgumentException ex){continue;}
            if(positions(k).size()>=PER_KIND)continue;
            var lo=BlockPos.of(x.getLong("Low"));var hi=BlockPos.of(x.getLong("High"));var origin=BlockPos.of(x.getLong("Origin"));
            var z=shape(x.getInt("Id"),k,lo,hi,x.getInt("Option"),x.getLong("Settings"));
            if(z==null||!z.containsXZ(origin)||origin.getY()!=lo.getY()||!v.contains(lo)||!v.contains(hi)||zones.containsKey(z.id))continue;
            z=new Area(z.id,k,z.low,z.high,origin,z.option,z.settings,supportsThreshold(k)?Math.max(0,Math.min(MAX_THRESHOLD,x.getInt("Threshold"))):0);zones.put(z.id,z);serial=Math.max(serial,z.id);
            if(k==Kind.TREE_FARM)for(long pos:x.getLongArray("Plants"))planted(z.id,BlockPos.of(pos));
        }
    }
    void move(BlockPos d){
        zones.replaceAll((id,z)->new Area(id,z.kind,z.low.offset(d),z.high.offset(d),z.origin.offset(d),z.option,z.settings,z.threshold));
        // Blocks have not physically moved with the bell, so the planting ledger cannot move.
        plantings.clear();
    }
}
