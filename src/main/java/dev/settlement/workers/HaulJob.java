package dev.settlement.workers;

import net.minecraft.nbt.*;
import java.util.*;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;

final class HaulJob {
    /** Saved transport cargo from retired manually marked routes. It deposits as ordinary cargo. */
    private final Worker w;
    private final List<ItemStack> parcel=new ArrayList<>();
    HaulJob(Worker w){this.w=w;}
    boolean pending(){return !parcel.isEmpty();}
    int carried(){return CargoLimit.count(parcel);}
    List<ItemStack> cargo(){return parcel;}
    void drop(){for(var stack:parcel)w.spawnAtLocation(stack);parcel.clear();}
    void save(CompoundTag n){
        if(parcel.isEmpty())return;
        var list=new ListTag();for(var stack:parcel)list.add(stack.save(new CompoundTag()));n.put("RecoveredHaulCargo",list);
    }
    void load(CompoundTag n){
        parcel.clear();
        // Keep the entire old load, even if an old save exceeded today's cargo cap.
        var key=n.contains("RecoveredHaulCargo",Tag.TAG_LIST)?"RecoveredHaulCargo":"HaulMixedParcel";
        for(var t:n.getList(key,Tag.TAG_COMPOUND)){var stack=ItemStack.of((CompoundTag)t);if(!stack.isEmpty())parcel.add(stack);}
        if(parcel.isEmpty()&&!n.contains("RecoveredHaulCargo",Tag.TAG_LIST)){
            var old=ItemStack.of(n.getCompound("HaulParcel"));if(!old.isEmpty())parcel.add(old);
        }
    }
    static List<ItemStack> mixed(Container source,Container destination,int room,java.util.function.Predicate<ItemStack> accepts,boolean move){
        room=Math.max(0,Math.min(room,CargoLimit.MAX));
        if(room==0)return List.of();
        var kinds=new ArrayList<ItemStack>();var demands=new ArrayList<Integer>();
        for(int i=0;i<source.getContainerSize();i++){
            var stack=source.getItem(i);if(stack.isEmpty()||!accepts.test(stack))continue;
            int k=0;while(k<kinds.size()&&!ItemStack.isSameItemSameTags(stack,kinds.get(k)))k++;
            if(k==kinds.size()){kinds.add(stack.copy());demands.add(stack.getCount());}
            else demands.set(k,demands.get(k)+stack.getCount());
        }
        var target=Crafting.copy(destination);var out=new ArrayList<ItemStack>();
        var loaded=new int[kinds.size()];int total=0;
        // Test actual combined capacity, rather than letting each item independently claim the final free slot.
        while(total<room){
            boolean changed=false;
            for(int k=0;k<kinds.size()&&total<room;k++){
                if(loaded[k]>=demands.get(k))continue;
                var unit=kinds.get(k).copy();unit.setCount(1);Worker.insert(target,unit);
                if(unit.isEmpty()){loaded[k]++;total++;changed=true;}
            }
            if(!changed)break;
        }
        for(int k=0;k<kinds.size();k++){
            int left=loaded[k];var kind=kinds.get(k);
            for(int i=0;i<source.getContainerSize()&&left>0;i++){
                var stack=source.getItem(i);if(!ItemStack.isSameItemSameTags(kind,stack))continue;
                int count=Math.min(left,stack.getCount());left-=count;
                var part=move?source.removeItem(i,count):kind.copy();part.setCount(count);out.add(part);
            }
        }
        return out;
    }
    static ItemStack pickup(Container source,Container destination,int selected){
        var example=source.getItem(selected).copy();
        if(example.isEmpty())return ItemStack.EMPTY;
        int remaining=Stocks.capacity(destination,example,Math.min(32,example.getMaxStackSize()));
        var load=ItemStack.EMPTY;
        for(int i=0;i<source.getContainerSize()&&remaining>0;i++){
            var stack=source.getItem(i);
            if(!ItemStack.isSameItemSameTags(example,stack))continue;
            var part=source.removeItem(i,remaining);
            remaining-=part.getCount();
            if(load.isEmpty())load=part;else load.grow(part.getCount());
        }
        return load;
    }
}
