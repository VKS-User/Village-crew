package dev.settlement.workers;

import java.util.HashSet;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.phys.Vec3;

final class CivilianThreat {
    private static final long ENCOUNTER=180;
    private static final double MAX_RANGE=18*18;
    private UUID attacker;
    private long struckAt,attackAt,moveAt;
    private boolean flee,interrupted;

    boolean active(){return attacker!=null;}
    boolean fleeing(){return flee;}
    boolean begin(){
        if(interrupted)return false;
        interrupted=true;return true;
    }
    void hit(Mob from,long now,BooleanSupplier chooseFlight){
        if(attacker==null||now-struckAt>=ENCOUNTER){
            flee=chooseFlight.getAsBoolean();interrupted=false;attackAt=moveAt=0;
        }
        attacker=from.getUUID();struckAt=now;
    }
    void clear(Worker w){
        if(attacker!=null){attacker=null;interrupted=false;attackAt=moveAt=0;w.stopPath();}
    }
    void save(CompoundTag n){
        if(attacker!=null){
            n.putUUID("LastHostileAttacker",attacker);n.putLong("LastHostileHit",struckAt);n.putBoolean("HostileFlight",flee);
        }
    }
    void load(CompoundTag n){
        attacker=n.hasUUID("LastHostileAttacker")?n.getUUID("LastHostileAttacker"):null;
        struckAt=n.getLong("LastHostileHit");flee=n.getBoolean("HostileFlight");interrupted=false;attackAt=moveAt=0;
    }
    Mob valid(ServerLevel l,Worker w,long now){
        if(attacker==null)return null;
        var target=l.getEntity(attacker);
        if(now-struckAt>=ENCOUNTER||!(target instanceof Mob mob)||!(mob instanceof Enemy)||!mob.isAlive()
            ||w.distanceToSqr(mob)>MAX_RANGE||!l.hasChunkAt(mob.blockPosition())){
            clear(w);return null;
        }
        return mob;
    }
    void tick(ServerLevel l,Worker w,SettlementData.Village v,Mob mob,long now){
        if(flee){
            w.workState("civilian_flee");
            if(now>=moveAt&&w.getNavigation().isDone()){
                moveAt=now+15;
                var origin=w.blockPosition();
                var options=new HashSet<BlockPos>();double distance=w.distanceToSqr(mob);
                for(int dx=-6;dx<=6;dx++)for(int dz=-6;dz<=6;dz++){
                    if(dx*dx+dz*dz<9||dx*dx+dz*dz>40)continue;
                    for(int dy:new int[]{0,1,-1}){
                        var at=origin.offset(dx,dy,dz);
                        if(mob.distanceToSqr(Vec3.atBottomCenterOf(at))<=distance+8)continue;
                        if(Defense.safeTile(l,v,at)&&!WorkerGroundNavigation.blockedFoot(l,at)){options.add(at);break;}
                    }
                }
                var path=options.isEmpty()?null:w.getNavigation().createPath(options,0);
                if(path!=null&&path.canReach())w.getNavigation().moveTo(path,1.30);
            }
            return;
        }
        w.workState("civilian_defend");w.getLookControl().setLookAt(mob,30,30);
        if(w.distanceToSqr(mob)<4.5&&w.hasLineOfSight(mob)){
            w.getNavigation().stop();
            if(now<attackAt)return;
            attackAt=now+21;w.swing(InteractionHand.MAIN_HAND);
            var held=w.getMainHandItem();
            float damage=held.getItem() instanceof SwordItem sword?sword.getDamage()+1:
                held.getItem() instanceof AxeItem axe?axe.getAttackDamage()+1:3;
            if(mob.hurt(DamageSource.mobAttack(w),damage)&&(held.getItem() instanceof SwordItem||held.getItem() instanceof AxeItem))
                held.hurtAndBreak(1,w,e->e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
        }else if(now>=moveAt){
            moveAt=now+16;
            // Do not chase an aggressor into another settlement or out of the protected zone.
            if(v.contains(mob.blockPosition())&&l.getWorldBorder().isWithinBounds(mob.blockPosition()))
                w.getNavigation().moveTo(mob,1.04);
        }
    }
}
