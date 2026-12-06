package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.item.alchemy.*;

/** A bounded civilian treatment job, using actual vanilla instant-healing potions. */
final class WorkerMedicine {
    private final Worker w;
    private final Map<BlockPos,Long> blocked=new HashMap<>();
    private BlockPos stock, approach;
    private UUID patient;
    private WorkPriorities.Kind kind;
    private final Map<WorkPriorities.Kind,Long> retry=new EnumMap<>(WorkPriorities.Kind.class);
    private long until;

    WorkerMedicine(Worker w){this.w=w;}
    boolean active(){return patient!=null;}
    WorkPriorities.Kind discipline(){return kind;}
    void clear(){
        if(active())w.stopPath();
        patient=null;kind=null;stock=approach=null;until=0;
        // An unused potion is ordinary persisted cargo. Other jobs can return it to stock.
    }
    private static int points(ItemStack stack){
        if(!stack.is(Items.POTION)||stack.hasTag()&&stack.getTag().contains("CustomPotionEffects"))return 0;
        var potion=PotionUtils.getPotion(stack);
        return potion==Potions.HEALING?4:potion==Potions.STRONG_HEALING?8:0;
    }
    private boolean eligible(ServerLevel l,SettlementData.Village v,Worker target){
        var at=target.blockPosition();
        return target.isAlive()&&w.getOwner()!=null&&w.getOwner().equals(target.getOwner())
            &&!target.isSleeping()&&!target.groundSleeping()&&target.getMaxHealth()-target.getHealth()>=3
            &&v.contains(at)&&l.hasChunkAt(at)&&l.getWorldBorder().isWithinBounds(at);
    }
    private static int potionSlot(Container c,float missing){
        int best=-1,benefit=0,used=0;
        for(int i=0;i<c.getContainerSize();i++){
            int p=points(c.getItem(i));if(p==0)continue;
            int restored=Math.min(p,(int)Math.ceil(missing));
            if(restored>benefit||restored==benefit&&p<used){best=i;benefit=restored;used=p;}
        }
        return best;
    }
    private boolean give(Worker target,long now,ItemStack potion){
        int healing=points(potion);if(healing==0)return false;
        target.heal(healing);
        w.stash(new ItemStack(Items.GLASS_BOTTLE));
        w.swing(InteractionHand.MAIN_HAND);w.playSound(net.minecraft.sounds.SoundEvents.GENERIC_DRINK,.5f,1);
        retry.put(kind,now+120);clear();w.workState("medicine_treat");return true;
    }
    private boolean forget(long now){if(kind!=null)retry.put(kind,now+75);clear();return false;}
    boolean start(ServerLevel l,SettlementData.Village v,long now,WorkPriorities.Kind type){
        if(active()||v.wartime||now<retry.getOrDefault(type,0L))return false;
        Worker candidate=switch(type){
            case PATIENT->eligible(l,v,w)?w:null;
            case MEDICINE->l.getEntitiesOfClass(Worker.class,w.getBoundingBox().inflate(12,4,12),
                x->x!=w&&eligible(l,v,x)).stream().min(Comparator.comparingDouble(w::distanceToSqr)).orElse(null);
            default->null;
        };
        if(candidate==null){retry.put(type,now+40);return false;}
        if(!w.hasRoutineFood(s->points(s)>0)){
            blocked.values().removeIf(t->t<=now);
            stock=Stocks.pick(l,v,w.blockPosition(),c->potionSlot(c,missing(candidate))>=0,blocked.keySet());
            if(stock==null){retry.put(type,now+75);return false;}
        }
        patient=candidate.getUUID();kind=type;until=now+300;w.stopPath();return true;
    }
    boolean tick(ServerLevel l,SettlementData.Village v,long now){
        if(!active())return false;
        if(v.wartime){clear();return false;}
        if(!(l.getEntity(patient) instanceof Worker target)||!eligible(l,v,target)||now>=until)return forget(now);
        boolean close=target==w||w.distanceToSqr(target)<=6.25&&w.hasLineOfSight(target);
        boolean carrying=w.hasRoutineFood(s->points(s)>0);
        if(carrying){
            if(close)return give(target,now,w.takeRoutineFood(s->points(s)>0));
            if(approach==null||approach.distSqr(target.blockPosition())>4){approach=target.blockPosition().immutable();w.stopPath();}
            if(w.travelExpired(now))return forget(now);
            w.reach(l,approach,now,false);
            w.workState("medicine_patient");return true;
        }
        if(stock==null){
            blocked.values().removeIf(t->t<=now);
            stock=Stocks.pick(l,v,w.blockPosition(),c->potionSlot(c,missing(target))>=0,blocked.keySet());
            if(stock==null)return forget(now);
            w.stopPath();
        }
        var c=Stocks.at(l,v,stock);
        if(c==null||!Stocks.registered(l,v,stock)||potionSlot(c,missing(target))<0||w.travelExpired(now)){
            blocked.put(stock,now+240);return forget(now);
        }
        if(!w.reach(l,stock,now,false)){w.workState("medicine_supply");return true;}
        if(!eligible(l,v,target))return forget(now);
        int slot=potionSlot(c,missing(target));
        if(slot<0)return forget(now);
        if(!close&&!w.canCarryAll(List.of(c.getItem(slot).copy())))return forget(now);
        var potion=c.removeItem(slot,1);c.setChanged();
        if(close)return give(target,now,potion);
        w.stash(potion);stock=null;w.stopPath();return true;
    }
    private static float missing(Worker worker){return worker.getMaxHealth()-worker.getHealth();}
}
