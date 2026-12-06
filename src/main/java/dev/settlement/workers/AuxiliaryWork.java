package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.storage.loot.*;
import net.minecraft.world.level.storage.loot.parameters.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.ForgeEventFactory;

final class AuxiliaryWork {
    private static final int FIRE_RANGE=16,FIRE_HEIGHT=8;
    private static final Map<ServerLevel,Map<Long,Claim>> FIRES=new WeakHashMap<>();
    private record Claim(UUID worker,long expires){}
    private final Worker w;
    private final Map<Long,Long> blocked=new HashMap<>();
    private BlockPos fire,stand;
    private long checkAt,until,readyAt;
    private final Fishing fishing;
    AuxiliaryWork(Worker worker){w=worker;fishing=new Fishing(worker);}
    boolean active(){return fire!=null||fishing.active();}
    WorkPriorities.Kind discipline(){return fire!=null?WorkPriorities.Kind.FIRE:fishing.active()?WorkPriorities.Kind.FISH:null;}
    boolean startFishing(ServerLevel l,SettlementData.Village v,long now){return !active()&&fishing.start(l,v,now);}
    void save(CompoundTag n){fishing.save(n);}
    void load(CompoundTag n){fishing.load(n);}
    void drop(){clear();fishing.drop();}
    void clear(){
        fishing.clear();
        if(fire==null)return;
        if(w.level instanceof ServerLevel l){
            var claims=FIRES.get(l);
            if(claims!=null){var c=claims.get(fire.asLong());if(c!=null&&c.worker.equals(w.getUUID()))claims.remove(fire.asLong());}
        }
        fire=stand=null;until=readyAt=0;w.stopPath();
    }
    private static boolean flame(BlockState state){return state.is(Blocks.FIRE)||state.is(Blocks.SOUL_FIRE);}
    private static boolean territory(ServerLevel l,SettlementData.Village own,BlockPos p){
        if(!own.contains(p)||!l.hasChunkAt(p)||l.isOutsideBuildHeight(p)||!l.getWorldBorder().isWithinBounds(p))return false;
        double distance=own.bell.distSqr(p);
        for(var site:SettlementData.get(l).villages.values())
            if(site!=own&&!site.bellPacked&&site.contains(p)&&site.bell.distSqr(p)<=distance)return false;
        return true;
    }
    private List<BlockPos> scan(ServerLevel l,SettlementData.Village v,long now){
        var from=w.blockPosition();
        int x0=Math.max(v.minX(),from.getX()-FIRE_RANGE),x1=Math.min(v.minX()+v.size()-1,from.getX()+FIRE_RANGE);
        int z0=Math.max(v.minZ(),from.getZ()-FIRE_RANGE),z1=Math.min(v.minZ()+v.size()-1,from.getZ()+FIRE_RANGE);
        int y0=Math.max(l.getMinBuildHeight(),from.getY()-FIRE_HEIGHT),y1=Math.min(l.getMaxBuildHeight()-1,from.getY()+FIRE_HEIGHT);
        Comparator<BlockPos> nearest=Comparator.comparingDouble(p->p.distSqr(from));
        var found=new PriorityQueue<BlockPos>(nearest.reversed());
        var claims=FIRES.computeIfAbsent(l,x->new HashMap<>());
        claims.values().removeIf(c->c.expires<=now);
        blocked.values().removeIf(t->t<=now);
        if(x0>x1||z0>z1||y0>y1)return List.of();
        for(int cx=x0>>4;cx<=x1>>4;cx++)for(int cz=z0>>4;cz<=z1>>4;cz++){
            var chunk=l.getChunkSource().getChunkNow(cx,cz);if(chunk==null)continue;
            for(int sy=y0>>4;sy<=y1>>4;sy++){
                var section=chunk.getSection(l.getSectionIndexFromSectionY(sy));
                if(!section.maybeHas(AuxiliaryWork::flame))continue;
                for(int y=Math.max(y0,sy<<4);y<=Math.min(y1,(sy<<4)+15);y++)
                    for(int x=Math.max(x0,cx<<4);x<=Math.min(x1,(cx<<4)+15);x++)
                        for(int z=Math.max(z0,cz<<4);z<=Math.min(z1,(cz<<4)+15);z++){
                            if(!flame(section.getBlockState(x&15,y&15,z&15)))continue;
                            var p=new BlockPos(x,y,z);long key=p.asLong();
                            if(!claims.containsKey(key)&&!blocked.containsKey(key)&&territory(l,v,p)){
                                if(found.size()<8)found.add(p);
                                else if(nearest.compare(p,found.peek())<0){found.poll();found.add(p);}
                            }
                        }
            }
        }
        return found.stream().sorted(nearest).toList();
    }
    boolean startFire(ServerLevel l,SettlementData.Village v,long now){
        if(active()||now<checkAt)return false;
        checkAt=now+50+w.getRandom().nextInt(30);
        if(!ForgeEventFactory.getMobGriefingEvent(l,w))return false;
        var found=scan(l,v,now);
        for(var at:found.subList(0,Math.min(8,found.size()))){
            var stops=new HashSet<BlockPos>();
            for(var side:Direction.Plane.HORIZONTAL)for(int distance=1;distance<=2;distance++)for(int y:new int[]{0,-1,1}){
                var p=at.relative(side,distance).offset(0,y,0);
                if(Defense.safeTile(l,v,p)&&!WorkerGroundNavigation.blockedFoot(l,p)
                    &&WorkNavigation.visible(l,w,Vec3.atBottomCenterOf(p).add(0,w.getEyeHeight(),0),at,false))stops.add(p);
            }
            var near=stops.stream().filter(p->w.distanceToSqr(Vec3.atBottomCenterOf(p))<=1.05).findFirst().orElse(null);
            var path=near==null&&!stops.isEmpty()?w.getNavigation().createPath(stops,0):null;
            if(near==null&&(path==null||!path.canReach())){blocked.put(at.asLong(),now+150);continue;}
            w.stopPath();
            if(path!=null&&!w.getNavigation().moveTo(path,1)){blocked.put(at.asLong(),now+150);continue;}
            fire=at;stand=near==null?path.getTarget():near;until=now+Worker.travelBudget(path,130);
            FIRES.get(l).put(at.asLong(),new Claim(w.getUUID(),until+15));
            w.workState("fire_fighting");return true;
        }
        return false;
    }
    void tick(ServerLevel l,SettlementData.Village v,long now){
        if(fishing.active()){fishing.tick(l,v,now);return;}
        if(fire==null)return;
        if(!territory(l,v,fire)||!flame(l.getBlockState(fire))){finish(now,false);return;}
        if(now>=until||!Defense.safeTile(l,v,stand)){finish(now,true);return;}
        if(w.distanceToSqr(Vec3.atBottomCenterOf(stand))>1.3){
            if(w.getNavigation().isDone())finish(now,true);
            return;
        }
        if(!WorkNavigation.visible(l,w,w.getEyePosition(),fire,false)){finish(now,true);return;}
        w.getNavigation().stop();
        w.getLookControl().setLookAt(fire.getX()+.5,fire.getY()+.55,fire.getZ()+.5);
        if(readyAt==0){readyAt=now+8;w.swing(InteractionHand.MAIN_HAND);return;}
        if(now<readyAt)return;
        if(!ForgeEventFactory.getMobGriefingEvent(l,w)
            ||ForgeHooks.onBlockBreakEvent(l,GameType.SURVIVAL,FakePlayerFactory.getMinecraft(l),fire)==-1){finish(now,true);return;}
        if(flame(l.getBlockState(fire))&&l.removeBlock(fire,false)){
            l.playSound(null,fire,SoundEvents.FIRE_EXTINGUISH,SoundSource.BLOCKS,.7f,1);
            w.earn(WorkPriorities.Kind.FIRE);
        }
        finish(now,false);
    }
    private void finish(long now,boolean failed){
        if(failed&&fire!=null)blocked.put(fire.asLong(),now+220);
        clear();checkAt=now+20;w.workState("waiting");w.defer(now+3);
    }
    private static final class Fishing {
        private record Cast(BlockPos water,BlockPos shore,Path path,int zoneId){}
        private final Worker w;
        private ItemStack rod=ItemStack.EMPTY;
        private Cast cast;
        private BlockPos supply;
        private long searchAt,endsAt,bite;
        Fishing(Worker w){this.w=w;}
        boolean active(){return cast!=null;}
        void clear(){if(active()){cast=null;supply=null;bite=endsAt=0;w.stopPath();}}
        void save(CompoundTag n){if(!rod.isEmpty())n.put("FishingRod",rod.save(new CompoundTag()));}
        void load(CompoundTag n){var r=ItemStack.of(n.getCompound("FishingRod"));rod=isRod(r)?r:ItemStack.EMPTY;}
        void drop(){if(!rod.isEmpty())w.spawnAtLocation(rod);rod=ItemStack.EMPTY;}
        private static boolean isRod(ItemStack s){return !s.isEmpty()&&s.getItem() instanceof FishingRodItem&&s.getDamageValue()<s.getMaxDamage();}
        private static int rodSlot(Container c){
            if(c==null)return -1;
            for(int i=0;i<c.getContainerSize();i++)if(isRod(c.getItem(i)))return i;
            return -1;
        }
        private static boolean water(ServerLevel l,SettlementData.Village v,BlockPos p){
            if(!v.workZones.contains(WorkZones.Kind.FISH,p)||!territory(l,v,p)||!l.hasChunkAt(p.above())||l.isOutsideBuildHeight(p.above()))return false;
            var fluid=l.getFluidState(p);
            return fluid.is(FluidTags.WATER)&&fluid.isSource()&&l.getFluidState(p.above()).isEmpty()
                &&l.getBlockState(p).getCollisionShape(l,p).isEmpty()
                &&l.getBlockState(p.above()).getCollisionShape(l,p.above()).isEmpty();
        }
        private static boolean openWater(ServerLevel l,BlockPos at){
            // Vanilla's two lower source-water layers and two upper air/lily layers.
            for(var p:BlockPos.betweenClosed(at.offset(-2,-1,-2),at.offset(2,2,2))){
                if(!l.hasChunkAt(p)||l.isOutsideBuildHeight(p))return false;
                var s=l.getBlockState(p);var f=s.getFluidState();
                if(p.getY()<=at.getY()){
                    if(!f.is(FluidTags.WATER)||!f.isSource()||!s.getCollisionShape(l,p).isEmpty())return false;
                }else if(!s.isAir()&&!s.is(Blocks.LILY_PAD))return false;
            }
            return true;
        }
        private boolean atBank(BlockPos p){return w.distanceToSqr(Vec3.atBottomCenterOf(p))<=1.05;}
        private Cast pick(ServerLevel l,SettlementData.Village v,int committedZone){
            var from=w.blockPosition();
            Comparator<BlockPos> nearest=Comparator.comparingDouble(p->p.distSqr(from));
            var waters=new PriorityQueue<BlockPos>(nearest.reversed());
            var found=new HashMap<BlockPos,Integer>();
            var areas=v.workZones.positions(WorkZones.Kind.FISH);
            for(var area:areas){
                if(committedZone==0?WorkZones.thresholdReached(l,v,area):area.id()!=committedZone)continue;
                var lo=area.low();var hi=area.high();
                int cy=lo.getY();
                for(int x=lo.getX();x<=hi.getX();x++)for(int z=lo.getZ();z<=hi.getZ();z++){
                    if(!l.hasChunk(x>>4,z>>4))continue;
                    int surface=l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,x,z)-1;
                    // The marker layer covers caves and artificial ponds; surface water is also valid.
                    for(int offset=0;offset<=5;offset++){
                        int y=offset==0?surface:cy+switch(offset){case 1->0;case 2->-1;case 3->1;case 4->-2;default->2;};
                        var p=new BlockPos(x,y,z);
                        if(l.isOutsideBuildHeight(p)||!l.getFluidState(p).is(FluidTags.WATER)||!water(l,v,p)||found.putIfAbsent(p,area.id())!=null)continue;
                        if(waters.size()<18)waters.add(p);
                        else if(nearest.compare(p,waters.peek())<0){waters.poll();waters.add(p);}
                    }
                }
            }
            for(var at:waters.stream().sorted(nearest).toList()){
                var spots=new HashSet<BlockPos>();
                for(var side:Direction.Plane.HORIZONTAL)for(int d=1;d<=2;d++)for(int y:new int[]{0,1,-1}){
                    var p=at.relative(side,d).offset(0,y,0);
                    if(Defense.safeTile(l,v,p)&&!WorkerGroundNavigation.blockedFoot(l,p)
                        &&WorkNavigation.visible(l,w,Vec3.atBottomCenterOf(p).add(0,w.getEyeHeight(),0),at,false))spots.add(p);
                }
                var near=spots.stream().filter(this::atBank).findFirst().orElse(null);
                if(near!=null)return new Cast(at,near,null,found.get(at));
                if(!spots.isEmpty()){
                    var path=w.getNavigation().createPath(spots,0);
                    if(path!=null&&path.canReach())return new Cast(at,path.getTarget(),path,found.get(at));
                }
            }
            return null;
        }
        boolean start(ServerLevel l,SettlementData.Village v,long now){
            if(now<searchAt||v.workZones.positions(WorkZones.Kind.FISH).isEmpty())return false;
            searchAt=now+120+w.getRandom().nextInt(80);
            if(!w.canCarryAll(List.of(new ItemStack(Items.COD)))||Stocks.available(l,v).isEmpty())return false;
            if(rod.isEmpty()){
                supply=Stocks.pick(l,v,w.blockPosition(),c->rodSlot(c)>=0,Set.of());
                if(supply==null)return false;
            }
            cast=pick(l,v,0);
            if(cast==null){supply=null;return false;}
            w.stopPath();
            if(supply!=null){w.workState("fishing_rod");endsAt=now+600;return true;}
            return walk(now);
        }
        private boolean walk(long now){
            w.stopPath();bite=0;endsAt=now+Worker.travelBudget(cast.path,130);
            if(cast.path!=null&&!w.getNavigation().moveTo(cast.path,1)){clear();return false;}
            w.workState("fishing_walk");return true;
        }
        void tick(ServerLevel l,SettlementData.Village v,long now){
            var area=v.workZones.get(cast.zoneId);
            if(v.wartime||area==null||area.kind()!=WorkZones.Kind.FISH||!area.containsXZ(cast.water)){clear();return;}
            if(supply!=null){
                var c=Stocks.at(l,v,supply);
                if(c==null||!Stocks.registered(l,v,supply)||rodSlot(c)<0||now>=endsAt){finish(now,false);return;}
                if(!w.reach(l,supply,now,false)){
                    if(w.travelExpired(now))finish(now,false);
                    return;
                }
                int slot=rodSlot(c);
                if(slot<0){finish(now,false);return;}
                rod=c.removeItem(slot,1);c.setChanged();
                w.stopPath();supply=null;cast=pick(l,v,cast.zoneId);
                if(cast==null){finish(now,false);return;}
                if(!walk(now))finish(now,false);
                return;
            }
            if(now>=endsAt||!water(l,v,cast.water)||!Defense.safeTile(l,v,cast.shore)){finish(now,false);return;}
            if(bite==0){
                if(!atBank(cast.shore)){if(w.getNavigation().isDone())finish(now,false);return;}
                if(!WorkNavigation.visible(l,w,w.getEyePosition(),cast.water,false)){finish(now,false);return;}
                w.stopPath();w.swing(InteractionHand.MAIN_HAND);w.workState("fishing_wait");
                int lure=EnchantmentHelper.getItemEnchantmentLevel(Enchantments.FISHING_SPEED,rod);
                bite=now+Math.max(55,125+w.getRandom().nextInt(150)-25*lure);endsAt=bite+30;return;
            }
            w.getLookControl().setLookAt(cast.water.getX()+.5,cast.water.getY()+.8,cast.water.getZ()+.5);
            if(now<bite)return;
            if(!atBank(cast.shore)||!WorkNavigation.visible(l,w,w.getEyePosition(),cast.water,false)||!isRod(rod)){finish(now,false);return;}
            var ctx=new LootContext.Builder(l).withRandom(w.getRandom()).withParameter(LootContextParams.ORIGIN,Vec3.atCenterOf(cast.water))
                .withParameter(LootContextParams.TOOL,rod)
                .withLuck(EnchantmentHelper.getItemEnchantmentLevel(Enchantments.FISHING_LUCK,rod));
            // The vanilla treasure entry checks for an open-water FishHook entity; this
            // temporary context is never spawned/ticked, and only allowed over real open water.
            var hook=openWater(l,cast.water)?EntityType.FISHING_BOBBER.create(l):null;
            ctx.withParameter(LootContextParams.THIS_ENTITY,hook==null?w:hook);
            var loot=l.getServer().getLootTables().get(BuiltInLootTables.FISHING)
                .getRandomItems(ctx.create(LootContextParamSets.FISHING));
            boolean caught=w.canCarryAll(loot)&&loot.stream().anyMatch(stack->!stack.isEmpty());
            if(caught)for(var stack:loot)if(!stack.isEmpty())w.stash(stack);
            if(caught)w.earn(WorkPriorities.Kind.FISH);
            w.swing(InteractionHand.MAIN_HAND);
            if(rod.hurt(1,w.getRandom(),null))rod=ItemStack.EMPTY;
            finish(now,caught);
        }
        private void finish(long now,boolean caught){clear();searchAt=now+(caught?70:140);w.workState(caught?"carry":"waiting");w.defer(now+3);}
    }
}
