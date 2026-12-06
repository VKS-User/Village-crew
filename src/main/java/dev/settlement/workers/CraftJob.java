package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

final class CraftJob {
    private final Worker w;
    private final ArrayList<ItemStack> freight=new ArrayList<>(), reserved=new ArrayList<>();
    private final ArrayDeque<Crafting.Plan> pending=new ArrayDeque<>();
    private int id;
    private int phase, unavailable;
    private long finish;
    private BlockPos station, depot;
    private final Map<BlockPos,Long> avoid=new HashMap<>();
    CraftJob(Worker w){this.w=w;}
    boolean active(){return id!=0||!freight.isEmpty();}
    int carried(){return CargoLimit.count(freight)+CargoLimit.count(reserved);}
    private WorkPriorities.Kind discipline;
    WorkPriorities.Kind discipline(){return discipline;}
    boolean begin(ServerLevel l,SettlementData.Village v,long now,WorkPriorities.Kind wanted){
        if(v.crafts.isEmpty()||v.crafter!=null)return false;
        Boolean stocked=null;Crafting.Order next=null;
        for(var o:v.crafts.values()){
            if(o.discipline()!=wanted||now<o.retryAt)continue;
            if(!Crafting.station(l,v,o)){o.status=Crafting.TABLE;continue;}
            if(stocked==null)stocked=!Stocks.available(l,v).isEmpty();
            if(!stocked){o.status=Crafting.STOCK;continue;}
            next=o;break;
        }
        if(next==null)return false;
        v.crafter=w.getUUID();id=next.id;discipline=wanted;next.status=Crafting.WORK;
        station=next.at(v);depot=null;phase=1;w.stopPath();w.workState("craft_fetch");return true;
    }
    void release(SettlementData.Village v){
        if(v!=null&&w.getUUID().equals(v.crafter)){
            v.crafter=null;var o=v.crafts.get(id);if(o!=null&&o.status==Crafting.WORK)o.status=Crafting.WAIT;
        }
        id=phase=0;discipline=null;pending.clear();
        for(var stack:reserved)carry(freight,stack);
        reserved.clear();station=null;depot=null;finish=0;w.stopPath();
    }
    void save(CompoundTag n){
        // Preserve the established save format. After loading, all in-transit objects
        // are delivered before requesting fresh inputs. Completed order counts are saved separately.
        var list=new ListTag();for(var s:freight)if(!s.isEmpty())list.add(s.save(new CompoundTag()));
        for(var s:reserved)if(!s.isEmpty())list.add(s.save(new CompoundTag()));
        n.put("CraftFreight",list);
    }
    void load(CompoundTag n){
        freight.clear();reserved.clear();pending.clear();
        for(var t:n.getList("CraftFreight",Tag.TAG_COMPOUND)){var s=ItemStack.of((CompoundTag)t);if(!s.isEmpty())freight.add(s);}
    }
    void drop(){
        for(var s:freight)if(!s.isEmpty())w.spawnAtLocation(s);
        for(var s:reserved)if(!s.isEmpty())w.spawnAtLocation(s);
        freight.clear();reserved.clear();
    }
    private static void carry(List<ItemStack> into,ItemStack from){
        for(var stack:into){
            if(!ItemStack.isSameItemSameTags(stack,from))continue;
            int n=Math.min(from.getCount(),stack.getMaxStackSize()-stack.getCount());
            if(n>0){stack.grow(n);from.shrink(n);}
            if(from.isEmpty())return;
        }
        if(!from.isEmpty())into.add(from.copy());
    }
    private boolean consume(Crafting.Plan p){
        var shadow=reserved.stream().map(ItemStack::copy).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        for(var ingredient:p.inputs()){
            int missing=ingredient.getCount();
            for(var stack:shadow){
                if(!ItemStack.isSameItemSameTags(ingredient,stack))continue;
                int n=Math.min(missing,stack.getCount());stack.shrink(n);missing-=n;
                if(missing==0)break;
            }
            if(missing>0)return false;
        }
        reserved.clear();shadow.removeIf(ItemStack::isEmpty);reserved.addAll(shadow);return true;
    }
    private void retry(SettlementData d,SettlementData.Village v,Crafting.Order o,int why,long now){
        if(o!=null){o.status=why;o.retryAt=now+(why==Crafting.BLOCKED||why==Crafting.STATION_PATH?120:80);v.crafts.remove(o.id);v.crafts.put(o.id,o);d.setDirty();}
        release(v);
        w.workState(switch(why){
            case Crafting.TABLE -> "craft_station_missing";
            case Crafting.FUEL -> "craft_missing_fuel";
            case Crafting.STATION_PATH -> "craft_blocked_station";
            case Crafting.BLOCKED -> "blocked_stock";
            case Crafting.FULL -> "stock_full";
            case Crafting.STOCK -> "need_stock";
            case Crafting.MATERIAL -> "idle_craft_material";
            default -> "waiting";
        });
        w.defer(now+10);
    }
    void tick(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        if(id==0){
            var stock=Stocks.at(l,v,depot);
            if(stock==null||!Stocks.registered(l,v,depot)||!Stocks.canDeposit(l,v,depot,stock,freight)){
                avoid.values().removeIf(t->t<=now);w.stopPath();
                depot=Stocks.depositTarget(l,v,w.blockPosition(),freight,avoid.keySet());stock=Stocks.at(l,v,depot);
            }
            if(stock==null){
                var left=List.copyOf(freight);freight.clear();
                if(w.canCarryAll(left))for(var s:left)w.stash(s);else freight.addAll(left);
                w.workState(Stocks.available(l,v).isEmpty()?"need_stock":"stock_full");w.defer(now+30);return;
            }
            if(!visit(l,depot,now)){if(w.travelExpired(now)){avoid.put(depot,now+120);depot=null;w.workState("blocked_stock");w.stopPath();w.defer(now+20);}return;}
            for(var s:freight)Stocks.deposit(l,v,depot,stock,s);
            stock.setChanged();freight.removeIf(ItemStack::isEmpty);w.stopPath();depot=null;
            w.workState(freight.isEmpty()?"waiting":"stock_full");w.defer(now+(freight.isEmpty()?4:40));return;
        }
        var o=v.crafts.get(id);
        if(o==null||!Objects.equals(o.at(v),station)||!Crafting.station(l,v,o)||!w.getUUID().equals(v.crafter)){
            retry(d,v,o,Crafting.TABLE,now);return;
        }
        if(phase==1){
            var stock=Stocks.at(l,v,depot);
            if(stock==null||!Stocks.registered(l,v,depot)){
                stock=depot(l,v,now,o);
                if(stock==null){retry(d,v,o,unavailable,now);return;}
            }
            if(!visit(l,depot,now)){if(w.travelExpired(now)){avoid.put(depot,now+120);retry(d,v,o,Crafting.BLOCKED,now);}return;}
            if(Crafting.find(l,stock,o.item,o.kind)==null){retry(d,v,o,Crafting.missing(l,stock,o),now);return;}
            var batch=Crafting.takeBatch(l,v,depot,stock,o,w.carryRoom());
            if(batch.isEmpty()){retry(d,v,o,Crafting.FULL,now);return;}
            pending.addAll(batch);
            for(var planned:batch)for(var input:planned.inputs())carry(reserved,input);
            w.stopPath();phase=2;w.workState("craft_walk");return;
        }
        var plan=pending.peekFirst();
        if(plan==null){release(v);return;}
        if(!visit(l,station,now)){
            // If knocked away or obstructed, do not report work or silently finish from a distance.
            finish=0;w.workState("craft_walk");
            if(w.travelExpired(now))retry(d,v,o,Crafting.STATION_PATH,now);
            return;
        }
        if(finish==0){finish=now+w.professions.ticks(o.discipline(),plan.duration());w.swing(InteractionHand.MAIN_HAND);w.workState(o.kind.workState());return;}
        if(now<finish&&(finish-now)%24==0)w.swing(InteractionHand.MAIN_HAND);
        if(now<finish)return;
        if(l.getRecipeManager().byKey(plan.recipe().getId()).orElse(null)!=plan.recipe()){
            retry(d,v,o,Crafting.WAIT,now);return;
        }
        var output=plan.result();
        if(output.isEmpty()||!output.is(o.item)){retry(d,v,o,Crafting.MATERIAL,now);return;}
        if(!consume(plan)){retry(d,v,o,Crafting.MATERIAL,now);return;}
        int made=output.getCount();w.earn(o.discipline());
        carry(freight,output);for(var extra:plan.extras())carry(freight,extra);
        pending.removeFirst();o.left-=made;d.setDirty();finish=0;
        if(o.left<=0)v.crafts.remove(o.id);
        if(o.left<=0||pending.isEmpty()){release(v);w.workState("craft_deliver");}
    }
    private net.minecraft.world.Container depot(ServerLevel l,SettlementData.Village v,long now,Crafting.Order order){
        avoid.values().removeIf(t->t<=now);w.stopPath();
        var points=Stocks.available(l,v);points.sort(Comparator.comparingDouble(p->p.distSqr(w.blockPosition())));
        depot=null;int best=0,visited=0;
        unavailable=points.isEmpty()?Crafting.STOCK:Crafting.MATERIAL;
        for(var at:points){
            if(avoid.containsKey(at))continue;
            var c=Stocks.at(l,v,at);if(c==null)continue;
            int n=Crafting.estimateBatch(l,c,order);
            if(n==0&&best==0&&unavailable==Crafting.MATERIAL&&Crafting.missing(l,c,order)==Crafting.FUEL)unavailable=Crafting.FUEL;
            if(n>best){best=n;depot=at;if(n>=Math.min(order.left,Crafting.BATCH_OUTPUT))break;}
            if(++visited>=24&&depot!=null)break;
        }
        return Stocks.at(l,v,depot);
    }
    private boolean visit(ServerLevel l,BlockPos p,long now){
        // Use the same visible face test to recognize arrival as to choose a work position.
        return w.reach(l,p,now,false);
    }
}
