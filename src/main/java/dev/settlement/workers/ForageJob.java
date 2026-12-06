package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.ForgeEventFactory;

/** Harvest only deliberately selected foraging resources after checking protections. */
final class ForageJob {
    private static final Map<ServerLevel,Map<BlockPos,Claim>> CLAIMS=new WeakHashMap<>();
    private record Claim(UUID worker,long expires){}
    private final Worker w;
    private final Map<BlockPos,Long> blocked=new HashMap<>();
    private BlockPos target;
    private long searchAt,endsAt,workAt;
    ForageJob(Worker w){this.w=w;}
    boolean active(){return target!=null;}
    void clear(){
        if(!active())return;
        if(w.level instanceof ServerLevel l){
            var claims=CLAIMS.get(l);var claim=claims==null?null:claims.get(target);
            if(claim!=null&&claim.worker.equals(w.getUUID()))claims.remove(target);
        }
        target=null;endsAt=workAt=0;w.stopPath();
    }
    private static boolean allowed(ServerLevel l,SettlementData.Village v,BlockPos p){
        if(!v.contains(p)||!v.workZones.contains(WorkZones.Kind.FORAGE,p)||l.isOutsideBuildHeight(p)
            ||!l.hasChunkAt(p)||!l.isPositionEntityTicking(p)||!l.getWorldBorder().isWithinBounds(p))return false;
        for(var site:SettlementData.get(l).villages.values())
            if(site!=v&&!site.bellPacked&&site.contains(p)&&site.bell.distSqr(p)<=v.bell.distSqr(p))return false;
        return true;
    }
    private static boolean bush(BlockState s){return s.is(Blocks.SWEET_BERRY_BUSH)&&s.getValue(SweetBerryBushBlock.AGE)==3;}
    private static boolean vine(BlockState s){
        return (s.is(Blocks.CAVE_VINES)||s.is(Blocks.CAVE_VINES_PLANT))&&s.getValue(CaveVines.BERRIES);
    }
    private static boolean mushroom(BlockState s){return s.is(Blocks.RED_MUSHROOM)||s.is(Blocks.BROWN_MUSHROOM);}
    private static boolean eligible(WorkZones.Area area,BlockState s){
        return area.option()!=1&&(bush(s)||vine(s))||area.option()!=0&&mushroom(s);
    }
    private static boolean configured(SettlementData.Village v,BlockPos pos,BlockState s){
        return v.workZones.positions(WorkZones.Kind.FORAGE).stream().anyMatch(a->a.containsXZ(pos)&&eligible(a,s));
    }
    private static ItemStack yield(BlockState s,int berryCount){
        return mushroom(s)?new ItemStack(s.getBlock().asItem()):new ItemStack(bush(s)?Items.SWEET_BERRIES:Items.GLOW_BERRIES,bush(s)?berryCount:1);
    }
    private List<BlockPos> targets(ServerLevel l,SettlementData.Village v,Map<BlockPos,Claim> claims){
        var from=w.blockPosition();
        Comparator<BlockPos> nearest=Comparator.comparingDouble(p->p.distSqr(from));
        var found=new PriorityQueue<BlockPos>(nearest.reversed());
        var seen=new HashSet<BlockPos>();
        for(var area:v.workZones.positions(WorkZones.Kind.FORAGE)){
            var lo=area.low();var hi=area.high();
            for(int x=lo.getX();x<=hi.getX();x++)for(int z=lo.getZ();z<=hi.getZ();z++){
                if(!l.hasChunk(x>>4,z>>4))continue;
                int surface=l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
                int marker=lo.getY();
                // Surface bushes plus plants in caves/buildings on the marker layer.
                for(int offset=0;offset<=9;offset++){
                    int y=offset<3?surface+offset-1:marker+offset-6;
                    var p=new BlockPos(x,y,z);
                    if(l.isOutsideBuildHeight(p)||claims.containsKey(p)||blocked.containsKey(p))continue;
                    var state=l.getBlockState(p);
                    if(!eligible(area,state)||!allowed(l,v,p)||!seen.add(p))continue;
                    if(found.size()<12)found.add(p);
                    else if(nearest.compare(p,found.peek())<0){found.poll();found.add(p);}
                }
            }
        }
        return found.stream().sorted(nearest).toList();
    }
    boolean start(ServerLevel l,SettlementData.Village v,long now){
        if(active()||v.wartime||now<searchAt||v.workZones.positions(WorkZones.Kind.FORAGE).isEmpty())return false;
        searchAt=now+100+w.getRandom().nextInt(40);
        if(!ForgeEventFactory.getMobGriefingEvent(l,w))return false;
        var claims=CLAIMS.computeIfAbsent(l,x->new HashMap<>());
        claims.values().removeIf(c->c.expires<=now);
        blocked.values().removeIf(t->t<=now);
        for(var p:targets(l,v,claims)){
            var sample=ForageJob.yield(l.getBlockState(p),3);
            if(!w.canCarryAll(List.of(sample)))continue;
            var path=w.pathTo(l,p,false);
            if(path==null&&!w.adjacent(p,false)){blocked.put(p,now+240);continue;}
            target=p;endsAt=now+Worker.travelBudget(path,130);
            claims.put(p,new Claim(w.getUUID(),endsAt+10));
            w.stopPath();w.workState("forage_walk");return true;
        }
        return false;
    }
    void tick(ServerLevel l,SettlementData.Village v,long now){
        if(!active())return;
        var claims=CLAIMS.get(l);var claim=claims==null?null:claims.get(target);
        if(v.wartime||!allowed(l,v,target)||claim==null||!w.getUUID().equals(claim.worker)){finish(now,false);return;}
        if(now>=endsAt){finish(now,true);return;}
        var current=l.getBlockState(target);boolean berryBush=bush(current);
        if(!configured(v,target,current)){finish(now,false);return;}
        if(!w.reach(l,target,now,false)){if(w.travelExpired(now))finish(now,true);return;}
        if(workAt==0){workAt=now+10;w.workState("forage_pick");w.swing(InteractionHand.MAIN_HAND);return;}
        if(now<workAt)return;
        var yield=ForageJob.yield(current,2+w.getRandom().nextInt(2));
        if(!w.canCarryAll(List.of(yield))||!ForgeEventFactory.getMobGriefingEvent(l,w)
            ||ForgeHooks.onBlockBreakEvent(l,GameType.SURVIVAL,FakePlayerFactory.getMinecraft(l),target)==-1
            ||!allowed(l,v,target)||l.getBlockState(target)!=current){finish(now,true);return;}
        if(mushroom(current)){
            if(l.destroyBlock(target,false,w)){w.stash(yield);w.earn(WorkPriorities.Kind.FORAGE);}
            finish(now,false);return;
        }
        var after=berryBush?current.setValue(SweetBerryBushBlock.AGE,1):current.setValue(CaveVines.BERRIES,false);
        if(l.setBlock(target,after,Block.UPDATE_ALL)){
            w.stash(yield);w.earn(WorkPriorities.Kind.FORAGE);
            l.playSound(null,target,berryBush?SoundEvents.SWEET_BERRY_BUSH_PICK_BERRIES:SoundEvents.CAVE_VINES_PICK_BERRIES,
                SoundSource.BLOCKS,.7f,1);
        }
        finish(now,false);
    }
    private void finish(long now,boolean failed){
        if(failed&&target!=null)blocked.put(target,now+220);
        clear();searchAt=now+(failed?65:25);w.workState("waiting");w.defer(now+3);
    }
}
