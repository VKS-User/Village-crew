package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

final class SettlementRaids {
    static final int IDLE=0,WARNING=1,WAVE=2,BREAK=3;
    private static final int DAY=24000, WARN=20*30, WAVE_LIMIT=20*150, INTERVAL=20*20, MAX_MOBS=14;
    record View(boolean enabled,int phase,int wave,int max,int seconds,int enemies){}
    static final View OFF=new View(false,IDLE,0,0,0,0);
    static final class State {
        boolean enabled,test,resumeAfterTest,autoWar;
        int debugWaveSize=2;
        int phase,wave,max,left,spawnTries,stolen;
        final LinkedHashMap<UUID,BlockPos> members=new LinkedHashMap<>();
        final HashMap<UUID,Integer> missingLoaded=new HashMap<>();
        long lastSent;
        CompoundTag save(){
            var n=new CompoundTag();n.putInt("DebugWaveSize",debugWaveSize);n.putBoolean("Enabled",enabled);n.putBoolean("Test",test);n.putBoolean("ResumeAfterTest",resumeAfterTest);
            n.putBoolean("AutoWar",autoWar);n.putInt("Stolen",stolen);n.putInt("Phase",phase);n.putInt("Wave",wave);n.putInt("Max",max);n.putInt("Left",left);n.putInt("SpawnTries",spawnTries);
            var list=new ListTag();members.forEach((id,at)->{var t=new CompoundTag();t.putUUID("Id",id);t.putLong("At",at.asLong());list.add(t);});
            n.put("Enemies",list);return n;
        }
        static State load(CompoundTag n){
            var r=new State();r.debugWaveSize=n.contains("DebugWaveSize")?Math.max(2,Math.min(5,n.getInt("DebugWaveSize"))):2;r.enabled=n.getBoolean("Enabled");r.test=n.getBoolean("Test");r.resumeAfterTest=n.getBoolean("ResumeAfterTest");r.phase=Math.max(IDLE,Math.min(BREAK,n.getInt("Phase")));
            r.autoWar=n.getBoolean("AutoWar");r.stolen=Math.max(0,Math.min(256,n.getInt("Stolen")));
            r.max=Math.max(0,Math.min(3,n.getInt("Max")));r.wave=Math.max(0,Math.min(r.max,n.getInt("Wave")));
            r.left=Math.max(0,Math.min(6*DAY,n.getInt("Left")));r.spawnTries=Math.max(0,Math.min(8,n.getInt("SpawnTries")));
            var list=n.getList("Enemies",Tag.TAG_COMPOUND);
            if(r.enabled&&r.phase==WAVE)for(int i=0;i<Math.min(MAX_MOBS,list.size());i++){
                var tag=list.getCompound(i);if(tag.hasUUID("Id"))r.members.put(tag.getUUID("Id"),BlockPos.of(tag.getLong("At")));
            }
            if(!r.enabled){r.phase=IDLE;r.left=0;r.test=false;r.autoWar=false;}
            return r;
        }
        boolean forcesWar(){return enabled&&(phase==WAVE||phase==BREAK);}
        View view(){return new View(enabled,phase,wave,max,(left+19)/20,members.size());}
    }
    interface Message {void tell(String key,Object... values);}
    static boolean inPlay(ServerLevel l,UUID owner,SettlementData.Village v){
        return v!=null&&v.raid.enabled&&v.raid.phase==WAVE&&l.getDifficulty()!=Difficulty.PEACEFUL
            &&l.hasChunkAt(v.bell)&&l.getBlockState(v.bell).is(Blocks.BELL);
    }
    private static int downtime(ServerLevel l){return DAY*(3+l.random.nextInt(3));}
    static void enable(ServerLevel l,SettlementData d,SettlementData.Village v,boolean on){
        clearRaiders(l,v,true);
        var r=v.raid;if(r.autoWar)v.wartime=false;
        r.autoWar=false;r.enabled=on;r.test=false;r.resumeAfterTest=false;r.phase=IDLE;r.wave=r.max=r.spawnTries=r.stolen=0;r.left=on?downtime(l):0;
        d.setDirty();
    }
    static boolean warn(ServerLevel l,SettlementData d,SettlementData.Village v,boolean test,Message message){
        if(v.raid.phase!=IDLE||l.getDifficulty()==Difficulty.PEACEFUL)return false;
        var r=v.raid;r.resumeAfterTest=r.enabled;r.enabled=true;r.test=test;r.debugWaveSize=2;r.phase=WARNING;r.wave=0;r.spawnTries=0;r.stolen=0;r.autoWar=false;r.left=WARN;
        r.max=test?1:switch(l.getDifficulty()){case EASY->1;case NORMAL->2;case HARD->3;default->1;};
        d.setDirty();message.tell("raid_warning",(r.left+19)/20);return true;
    }
    static void send(ServerPlayer p,SettlementData.Village v){
        SettlementMod.WIRE.send(net.minecraftforge.network.PacketDistributor.PLAYER.with(()->p),v==null?OFF:v.raid.view());
    }
    @SubscribeEvent public static void onLevelTick(TickEvent.LevelTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.level instanceof ServerLevel l)||l.getGameTime()%20!=0)return;
        var d=SettlementData.get(l);
        for(var entry:d.villages.entrySet()){
            var owner=entry.getKey();var v=entry.getValue();var r=v.raid;
            if(!r.enabled||!l.hasChunkAt(v.bell)||!l.isPositionEntityTicking(v.bell))continue;
            var raw=l.getPlayerByUUID(owner);ServerPlayer p=raw instanceof ServerPlayer player?player:null;
            Message message=(k,args)->{if(p!=null)SettlementMod.say(p,k,args);};
            boolean bell=l.getBlockState(v.bell).is(Blocks.BELL);
            if((l.getDifficulty()==Difficulty.PEACEFUL||!bell)&&r.phase!=IDLE){
                finish(l,d,v,message,bell?"raid_peaceful":"raid_abandoned");
                if(p!=null){send(p,v);SettlementMod.workView(p,v);}continue;
            }
            if(!bell||r.phase==IDLE&&(p==null||!p.isAlive()||p.isSpectator()||!v.contains(p.blockPosition())))continue;
            var before=r.view();boolean war=v.wartime;
            boolean defenders=r.phase!=IDLE?!v.workerNumbers.isEmpty():!l.getEntitiesOfClass(Worker.class,
                v.box().inflate(0,88,0),w->owner.equals(w.getOwner())&&w.isAlive()).isEmpty();
            step(l,d,v,owner,defenders,message);
            if(p!=null&&war!=v.wartime)SettlementMod.workView(p,v);
            if(p!=null&&!before.equals(r.view())&&(r.phase!=IDLE||l.getGameTime()-r.lastSent>=200)){
                send(p,v);r.lastSent=l.getGameTime();
                if(r.phase==WARNING&&r.spawnTries==0)p.displayClientMessage(net.minecraft.network.chat.Component.translatable("settlementworkers.ui.sw_raid_warning",r.view().seconds()),true);
            }
        }
    }
    static void step(ServerLevel l,SettlementData d,SettlementData.Village v,UUID owner,boolean defenders,Message message){
        step(l,d,v,owner,defenders,message,count->positions(l,d,v,count));
    }
    static void step(ServerLevel l,SettlementData d,SettlementData.Village v,UUID owner,boolean defenders,Message message,java.util.function.IntFunction<List<BlockPos>> findSpawns){
        var r=v.raid;
        if(!r.enabled||l.getDifficulty()==Difficulty.PEACEFUL)return;
        if(!defenders){
            if(r.phase!=IDLE)finish(l,d,v,message,"raid_no_defenders");
            return;
        }
        r.left=Math.max(0,r.left-20);d.setDirty();
        switch(r.phase){
            case IDLE -> {if(r.left==0)warn(l,d,v,false,message);}
            case WARNING,BREAK -> {
                if(r.left>0)return;
                int wave=r.wave+1;
                int count=r.test?r.debugWaveSize:Math.min(5,wave+1+(l.getDifficulty()==Difficulty.HARD?1:0));
                if(!spawnWave(l,d,v,owner,count,findSpawns.apply(count))){
                    if(++r.spawnTries>=6)finish(l,d,v,message,"raid_no_entry");
                    else r.left=100;
                    return;
                }
                if(wave==1){r.autoWar=!v.wartime;v.wartime=true;}
                r.wave=wave;r.phase=WAVE;r.left=WAVE_LIMIT;r.spawnTries=0;
                message.tell("raid_wave",r.wave,r.max,r.members.size());
            }
            case WAVE -> {
                for(var it=r.members.entrySet().iterator();it.hasNext();){
                    var e=it.next();var mob=l.getEntity(e.getKey());
                    if(mob instanceof SettlementRaider raider&&raider.belongs(owner)&&raider.isAlive()){
                        e.setValue(raider.blockPosition().immutable());r.missingLoaded.remove(e.getKey());
                    }else if(mob!=null||l.hasChunkAt(e.getValue())&&r.missingLoaded.merge(e.getKey(),1,Integer::sum)>=3){
                        r.missingLoaded.remove(e.getKey());it.remove();
                    }else if(!l.hasChunkAt(e.getValue()))r.missingLoaded.remove(e.getKey());
                }
                if(r.members.isEmpty()){
                    if(r.wave>=r.max)finish(l,d,v,message,r.stolen>0?"raid_ended_loot":"raid_victory");
                    else {r.phase=BREAK;r.left=INTERVAL;message.tell("raid_break",INTERVAL/20);}
                }else if(r.left==0)finish(l,d,v,message,"raid_retreat");
            }
        }
    }
    static void finish(ServerLevel l,SettlementData d,SettlementData.Village v,Message message,String key){
        clearRaiders(l,v,!key.equals("raid_retreat"));
        var r=v.raid;int lost=r.stolen;if(r.autoWar)v.wartime=false;
        r.autoWar=false;r.stolen=0;boolean on=!r.test||r.resumeAfterTest;
        r.enabled=on;r.test=false;r.resumeAfterTest=false;r.phase=IDLE;r.left=on?downtime(l):0;r.wave=r.max=r.spawnTries=0;
        d.setDirty();if(key.equals("raid_ended_loot")||key.equals("raid_retreat")&&lost>0)message.tell("raid_ended_loot",lost);else message.tell(key);
    }
    private static void clearRaiders(ServerLevel l,SettlementData.Village v,boolean recover){
        for(var id:v.raid.members.keySet())if(l.getEntity(id) instanceof SettlementRaider raider){
            if(recover)raider.recoverLoot();else v.raid.stolen+=raider.lootCount();
            raider.discard();
        }
        v.raid.members.clear();v.raid.missingLoaded.clear(); // unloaded entities discard themselves on the next loaded tick
    }
    private static boolean spawnWave(ServerLevel l,SettlementData d,SettlementData.Village v,UUID owner,int count,List<BlockPos> candidates){
        if(count<1||count>MAX_MOBS||!v.raid.members.isEmpty()||l.getDifficulty()==Difficulty.PEACEFUL)return false;
        if(candidates.size()<count)return false;
        var created=new ArrayList<SettlementRaider>();
        for(var p:candidates){
            var mob=SettlementMod.RAIDER.get().create(l);
            if(mob==null){rollback(v,created);return false;}
            if(!Defense.safeTile(l,v,p)){rollback(v,created);return false;}
            mob.assign(owner,p);mob.moveTo(p.getX()+.5,p.getY(),p.getZ()+.5,0,0);
            if(v.raid.wave>=1)mob.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.WOODEN_SWORD));
            if(!l.noCollision(mob)||!l.addFreshEntity(mob)){rollback(v,created);return false;}
            created.add(mob);v.raid.members.put(mob.getUUID(),p.immutable());
        }
        d.setDirty();return true;
    }
    private static void rollback(SettlementData.Village v,List<SettlementRaider> created){
        for(var mob:created){v.raid.members.remove(mob.getUUID());mob.discard();}
    }
    static List<BlockPos> positions(ServerLevel l,SettlementData d,SettlementData.Village v,int count){
        var bell=v.bell;int order=l.random.nextInt(4);
        for(int side=0;side<4;side++){
            int dir=(side+order)%4;
            int fx=dir==0?1:dir==2?-1:0,fz=dir==1?1:dir==3?-1:0;
            var out=new ArrayList<BlockPos>();
            int edgeX=fx<0?v.minX():v.minX()+v.size()-1;
            int edgeZ=fz<0?v.minZ():v.minZ()+v.size()-1;
            for(int inward:new int[]{2,5,8,11})for(int offset:new int[]{-6,-3,0,3,6,-9,9}){
                int x=(fx==0?bell.getX():edgeX-inward*fx)-offset*fz;
                int z=(fz==0?bell.getZ():edgeZ-inward*fz)+offset*fx;
                var chunk=new BlockPos(x,bell.getY(),z);
                if(!v.contains(chunk)||!l.hasChunkAt(chunk)||!l.isPositionEntityTicking(chunk)||!l.getWorldBorder().isWithinBounds(chunk))continue;
                var p=surface(l,v,x,z);
                if(p==null)continue;var landing=p;
                if(d.villages.values().stream().anyMatch(neighbor->neighbor!=v&&neighbor.contains(landing)&&neighbor.bell.distSqr(landing)<v.bell.distSqr(landing)))continue;
                if(!l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(p).inflate(1.25,1,1.25),e->e.isAlive()).isEmpty())continue;
                out.add(p);if(out.size()==count)return List.copyOf(out);
            }
        }
        return List.of(); // never load chunks or spawn in an unsafe substitute location
    }
    static BlockPos surface(ServerLevel l,SettlementData.Village v,int x,int z){
        var column=new BlockPos(x,v.bell.getY(),z);
        if(!l.hasChunkAt(column)||!l.isPositionEntityTicking(column))return null;
        int y=l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        var at=new BlockPos(x,y,z);
        return Defense.safeTile(l,v,at)&&!WorkerGroundNavigation.blockedFoot(l,at)?at:null;
    }

}
