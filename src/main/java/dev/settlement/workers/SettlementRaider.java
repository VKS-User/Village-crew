package dev.settlement.workers;

import java.util.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.phys.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.Vindicator;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/** Fights only its assigned settlement. Never registers in the vanilla raid manager. */
final class SettlementRaider extends Vindicator {
    private UUID owner;
    private BlockPos retreatTo,stolenFrom;
    private ItemStack loot=ItemStack.EMPTY;
    private int leashTicks;
    SettlementRaider(EntityType<? extends Vindicator> type,Level level){super(type,level);setPersistenceRequired();setCanJoinRaid(false);}
    static net.minecraft.world.entity.ai.attributes.AttributeSupplier.Builder attributes(){
        return Monster.createMonsterAttributes().add(Attributes.MOVEMENT_SPEED,.27).add(Attributes.FOLLOW_RANGE,24)
            .add(Attributes.MAX_HEALTH,18).add(Attributes.ATTACK_DAMAGE,3);
    }
    void assign(UUID settlement,BlockPos start){owner=settlement;retreatTo=start.immutable();}
    int lootCount(){return loot.getCount();}
    void recoverLoot(){
        if(loot.isEmpty())return;
        if(level instanceof ServerLevel l&&stolenFrom!=null&&village()!=null){
            var v=village();var chest=Stocks.at(l,v,stolenFrom);
            if(chest!=null&&Stocks.registered(l,v,stolenFrom)){
                Worker.insert(chest,loot);chest.setChanged();
            }
        }
        if(!loot.isEmpty())spawnAtLocation(loot);
        loot=ItemStack.EMPTY;
    }
    @Override public void die(DamageSource source){
        if(!level.isClientSide&&!loot.isEmpty()){spawnAtLocation(loot);loot=ItemStack.EMPTY;}
        super.die(source);
    }
    boolean belongs(UUID settlement){return settlement.equals(owner);}
    private SettlementData.Village village(){
        return level instanceof ServerLevel l&&owner!=null?SettlementData.get(l).get(owner):null;
    }
    private boolean running(){
        return level instanceof ServerLevel l&&owner!=null&&SettlementRaids.inPlay(l,owner,village());
    }
    private boolean eligible(LivingEntity e){
        var v=village();
        if(v==null||!running()||!v.contains(e.blockPosition()))return false;
        if(e instanceof Worker w)return owner.equals(w.getOwner());
        return e instanceof Player p&&owner.equals(p.getUUID())&&!p.isCreative()&&!p.isSpectator();
    }
    @Override protected void registerGoals(){
        goalSelector.addGoal(0,new FloatGoal(this));
        goalSelector.addGoal(1,new Escape());
        goalSelector.addGoal(2,new MeleeAttackGoal(this,1.05,true));
        goalSelector.addGoal(3,new Loot());
        goalSelector.addGoal(4,new Advance());
        goalSelector.addGoal(8,new LookAtPlayerGoal(this,Player.class,8));
        goalSelector.addGoal(9,new RandomLookAroundGoal(this));
        targetSelector.addGoal(1,new NearestAttackableTargetGoal<>(this,Worker.class,5,true,false,this::eligible));
        targetSelector.addGoal(2,new NearestAttackableTargetGoal<>(this,Player.class,10,true,false,this::eligible));
    }
    @Override public boolean canJoinRaid(){return false;}
    @Override public boolean canJoinPatrol(){return false;}
    @Override public void tick(){
        if(level instanceof ServerLevel){
            var v=village();
            if(v==null||!v.raid.members.containsKey(getUUID())){recoverLoot();discard();return;}
            if(!running()||getTarget()!=null&&!eligible(getTarget())){setTarget(null);getNavigation().stop();}
            if(!v.contains(blockPosition())){
                if(++leashTicks>=120){escape(v);return;}
            }else leashTicks=0;
        }
        super.tick();
    }
    @Override public void addAdditionalSaveData(CompoundTag n){
        super.addAdditionalSaveData(n);
        if(owner!=null)n.putUUID("SettlementRaidOwner",owner);
        if(retreatTo!=null)n.putLong("RaidRetreat",retreatTo.asLong());
        if(stolenFrom!=null)n.putLong("RaidStock",stolenFrom.asLong());
        if(!loot.isEmpty())n.put("RaidLoot",loot.save(new CompoundTag()));
    }
    @Override public void readAdditionalSaveData(CompoundTag n){
        super.readAdditionalSaveData(n);
        if(n.hasUUID("SettlementRaidOwner"))owner=n.getUUID("SettlementRaidOwner");
        retreatTo=n.contains("RaidRetreat")?BlockPos.of(n.getLong("RaidRetreat")):null;
        stolenFrom=n.contains("RaidStock")?BlockPos.of(n.getLong("RaidStock")):null;
        loot=ItemStack.of(n.getCompound("RaidLoot"));setCanJoinRaid(false);
    }
    private void escape(SettlementData.Village v){
        v.raid.stolen+=loot.getCount();loot=ItemStack.EMPTY;v.raid.members.remove(getUUID());
        if(level instanceof ServerLevel l)SettlementData.get(l).setDirty();
        discard();
    }
    private class Escape extends Goal {
        private long next;
        Escape(){setFlags(EnumSet.of(Flag.MOVE));}
        @Override public boolean canUse(){return retreatTo!=null&&!loot.isEmpty()&&running();}
        @Override public boolean canContinueToUse(){return canUse();}
        @Override public void tick(){
            if(!(level instanceof ServerLevel l))return;
            setTarget(null);
            if(distanceToSqr(Vec3.atBottomCenterOf(retreatTo))<4){escape(village());return;}
            if(l.getGameTime()>=next){
                next=l.getGameTime()+28;
                if(l.hasChunkAt(retreatTo))getNavigation().moveTo(retreatTo.getX()+.5,retreatTo.getY(),retreatTo.getZ()+.5,1.18);
            }
        }
        @Override public void stop(){getNavigation().stop();}
    }
    private class Loot extends Goal {
        private BlockPos box;
        private long next,until;
        private final HashMap<BlockPos,Long> blocked=new HashMap<>();
        Loot(){setFlags(EnumSet.of(Flag.MOVE));}
        @Override public boolean canUse(){
            if(!(level instanceof ServerLevel l)||!running()||!loot.isEmpty()||l.getGameTime()<next||getTarget()!=null)return false;
            var v=village();long now=l.getGameTime();next=now+45;blocked.values().removeIf(t->t<=now);
            var positions=Stocks.available(l,v);
            positions.sort(Comparator.comparingDouble(p->p.distSqr(blockPosition())));
            for(var p:positions){
                if(p.distSqr(blockPosition())>625||blocked.containsKey(p))continue;
                if(!stealable(l,v,p)){blocked.put(p,now+120);continue;}
                if(visible(l,p)||pathToStock(l,v,p)!=null){box=p;until=now+200;return true;}
                blocked.put(p,now+120);
            }
            return false;
        }
        @Override public boolean canContinueToUse(){return box!=null&&loot.isEmpty()&&running()&&getTarget()==null&&level.getGameTime()<until;}
        @Override public void start(){
            if(!(level instanceof ServerLevel l)||box==null||visible(l,box))return;
            var path=pathToStock(l,village(),box);if(path!=null)getNavigation().moveTo(path,1);
        }
        @Override public void tick(){
            if(!(level instanceof ServerLevel l)||box==null)return;
            var v=village();
            if(!visible(l,box)){if(getNavigation().isDone())stop();return;}
            if(stealable(l,v,box)&&ForgeEventFactory.getMobGriefingEvent(l,SettlementRaider.this)){
                var c=Stocks.at(l,v,box);
                int start=Math.floorMod(getUUID().hashCode(),c.getContainerSize());
                for(int i=0;i<c.getContainerSize();i++){
                    int slot=(i+start)%c.getContainerSize();
                    if(ordinary(c.getItem(slot))){
                        loot=c.removeItem(slot,Math.min(4,c.getItem(slot).getCount()));
                        if(!loot.isEmpty()){stolenFrom=box; c.setChanged();swing(net.minecraft.world.InteractionHand.MAIN_HAND);}
                        break;
                    }
                }
            }
            stop();
        }
        @Override public void stop(){if(box!=null)blocked.put(box,level.getGameTime()+120);box=null;getNavigation().stop();}
        private boolean ordinary(ItemStack item){return !item.isEmpty()&&!item.hasTag();}
        private boolean stealable(ServerLevel l,SettlementData.Village v,BlockPos p){
            if(v==null||!Stocks.registered(l,v,p)||SettlementData.get(l).stockIsTaken(l,p,owner))return false;
            if(!(l.getBlockEntity(p) instanceof BaseContainerBlockEntity be)||be.saveWithoutMetadata().contains("Lock",8))return false;
            var mate=SettlementData.otherChest(l,p);
            if(!mate.equals(p)&&(!(l.getBlockEntity(mate) instanceof BaseContainerBlockEntity other)||other.saveWithoutMetadata().contains("Lock",8)))return false;
            var c=Stocks.at(l,v,p);if(c==null)return false;
            for(int i=0;i<c.getContainerSize();i++)if(ordinary(c.getItem(i)))return true;
            return false;
        }
        private boolean ray(ServerLevel l,Vec3 eye,BlockPos chest){
            var hit=l.clip(new ClipContext(eye,Vec3.atCenterOf(chest),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,SettlementRaider.this));
            return hit.getType()==HitResult.Type.MISS||hit.getBlockPos().equals(chest)||hit.getBlockPos().equals(SettlementData.otherChest(l,chest));
        }
        private boolean visible(ServerLevel l,BlockPos chest){
            if(distanceToSqr(Vec3.atCenterOf(chest))<=10&&ray(l,getEyePosition(),chest))return true;
            var mate=SettlementData.otherChest(l,chest);
            return !mate.equals(chest)&&distanceToSqr(Vec3.atCenterOf(mate))<=10&&ray(l,getEyePosition(),mate);
        }
        private net.minecraft.world.level.pathfinder.Path pathToStock(ServerLevel l,SettlementData.Village v,BlockPos chest){
            var options=new HashSet<BlockPos>();
            for(var half:List.of(chest,SettlementData.otherChest(l,chest)))for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int y=-1;y<=1;y++){
                if(x*x+z*z>5||x==0&&z==0)continue;var at=half.offset(x,y,z);
                if(Defense.safeTile(l,v,at)&&ray(l,Vec3.atBottomCenterOf(at).add(0,getEyeHeight(),0),half))options.add(at);
            }
            if(options.isEmpty())return null;
            var path=getNavigation().createPath(options,0);return path!=null&&path.canReach()?path:null;
        }
    }
    private class Advance extends Goal {
        private long next;
        Advance(){setFlags(java.util.EnumSet.of(Flag.MOVE));}
        @Override public boolean canUse(){return getTarget()==null&&running();}
        @Override public boolean canContinueToUse(){return canUse();}
        @Override public void tick(){
            if(!(level instanceof ServerLevel l)||l.getGameTime()<next)return;
            next=l.getGameTime()+30;
            var v=village();
            if(v==null||!l.hasChunkAt(v.bell)||!getNavigation().isDone())return;
            var at=blockPosition();var bell=v.bell;
            var towards=new Vec3(bell.getX()-at.getX(),0,bell.getZ()-at.getZ());
            double distance=towards.length();if(distance<3)return;
            towards=towards.scale(1/distance);
            var side=new Vec3(-towards.z,0,towards.x);
            // The navigation search has a short range. Move through reachable
            // waypoints toward the bell instead of requiring a path across the whole colony.
            for(int advance:new int[]{12,7,3}){
                var options=new java.util.HashSet<BlockPos>();
                for(int shift:new int[]{0,-3,3,-6,6,-9,9}){
                    var center=Vec3.atBottomCenterOf(at).add(towards.scale(Math.min(distance-1,advance))).add(side.scale(shift));
                    var waypoint=new BlockPos(center);
                    var surface=SettlementRaids.surface(l,v,waypoint.getX(),waypoint.getZ());
                    if(surface!=null&&surface.distSqr(bell)<at.distSqr(bell))options.add(surface);
                    for(int dy:new int[]{0,1,-1,2,-2}){
                        var p=waypoint.offset(0,dy,0);
                        if(Defense.safeTile(l,v,p)&&!WorkerGroundNavigation.blockedFoot(l,p)&&p.distSqr(bell)<at.distSqr(bell))options.add(p);
                    }
                }
                if(options.isEmpty())continue;
                var path=getNavigation().createPath(options,0);
                if(path!=null&&path.canReach()&&getNavigation().moveTo(path,.96))return;
            }
        }
        @Override public void stop(){getNavigation().stop();}
    }
}
