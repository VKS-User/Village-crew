package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.util.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=SettlementMod.ID)
public final class RescueCamps {
    private static final String MARK="SettlementRescueOwner";
    private static final long FIRST=6000,RETRY=1200,COOLDOWN=24000;
    static final class State {
        long due,expires;
        int captiveMissing;
        BlockPos at;
        UUID captive;
        final Map<UUID,BlockPos> guards=new LinkedHashMap<>();
        final Map<UUID,Integer> missing=new HashMap<>();
        State(long due){this.due=due;}
        boolean active(){return captive!=null&&at!=null;}
        CompoundTag save(){
            var n=new CompoundTag();n.putLong("Due",due);n.putLong("Expires",expires);
            if(active()){n.putLong("At",at.asLong());n.putUUID("Captive",captive);}
            var list=new ListTag();guards.forEach((id,pos)->{var t=new CompoundTag();t.putUUID("Id",id);t.putLong("At",pos.asLong());list.add(t);});
            n.put("Guards",list);return n;
        }
        static State load(CompoundTag n){
            var s=new State(n.getLong("Due"));s.expires=n.getLong("Expires");
            if(n.hasUUID("Captive")&&n.contains("At",Tag.TAG_LONG)){s.at=BlockPos.of(n.getLong("At"));s.captive=n.getUUID("Captive");}
            if(s.active())for(var raw:n.getList("Guards",Tag.TAG_COMPOUND)){
                var t=(CompoundTag)raw;if(t.hasUUID("Id")&&s.guards.size()<2)s.guards.put(t.getUUID("Id"),BlockPos.of(t.getLong("At")));
            }
            return s;
        }
    }
    static final class Data extends SavedData {
        final Map<UUID,State> states=new HashMap<>();
        static Data get(ServerLevel l){return l.getDataStorage().computeIfAbsent(Data::load,Data::new,"settlementworkers_rescue");}
        static Data load(CompoundTag n){
            var d=new Data();for(var raw:n.getList("Camps",Tag.TAG_COMPOUND)){
                var t=(CompoundTag)raw;if(t.hasUUID("Owner"))d.states.put(t.getUUID("Owner"),State.load(t));
            }return d;
        }
        @Override public CompoundTag save(CompoundTag n){
            var list=new ListTag();states.forEach((id,s)->{var t=s.save();t.putUUID("Owner",id);list.add(t);});n.put("Camps",list);return n;
        }
    }
    static int workers(ServerLevel l,UUID owner){
        int count=0;for(var dimension:l.getServer().getAllLevels())count+=SettlementData.get(dimension).countWorkers(owner);return count;
    }
    private static boolean bell(ServerLevel l,SettlementData.Village v){return v!=null&&l.hasChunkAt(v.bell)&&l.getBlockState(v.bell).is(Blocks.BELL);}
    private static boolean room(ServerLevel l,BlockPos p,boolean grass){
        if(!l.isPositionEntityTicking(p)||!l.hasChunkAt(p)||!l.getWorldBorder().isWithinBounds(p)||l.isOutsideBuildHeight(p.above()))return false;
        var block=l.getBlockState(p);
        return (block.isAir()||grass&&(block.is(Blocks.GRASS)||block.is(Blocks.FERN)||block.is(Blocks.DEAD_BUSH)))
            &&l.getBlockState(p.above()).isAir()&&l.getBlockState(p.below()).isFaceSturdy(l,p.below(),Direction.UP);
    }
    private static boolean natural(ServerLevel l,BlockPos p){
        if(!room(l,p,true))return false;
        var b=l.getBlockState(p.below());return b.is(Blocks.GRASS_BLOCK)||b.is(Blocks.DIRT)||b.is(Blocks.SAND)||b.is(Blocks.SNOW_BLOCK)||b.is(Blocks.COARSE_DIRT);
    }
    private static boolean site(ServerLevel l,BlockPos center){
        for(int x=-2;x<=2;x++)for(int z=-1;z<=1;z++)if(!natural(l,center.offset(x,0,z)))return false;
        return l.getEntitiesOfClass(LivingEntity.class,new AABB(center).inflate(2.6,1,1.8),LivingEntity::isAlive).isEmpty();
    }
    static BlockPos find(ServerLevel l,SettlementData d,SettlementData.Village v){
        int first=l.random.nextInt(4);
        for(int i=0;i<4;i++){
            var dir=Direction.from2DDataValue((first+i)&3);
            int x=dir==Direction.WEST?v.minX():dir==Direction.EAST?v.minX()+v.size()-1:v.bell.getX();
            int z=dir==Direction.NORTH?v.minZ():dir==Direction.SOUTH?v.minZ()+v.size()-1:v.bell.getZ();
            for(int gap:new int[]{7,13,20})for(int off:new int[]{0,6,-6,12,-12,18,-18}){
                var p=new BlockPos(x+dir.getStepX()*gap-dir.getStepZ()*off,v.bell.getY(),z+dir.getStepZ()*gap+dir.getStepX()*off);
                if(!l.isPositionEntityTicking(p)||!l.hasChunkAt(p))continue;
                var at=p.atY(l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,p.getX(),p.getZ()));
                if(Math.abs(at.getY()-v.bell.getY())<=19&&site(l,at)
                    &&d.villages.values().stream().noneMatch(k->k.contains(at.offset(3,0,3))||k.contains(at.offset(-3,0,3))||k.contains(at.offset(3,0,-3))||k.contains(at.offset(-3,0,-3))))
                    return at;
            }
        }
        return null;
    }
    static boolean start(ServerLevel l,Data data,UUID owner,BlockPos at,boolean guarded){
        if(at==null||!site(l,at))return false;
        var s=data.states.computeIfAbsent(owner,k->new State(l.getGameTime()+RETRY));if(s.active())return false;
        var captive=EntityType.VILLAGER.create(l);if(captive==null)return false;
        captive.setInvulnerable(true);captive.setNoAi(true);captive.setPersistenceRequired();
        captive.setCustomName(Component.translatable(SettlementMod.PREFIX+"rescue_captive"));captive.setCustomNameVisible(true);place(captive,owner,at);
        var guards=new ArrayList<Pillager>();
        if(guarded&&l.getDifficulty()!=Difficulty.PEACEFUL)for(int j:new int[]{-2,2}){
            var g=SettlementMod.GUARD.get().create(l);if(g==null)return false;
            g.setCanJoinRaid(false);g.setPersistenceRequired();g.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.CROSSBOW));
            place(g,owner,at.offset(j,0,0));guards.add(g);
        }
        var previous=new LinkedHashMap<BlockPos,net.minecraft.world.level.block.state.BlockState>();
        var newBlocks=new LinkedHashMap<BlockPos,net.minecraft.world.level.block.state.BlockState>();
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)if(x!=0||z!=0){
            var p=at.offset(x,0,z);
            var prior=l.getBlockState(p);
            if(!prior.isAir())return false; // do not clear a site somebody has planted
            previous.put(p,prior);
            var fence=Blocks.OAK_FENCE.defaultBlockState().setValue(CrossCollisionBlock.EAST,x<1&&z!=0)
                .setValue(CrossCollisionBlock.WEST,x>-1&&z!=0).setValue(CrossCollisionBlock.NORTH,z>-1&&x!=0)
                .setValue(CrossCollisionBlock.SOUTH,z<1&&x!=0);
            newBlocks.put(p,x==0&&z==-1?Blocks.OAK_FENCE_GATE.defaultBlockState():fence);
        }
        var snapshots=newBlocks.keySet().stream().map(p->BlockSnapshot.create(l.dimension(),l,p)).toList();
        if(net.minecraftforge.event.ForgeEventFactory.onMultiBlockPlace(FakePlayerFactory.getMinecraft(l),snapshots,Direction.UP))return false;
        if(!l.noCollision(captive)||guards.stream().anyMatch(g->!l.noCollision(g)))return false;
        s.at=at;s.captive=captive.getUUID();s.expires=l.getGameTime()+72000;
        guards.forEach(g->s.guards.put(g.getUUID(),g.blockPosition()));
        var placed=new ArrayList<BlockPos>();boolean failed=false;
        for(var e:newBlocks.entrySet()){
            if(!l.getBlockState(e.getKey()).equals(previous.get(e.getKey()))||!l.setBlock(e.getKey(),e.getValue(),18)){failed=true;break;}
            placed.add(e.getKey());
        }
        if(!failed&&!l.addFreshEntity(captive))failed=true;
        if(!failed)for(var g:guards)if(!l.addFreshEntity(g)){failed=true;break;}
        if(failed){captive.discard();guards.forEach(Entity::discard);placed.forEach(p->l.setBlockAndUpdate(p,previous.get(p)));reset(l,data,s);return false;}
        data.setDirty();return true;
    }
    private static void place(Entity e,UUID owner,BlockPos p){e.getPersistentData().putUUID(MARK,owner);e.moveTo(p.getX()+.5,p.getY(),p.getZ()+.5,0,0);}
    private static UUID marked(Entity e){return e.getPersistentData().hasUUID(MARK)?e.getPersistentData().getUUID(MARK):null;}
    static boolean guardsCanTarget(Pillager guard,Player player){
        if(!(guard.level instanceof ServerLevel l))return false;
        var owner=marked(guard);if(owner==null||!owner.equals(player.getUUID()))return false;
        var s=Data.get(l).states.get(owner);return s!=null&&s.active()&&s.guards.containsKey(guard.getUUID())
            &&s.at.distSqr(player.blockPosition())<=256&&s.at.distSqr(guard.blockPosition())<=256;
    }
    private static void reset(ServerLevel l,Data d,State s){
        if(s.captive!=null&&l.getEntity(s.captive) instanceof Villager captive)captive.discard();
        s.guards.keySet().forEach(id->{if(l.getEntity(id) instanceof Pillager g)g.discard();});
        s.at=null;s.captive=null;s.captiveMissing=0;s.guards.clear();s.missing.clear();s.due=l.getGameTime()+COOLDOWN;d.setDirty();
    }
    static String recruit(ServerLevel l,SettlementData settlements,Data data,UUID owner,UUID target){
        var s=data.states.get(owner);var v=settlements.get(owner);
        if(s==null||!s.active()||!target.equals(s.captive)||!(l.getEntity(target) instanceof Villager c)||!c.isAlive())return "rescue_no_claim";
        if(!s.guards.isEmpty())return "rescue_guards";
        if(!bell(l,v))return "rescue_no_bell";
        if(workers(l,owner)>=SettlementOptions.residents())return "rescue_full";
        var w=SettlementMod.WORKER.get().create(l);if(w==null)return "rescue_no_space";
        for(int r=1;r<=5;r++)for(int dy:new int[]{0,1,-1,2,-2})for(int dx=-r;dx<=r;dx++)for(int dz=-r;dz<=r;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))!=r)continue;
            var at=v.bell.offset(dx,dy,dz);
            if(!v.contains(at)||!room(l,at,false)||!l.getEntitiesOfClass(LivingEntity.class,new AABB(at),LivingEntity::isAlive).isEmpty())continue;
            w.setOwner(owner);w.moveTo(at.getX()+.5,at.getY(),at.getZ()+.5,0,0);
            if(!l.noCollision(w)||!l.addFreshEntity(w))continue;
            settlements.add(owner,w.getUUID());
            reset(l,data,s);return null;
        }
        return "rescue_no_space";
    }
    static void hint(ServerPlayer p){
        var s=Data.get(p.getLevel()).states.get(p.getUUID());
        if(s!=null&&s.active())SettlementMod.say(p,"rescue_found",s.at.toShortString());
        else SettlementMod.say(p,"rescue_wait");
    }
    @SubscribeEvent public static void onInteract(PlayerInteractEvent.EntityInteract e){
        if(!(e.getEntity() instanceof ServerPlayer p)||!(e.getTarget() instanceof Villager c))return;
        var owner=marked(c);if(owner==null)return;
        e.setCanceled(true);e.setCancellationResult(InteractionResult.SUCCESS);
        if(!p.isAlive()||p.isSpectator()||p.distanceToSqr(c)>25)return;
        var l=p.getLevel();var d=Data.get(l);
        if(!p.getUUID().equals(owner)){SettlementMod.say(p,"rescue_no_claim");return;}
        var s=d.states.get(owner);String result=recruit(l,SettlementData.get(l),d,owner,c.getUUID());
        if("rescue_guards".equals(result))SettlementMod.say(p,result,s==null?0:s.guards.size());
        else SettlementMod.say(p,result==null?"rescue_joined":result);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void onDeath(LivingDeathEvent e){
        if(e.isCanceled()||!(e.getEntity() instanceof Pillager guard)||!(guard.level instanceof ServerLevel l))return;
        var owner=marked(guard);if(owner==null)return;var d=Data.get(l);var s=d.states.get(owner);
        if(s!=null&&s.guards.remove(guard.getUUID())!=null){s.missing.remove(guard.getUUID());d.setDirty();}
    }
    @SubscribeEvent public static void onJoin(EntityJoinLevelEvent e){
        if(!(e.getLevel() instanceof ServerLevel l)||!(e.getEntity() instanceof Villager||e.getEntity() instanceof Pillager))return;
        var owner=marked(e.getEntity());if(owner==null)return;var s=Data.get(l).states.get(owner);var id=e.getEntity().getUUID();
        if(s==null||!s.active()||!id.equals(s.captive)&&!s.guards.containsKey(id))e.setCanceled(true);
    }
    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.level instanceof ServerLevel l)||l.getGameTime()%80!=0)return;
        var settlements=SettlementData.get(l);var data=Data.get(l);long now=l.getGameTime();
        for(var entry:data.states.entrySet()){
            var s=entry.getValue();if(!s.active())continue;
            var v=settlements.get(entry.getKey());
            if(now>=s.expires||v==null||l.hasChunkAt(v.bell)&&!bell(l,v)){reset(l,data,s);continue;}
            for(var it=s.guards.entrySet().iterator();it.hasNext();){
                var member=it.next();var guard=l.getEntity(member.getKey());
                if(guard instanceof Pillager g&&g.isAlive()){
                    if(l.getDifficulty()==Difficulty.PEACEFUL){g.discard();it.remove();data.setDirty();continue;}
                    if(g.blockPosition().distSqr(s.at)>784){g.setTarget(null);g.getNavigation().moveTo(s.at.getX()+2.5,s.at.getY(),s.at.getZ()+.5,1.0);}
                    if(!g.blockPosition().equals(member.getValue())){member.setValue(g.blockPosition());data.setDirty();}
                    s.missing.remove(member.getKey());
                }else if(guard!=null||l.isPositionEntityTicking(member.getValue())&&s.missing.merge(member.getKey(),1,Integer::sum)>=3){
                    s.missing.remove(member.getKey());it.remove();data.setDirty();
                }else if(!l.isPositionEntityTicking(member.getValue()))s.missing.remove(member.getKey());
            }
            if(l.getEntity(s.captive) instanceof Villager captive&&captive.isAlive())s.captiveMissing=0;
            else if(l.isPositionEntityTicking(s.at)&&++s.captiveMissing>=3)reset(l,data,s);
        }
        for(var p:l.players()){
            var id=p.getUUID();var v=settlements.get(id);
            if(p.isCreative()||p.isSpectator()||!p.isAlive()||!bell(l,v)||v.wartime||!v.contains(p.blockPosition())||workers(l,id)>=SettlementOptions.residents())continue;
            var s=data.states.get(id);
            if(s==null){data.states.put(id,new State(now+FIRST));data.setDirty();continue;}
            if(!s.active()&&now>=s.due){
                var pos=find(l,settlements,v);
                if(start(l,data,id,pos,true))SettlementMod.say(p,"rescue_found",pos.toShortString());
                else{s.due=now+RETRY;data.setDirty();}
            }
        }
    }
}
