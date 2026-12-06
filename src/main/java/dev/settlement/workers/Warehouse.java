package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.*;
import net.minecraftforge.registries.ForgeRegistries;

/** A warehouse controls where workers deposit cargo. A player can still use each vanilla storage container. */
final class Warehouse {
    static final int CAP=8, MAX_WIDTH=16, MAX_HEIGHT=8, MAX_ITEM_RULES=64;
    static final int INHERIT=0, ALLOW=1, DENY=2, LOW=1, NORMAL=3, HIGH=5;
    enum Category { BUILDING, FOOD, FARMING, MINING, EQUIPMENT, MISC }
    static final Category[] CATEGORIES=Category.values();
    private static final Set<Item> FARMING=Set.of(Items.WHEAT_SEEDS,Items.BEETROOT_SEEDS,Items.PUMPKIN_SEEDS,Items.MELON_SEEDS,
        Items.CARROT,Items.POTATO,Items.POISONOUS_POTATO,Items.BEETROOT,Items.WHEAT,Items.NETHER_WART,Items.SUGAR_CANE,
        Items.BAMBOO,Items.COCOA_BEANS);
    private static final Set<Item> MINING=Set.of(Items.COAL,Items.CHARCOAL,Items.IRON_INGOT,Items.GOLD_INGOT,Items.COPPER_INGOT,
        Items.NETHERITE_INGOT,Items.NETHERITE_SCRAP,Items.RAW_IRON,Items.RAW_GOLD,Items.RAW_COPPER,Items.LAPIS_LAZULI,
        Items.REDSTONE,Items.DIAMOND,Items.EMERALD,Items.QUARTZ,Items.AMETHYST_SHARD,Items.STONE,Items.COBBLESTONE,
        Items.DEEPSLATE,Items.COBBLED_DEEPSLATE,Items.GRANITE,Items.ANDESITE,Items.DIORITE,Items.TUFF,Items.CALCITE);
    private static final net.minecraft.tags.TagKey<Item> ORES=net.minecraft.tags.ItemTags.create(new ResourceLocation("forge","ores"));

    static Category category(ItemStack stack){
        var it=stack.getItem();
        if(FARMING.contains(it)||Worker.isSapling(it))return Category.FARMING;
        if(stack.isEdible())return Category.FOOD;
        if(MINING.contains(it)||stack.is(ORES))return Category.MINING;
        if(it instanceof ArmorItem||it instanceof TieredItem||it instanceof ProjectileWeaponItem||it instanceof ShieldItem
            ||it instanceof TridentItem||it instanceof ShearsItem||it instanceof FishingRodItem||it==Items.ELYTRA)return Category.EQUIPMENT;
        if(it instanceof BlockItem)return Category.BUILDING;
        return Category.MISC;
    }

    static final class Zone {
        private final int id;
        private final BlockPos low,high;
        private int priority=NORMAL;
        private boolean defaultAllowed=true;
        private final Map<Integer,Integer> categories=new LinkedHashMap<>();
        private final Map<Item,Integer> items=new LinkedHashMap<>();
        private Zone(int id,BlockPos low,BlockPos high){this.id=id;this.low=low.immutable();this.high=high.immutable();}
        int id(){return id;}
        BlockPos low(){return low;}
        BlockPos high(){return high;}
        int priority(){return priority;}
        boolean defaultAllowed(){return defaultAllowed;}
        Map<Integer,Integer> categories(){return Collections.unmodifiableMap(categories);}
        Map<Item,Integer> items(){return Collections.unmodifiableMap(items);}
        boolean contains(BlockPos p){
            return p.getX()>=low.getX()&&p.getX()<=high.getX()&&p.getY()>=low.getY()&&p.getY()<=high.getY()
                &&p.getZ()>=low.getZ()&&p.getZ()<=high.getZ();
        }
        boolean overlaps(Zone z){
            return low.getX()<=z.high.getX()&&high.getX()>=z.low.getX()
                &&low.getY()<=z.high.getY()&&high.getY()>=z.low.getY()
                &&low.getZ()<=z.high.getZ()&&high.getZ()>=z.low.getZ();
        }
        boolean permits(ItemStack item){
            if(item.isEmpty())return false;
            Integer override=items.get(item.getItem());
            if(override!=null)return override==ALLOW;
            var categoryRule=categories.get(category(item).ordinal());
            return categoryRule==null?defaultAllowed:categoryRule==ALLOW;
        }
        CompoundTag save(){
            var n=new CompoundTag();n.putInt("Id",id);
            n.putLong("Low",low.asLong());n.putLong("High",high.asLong());
            n.putInt("Priority",priority);n.putBoolean("DefaultAllowed",defaultAllowed);
            var cat=new CompoundTag();categories.forEach((k,v)->cat.putInt(Integer.toString(k),v));
            var specific=new ListTag();
            items.forEach((it,r)->{var entry=new CompoundTag();entry.putString("Item",ForgeRegistries.ITEMS.getKey(it).toString());entry.putInt("Rule",r);specific.add(entry);});
            n.put("Categories",cat);n.put("Items",specific);return n;
        }
        static Zone load(CompoundTag n){
            if(!n.contains("Low",Tag.TAG_LONG)||!n.contains("High",Tag.TAG_LONG))return null;
            var z=of(n.getInt("Id"),BlockPos.of(n.getLong("Low")),BlockPos.of(n.getLong("High")));
            if(z==null)return null;
            if(n.contains("Priority"))z.priority=Math.max(LOW,Math.min(HIGH,n.getInt("Priority")));
            if(n.contains("DefaultAllowed"))z.defaultAllowed=n.getBoolean("DefaultAllowed");
            var cat=n.getCompound("Categories");
            for(int i=0;i<CATEGORIES.length;i++){int rule=cat.getInt(Integer.toString(i));if(rule==ALLOW||rule==DENY)z.categories.put(i,rule);}
            for(var entry:n.getList("Items",Tag.TAG_COMPOUND)){
                if(z.items.size()>=MAX_ITEM_RULES)break;
                var e=(CompoundTag)entry;var key=ResourceLocation.tryParse(e.getString("Item"));
                var item=key==null?null:ForgeRegistries.ITEMS.getValue(key);
                int rule=e.getInt("Rule");
                if(item!=null&&item!=Items.AIR&&(rule==ALLOW||rule==DENY))z.items.put(item,rule);
            }
            return z;
        }
    }

    private static Zone of(int id,BlockPos l,BlockPos h){
        long x=(long)h.getX()-l.getX()+1,y=(long)h.getY()-l.getY()+1,z=(long)h.getZ()-l.getZ()+1;
        return id<=0||x<1||x>MAX_WIDTH||z<1||z>MAX_WIDTH||y<1||y>MAX_HEIGHT?null:new Zone(id,l,h);
    }
    static Zone create(ServerLevel l,SettlementData d,UUID owner,BlockPos a,BlockPos b){
        var v=d.get(owner);
        if(v==null||v.warehouses.size()>=CAP||l.isOutsideBuildHeight(a))return null;
        // The second click chooses only X/Z. Anchor the layer to the first floor click so
        // a higher second marker cannot silently claim every chest on intervening floors.
        int floor=a.getY();
        var lo=new BlockPos(Math.min(a.getX(),b.getX()),floor,Math.min(a.getZ(),b.getZ()));
        var hi=new BlockPos(Math.max(a.getX(),b.getX()),Math.min(l.getMaxBuildHeight()-1,floor+2),Math.max(a.getZ(),b.getZ()));
        int id=nextId(v);
        var zone=of(id,lo,hi);
        if(zone==null||!v.contains(lo)||!v.contains(hi)||!l.getWorldBorder().isWithinBounds(lo)||!l.getWorldBorder().isWithinBounds(hi)
            ||!l.hasChunksAt(lo,hi))return null;
        for(var e:d.villages.entrySet()){
            var existing=e.getValue();
            if(existing.warehouses.values().stream().anyMatch(zone::overlaps))return null;
            if(!owner.equals(e.getKey())){
                for(var p:Stocks.positions(existing))if(zone.contains(p)||zone.contains(SettlementData.otherChest(l,p)))return null;
                for(var p:existing.personalChests.values())if(zone.contains(p)||zone.contains(SettlementData.otherChest(l,p)))return null;
            }
        }
        v.warehouseSerial=id;v.warehouses.put(id,zone);v.invalidateWarehouses();d.setDirty();return zone;
    }
    private static int nextId(SettlementData.Village v){
        int id=v.warehouseSerial;
        do{id=id==Integer.MAX_VALUE?1:id+1;}while(v.warehouses.containsKey(id));
        return id;
    }
    static boolean remove(SettlementData d,UUID owner,int id){
        var v=d.get(owner);if(v==null||v.warehouses.remove(id)==null)return false;
        v.invalidateWarehouses();d.setDirty();return true;
    }
    private static Zone find(SettlementData d,UUID owner,int id){
        var v=d.get(owner);return v==null?null:v.warehouses.get(id);
    }
    static boolean setPriority(SettlementData d,UUID owner,int id,int value){
        var z=find(d,owner,id);if(z==null||value<LOW||value>HIGH)return false;
        z.priority=value;d.setDirty();return true;
    }
    static boolean setDefault(SettlementData d,UUID owner,int id,boolean allow){
        var z=find(d,owner,id);if(z==null)return false;z.defaultAllowed=allow;d.setDirty();return true;
    }
    static boolean setCategory(SettlementData d,UUID owner,int id,int category,int rule){
        var z=find(d,owner,id);
        if(z==null||category<0||category>=CATEGORIES.length||rule<INHERIT||rule>DENY)return false;
        if(rule==INHERIT)z.categories.remove(category);else z.categories.put(category,rule);
        d.setDirty();return true;
    }
    static boolean setItem(SettlementData d,UUID owner,int id,Item item,int rule){
        var z=find(d,owner,id);
        if(z==null||item==null||item==Items.AIR||rule<INHERIT||rule>DENY)return false;
        if(rule==INHERIT)z.items.remove(item);
        else{if(z.items.size()>=MAX_ITEM_RULES&&!z.items.containsKey(item))return false;z.items.put(item,rule);}
        d.setDirty();return true;
    }
    static Zone at(ServerLevel l,SettlementData.Village v,BlockPos p){
        if(!Stocks.isStorage(l,p))return null;
        var paired=SettlementData.otherChest(l,p);
        for(var z:v.warehouses.values())if(z.contains(p)&&z.contains(paired))return z;
        return null;
    }
}
