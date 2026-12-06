package dev.settlement.workers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Rabbit;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Optional food gathering, never herd management or pursuit beyond the settlement. */
@Mod.EventBusSubscriber(modid=SettlementMod.ID)
public final class HuntJob {
    private static final int CAPTURE_LIMIT=16;
    private static final ThreadLocal<HuntJob> ATTACK=new ThreadLocal<>();
    private final Worker worker;
    private final List<UUID> drops=new ArrayList<>(CAPTURE_LIMIT);
    private UUID prey;
    private BlockPos destination;
    private long deadline,hitAt,replanAt,collectAt,retryAt;

    HuntJob(Worker worker){this.worker=worker;}
    boolean active(){return prey!=null||collectAt!=0;}

    boolean start(ServerLevel level,SettlementData data,SettlementData.Village village,long now){
        if(active()||now<retryAt||village.wartime||!village.contains(worker.blockPosition())
            ||village.workZones.positions(WorkZones.Kind.HUNT).isEmpty()
            ||!worker.canCarryAll(List.of(new ItemStack(Items.RABBIT))))return false;
        retryAt=now+100;
        var animals=new ArrayList<Rabbit>();
        var seen=new java.util.HashSet<UUID>();
        for(var area:village.workZones.positions(WorkZones.Kind.HUNT)){
            var lo=area.low();var hi=area.high();
            var bounds=new AABB(lo.getX(),level.getMinBuildHeight(),lo.getZ(),hi.getX()+1,level.getMaxBuildHeight(),hi.getZ()+1);
            for(var rabbit:level.getEntitiesOfClass(Rabbit.class,bounds,r->eligible(level,data,village,r)
                &&!data.animalClaims.containsKey(r.getUUID())))if(seen.add(rabbit.getUUID()))animals.add(rabbit);
        }
        animals.sort(Comparator.comparingDouble((Rabbit r)->worker.distanceToSqr(r)));
        for(var rabbit:animals){
            var id=rabbit.getUUID();
            if(data.animalClaims.putIfAbsent(id,worker.getUUID())!=null)continue;
            prey=id;destination=null;deadline=now+220;replanAt=hitAt=0;worker.stopPath();worker.workState("hunt");
            return true;
        }
        return false;
    }

    void tick(ServerLevel level,SettlementData data,SettlementData.Village village,long now){
        if(!active())return;
        if(village.wartime||!village.contains(worker.blockPosition())){clear(data);return;}
        if(collectAt!=0){
            if(now<collectAt)return;
            for(var id:drops){
                if(!(level.getEntity(id) instanceof ItemEntity item)||!item.isAlive()||item.getItem().isEmpty()
                    ||item.distanceToSqr(worker)>2.25*2.25||!allowed(level,data,village,item.blockPosition())
                    ||!worker.hasLineOfSight(item))continue;
                var stack=item.getItem().copy();
                if(worker.canCarryAll(List.of(stack))){item.discard();worker.stash(stack);}
            }
            clear(data);
            return;
        }
        if(now>=deadline||!worker.getUUID().equals(data.animalClaims.get(prey))
            ||!(level.getEntity(prey) instanceof Rabbit rabbit)||!eligible(level,data,village,rabbit)){
            retryAt=now+100;clear(data);return;
        }
        if(worker.distanceToSqr(rabbit)>4.0||!worker.hasLineOfSight(rabbit)){
            if(destination==null||now>=replanAt&&rabbit.blockPosition().distSqr(destination)>=2){
                destination=rabbit.blockPosition().immutable();replanAt=now+12;
            }
            worker.stationWalk(level,destination,now);
            return;
        }
        worker.stopPath();
        worker.getLookControl().setLookAt(rabbit,30,30);
        if(now<hitAt)return;
        if(!ForgeEventFactory.getMobGriefingEvent(level,worker)||
            ForgeHooks.onInteractEntity(FakePlayerFactory.getMinecraft(level),rabbit,InteractionHand.MAIN_HAND)!=null
            ||!eligible(level,data,village,rabbit)){
            retryAt=now+100;clear(data);return;
        }
        hitAt=now+14;
        worker.swing(InteractionHand.MAIN_HAND);
        ATTACK.set(this);
        try{
            rabbit.hurt(DamageSource.mobAttack(worker),2.0F);
        }finally{
            ATTACK.remove();
        }
        if(!rabbit.isAlive()){
            data.animalClaims.remove(prey,worker.getUUID());prey=null;worker.earn(WorkPriorities.Kind.HUNT);
            collectAt=now+12;
        }else drops.clear();
    }

    void clear(SettlementData data){
        if(prey!=null)data.animalClaims.remove(prey,worker.getUUID());
        prey=null;destination=null;collectAt=0;drops.clear();worker.stopPath();
    }

    private static boolean eligible(ServerLevel level,SettlementData data,SettlementData.Village village,Rabbit rabbit){
        return rabbit.getType()==EntityType.RABBIT&&rabbit.isAlive()&&!rabbit.isBaby()
            &&!rabbit.hasCustomName()&&!rabbit.isLeashed()&&!rabbit.isPassenger()&&!rabbit.isVehicle()
            &&!rabbit.isInLove()&&allowed(level,data,village,rabbit.blockPosition());
    }

    private static boolean allowed(ServerLevel level,SettlementData data,SettlementData.Village village,BlockPos at){
        if(!village.contains(at)||!village.workZones.contains(WorkZones.Kind.HUNT,at)||!level.hasChunkAt(at)||!level.isPositionEntityTicking(at)
            ||!level.getWorldBorder().isWithinBounds(at))return false;
        for(var settlement:data.villages.values()){
            if(settlement!=village&&settlement.contains(at))return false;
            if(settlement.paddock!=null&&settlement.paddock.contains(at)
                ||settlement.workZones.contains(WorkZones.Kind.PADDOCK,at))return false;
        }
        return true;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void onDrops(LivingDropsEvent event){
        var hunt=ATTACK.get();
        if(hunt==null||!event.getEntity().getUUID().equals(hunt.prey)||event.getSource().getEntity()!=hunt.worker)return;
        for(var item:event.getDrops()){
            if(hunt.drops.size()>=CAPTURE_LIMIT)break;
            hunt.drops.add(item.getUUID());
        }
    }
}
