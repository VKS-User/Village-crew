package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.animal.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

@Mod.EventBusSubscriber(modid=SettlementMod.ID)
public final class AnimalCare {
    private record Cull(Worker worker,UUID target){}
    private static final ThreadLocal<Cull> CULL=new ThreadLocal<>();
    private final Worker w;
    private Husbandry.Paddock pen;
    private UUID target;
    private BlockPos source;
    private ItemStack shears=ItemStack.EMPTY;
    private boolean trim;
    private long expire,finish,repath;
    private final Map<UUID,Long> blocked=new HashMap<>();
    AnimalCare(Worker w){this.w=w;}
    boolean active(){return target!=null;}
    private static boolean inside(ServerLevel l,Husbandry.Paddock p,Animal a){
        return a.isAlive()&&a.getAge()>=0&&p.contains(a.blockPosition())&&l.getWorldBorder().isWithinBounds(a.blockPosition());
    }
    private static boolean removable(Animal a){return !a.hasCustomName()&&!a.isLeashed()&&!a.isPassenger()&&!a.isVehicle()&&!a.isInLove();}
    private static int tool(Container c){
        for(int i=0;i<c.getContainerSize();i++)if(c.getItem(i).is(Items.SHEARS)&&c.getItem(i).getDamageValue()<c.getItem(i).getMaxDamage())return i;
        return -1;
    }
    private static boolean excess(ServerLevel l,Husbandry.Paddock p,Animal a){
        var species=Husbandry.Species.of(a);int retain=species==null?0:p.keep(species);
        return retain>0&&l.getEntitiesOfClass(Animal.class,p.box(),b->b.getType()==a.getType()&&inside(l,p,b)).size()>retain;
    }
    boolean start(ServerLevel l,SettlementData d,SettlementData.Village v,Husbandry.Paddock p,List<Animal> herd,long now){
        blocked.values().removeIf(t->t<=now);
        var choices=new ArrayList<>(herd);choices.sort(Comparator.comparingDouble(w::distanceToSqr));
        var counts=new EnumMap<Husbandry.Species,Integer>(Husbandry.Species.class);
        for(var a:choices){var type=Husbandry.Species.of(a);if(type!=null&&inside(l,p,a))counts.merge(type,1,Integer::sum);}
        boolean sheepReady=choices.stream().anyMatch(a->a instanceof Sheep sh&&inside(l,p,a)&&sh.readyForShearing())
            &&!WorkZones.woolSaturated(l,v,p);
        var depot=shears.isEmpty()&&sheepReady?Stocks.pick(l,v,w.blockPosition(),c->tool(c)>=0,Set.of()):null;
        for(var a:choices){
            if(!inside(l,p,a)||blocked.containsKey(a.getUUID())||d.animalClaims.containsKey(a.getUUID()))continue;
            var kind=Husbandry.Species.of(a);
            boolean remove=kind!=null&&p.keep(kind)>0&&counts.getOrDefault(kind,0)>p.keep(kind)&&removable(a);
            boolean shear=!remove&&sheepReady&&a instanceof Sheep sh&&sh.readyForShearing()&&(!shears.isEmpty()||depot!=null);
            if(!remove&&!shear||d.animalClaims.putIfAbsent(a.getUUID(),w.getUUID())!=null)continue;
            target=a.getUUID();pen=p;trim=shear;source=shear?depot:null;expire=now+320;
            w.stopPath();w.workState(remove?"animal_cull":source==null?"animal_shear":"animal_get_shears");return true;
        }
        return false;
    }
    void tick(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        var a=l.getEntity(target) instanceof Animal animal?animal:null;
        if(a==null||!WorkZones.penActive(v,pen)||!inside(l,pen,a)||!w.getUUID().equals(d.animalClaims.get(target))||now>=expire
            ||trim&&(!(a instanceof Sheep sh)||!sh.readyForShearing())||!trim&&!removable(a)){fail(d,now,"animal_wait");return;}
        if(source!=null){
            var c=Stocks.at(l,v,source);
            if(c==null||!Stocks.registered(l,v,source)||tool(c)<0){fail(d,now,"animal_need_shears");return;}
            if(!w.reach(l,source,now,false)){if(w.travelExpired(now))fail(d,now,"animal_path");return;}
            shears=c.removeItem(tool(c),1);c.setChanged();source=null;expire=now+320;
            w.stopPath();w.workState("animal_shear");return;
        }
        var point=a.position().add(0,.45*a.getBbHeight(),0);
        boolean close=w.distanceToSqr(a)<=7.3&&l.clip(new ClipContext(w.getEyePosition(),point,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,w)).getType()==HitResult.Type.MISS;
        if(!close){
            finish=0;
            if(now>=repath){var path=w.getNavigation().createPath(a,1);if(path!=null&&path.canReach())w.getNavigation().moveTo(path,.93);repath=now+14;}
            return;
        }
        w.getNavigation().stop();w.getLookControl().setLookAt(a);
        if(finish==0){finish=now+w.workTicks(WorkPriorities.Kind.HUSBANDRY,12);w.swing(InteractionHand.MAIN_HAND);return;}
        if(now<finish)return;
        var fake=FakePlayerFactory.getMinecraft(l);
        if(!ForgeEventFactory.getMobGriefingEvent(l,w)||ForgeHooks.onInteractEntity(fake,a,InteractionHand.MAIN_HAND)!=null){fail(d,now,"animal_protected");return;}
        if(trim){
            var sh=(Sheep)a;
            if(!shears.is(Items.SHEARS)||!sh.isShearable(shears,l,a.blockPosition())){fail(d,now,"animal_need_shears");return;}
            var wool=ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft",sh.getColor().getName()+"_wool"));
            if(wool==null||!w.canCarryAll(List.of(new ItemStack(wool,3)))){fail(d,now,"stock_full");return;}
            for(var stack:sh.onSheared(fake,shears,l,a.blockPosition(),0))w.stash(stack);
            if(shears.hurt(1,w.getRandom(),null))shears=ItemStack.EMPTY;
            w.earn(WorkPriorities.Kind.HUSBANDRY);
        }else{
            if(!inside(l,pen,a)||!removable(a)||!excess(l,pen,a)){fail(d,now,"animal_wait");return;}
            CULL.set(new Cull(w,a.getUUID()));
            try{a.hurt(DamageSource.mobAttack(w),Math.max(1,a.getHealth()+a.getAbsorptionAmount()+1));}finally{CULL.remove();}
            if(!a.isAlive())w.earn(WorkPriorities.Kind.HUSBANDRY);
            blocked.put(a.getUUID(),now+100);
        }
        reset(d);w.workState("waiting");w.defer(now+12);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void collectDrops(LivingDropsEvent event){
        var job=CULL.get();
        if(job==null||event.getSource().getEntity()!=job.worker||!event.getEntity().getUUID().equals(job.target))return;
        var items=event.getDrops().stream().map(e->e.getItem()).toList();
        if(!job.worker.canCarryAll(items))return;
        for(var item:items)job.worker.stash(item.copy());
        event.getDrops().clear();
    }
    private void fail(SettlementData d,long now,String status){
        if(target!=null)blocked.put(target,now+100);reset(d);w.workState(status);w.defer(now+12);
    }
    private void reset(SettlementData d){
        if(target!=null){d.animalClaims.remove(target,w.getUUID());w.stopPath();}
        target=null;source=null;pen=null;finish=expire=repath=0;
    }
    void clear(SettlementData d){reset(d);}
    void drop(){if(!shears.isEmpty()){w.spawnAtLocation(shears);shears=ItemStack.EMPTY;}}
    void save(CompoundTag n){if(!shears.isEmpty())n.put("HusbandryShears",shears.save(new CompoundTag()));}
    void load(CompoundTag n){shears=ItemStack.of(n.getCompound("HusbandryShears"));if(!shears.is(Items.SHEARS))shears=ItemStack.EMPTY;}
}
