package dev.settlement.workers;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class RaidTests {
    private static final SettlementRaids.Message SILENT=(key,args)->{};
    @GameTest(template="settlement_test")
    public static void ongoingRaidSurvivesSavingAndOtherOwnerStaysDisabled(GameTestHelper t){
        var d=new SettlementData();var a=UUID.randomUUID();var b=UUID.randomUUID();var member=UUID.randomUUID();
        var anchor=t.absolutePos(new BlockPos(4,1,6));d.create(a,anchor);d.create(b,anchor.east(180));
        var state=d.get(a).raid;state.enabled=true;state.phase=SettlementRaids.WAVE;
        state.wave=2;state.max=3;state.left=601;state.members.put(member,anchor.east(20));
        var loaded=SettlementData.load(d.save(new CompoundTag()));
        var r=loaded.get(a).raid;
        check(t,r.enabled&&r.phase==SettlementRaids.WAVE&&r.wave==2&&r.max==3&&r.left==601&&r.members.get(member).equals(anchor.east(20)),"Wave timing or enemies lost");
        check(t,!loaded.get(b).raid.enabled&&loaded.get(b).raid.members.isEmpty(),"Right owner isolation failed");
        t.succeed();
    }
    @GameTest(template="settlement_test")
    public static void raidsWaitForDefendersAndNeverEnableWartime(GameTestHelper t){
        var d=new SettlementData();var l=t.getLevel();var owner=UUID.randomUUID();var at=t.absolutePos(new BlockPos(5,1,6));
        d.create(owner,at);var v=d.get(owner);
        SettlementRaids.step(l,d,v,owner,true,SILENT);
        check(t,v.raid.phase==SettlementRaids.IDLE&&!v.raid.enabled,"A saved world enabled raids by itself");
        SettlementRaids.enable(l,d,v,true);v.raid.left=20;
        SettlementRaids.step(l,d,v,owner,false,SILENT);
        check(t,v.raid.left==20&&v.raid.phase==SettlementRaids.IDLE,"Scheduled raid ran without workers");
        SettlementRaids.step(l,d,v,owner,true,SILENT);
        check(t,v.raid.phase==SettlementRaids.WARNING&&v.raid.left==600&&!v.wartime,"Missing warning or unrequested wartime switch");
        t.succeed();
    }
    @GameTest(template="settlement_test")
    public static void creativeTestDoesNotEnableNormalRaidsAfterItEnds(GameTestHelper t){
        var l=t.getLevel();var d=new SettlementData();var owner=UUID.randomUUID();
        d.create(owner,t.absolutePos(new BlockPos(5,1,6)));var v=d.get(owner);
        check(t,SettlementRaids.warn(l,d,v,true,SILENT)&&v.raid.phase==SettlementRaids.WARNING&&v.raid.left==600,"Creative test did not warn");
        var restored=SettlementData.load(d.save(new CompoundTag()));var x=restored.get(owner);
        SettlementRaids.finish(l,restored,x,SILENT,"raid_victory");
        check(t,!x.raid.enabled&&x.raid.left==0&&x.raid.phase==SettlementRaids.IDLE,"Creative test turned on the normal schedule");
        t.succeed();
    }
    @GameTest(template="settlement_test")
    public static void firstWaveWaitsExactlyThirtySeconds(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var d=new SettlementData();d.create(s.owner(),s.village().bell);
        var v=d.get(s.owner());
        check(t,SettlementRaids.warn(l,d,v,true,SILENT),"Warning refused");
        java.util.function.IntFunction<java.util.List<BlockPos>> fixture=count->java.util.List.of(
            t.absolutePos(new BlockPos(2,1,8)),t.absolutePos(new BlockPos(5,1,8)));
        for(int elapsed=1;elapsed<30;elapsed++){
            SettlementRaids.step(l,d,v,s.owner(),true,SILENT,fixture);
            check(t,v.raid.phase==SettlementRaids.WARNING&&v.raid.view().seconds()==30-elapsed
                &&v.raid.members.isEmpty()&&!v.wartime,"Raid began before the warning ended");
        }
        SettlementRaids.step(l,d,v,s.owner(),true,SILENT,fixture);
        check(t,v.raid.phase==SettlementRaids.WAVE&&v.raid.members.size()==2&&v.wartime,"Wave did not begin at zero");
        SettlementRaids.enable(l,d,v,false);t.succeed();
    }
    @GameTest(template="settlement_test",batch="isolated_raid_advance",timeoutTicks=400)
    public static void raiderApproachesBellFromBeyondNavigationRange(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        var start=v.bell.east(34);var other=start.south(2);
        // Keep this corridor independent of random terrain and other test batches.
        for(int x=-3;x<=36;x++)for(int z=-3;z<=4;z++){
            var at=v.bell.offset(x,0,z);
            l.setBlockAndUpdate(at.below(),net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            for(int y=0;y<3;y++)if(!at.above(y).equals(v.bell))
                l.setBlockAndUpdate(at.above(y),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        }
        v.stock=null;s.data().add(s.owner(),UUID.randomUUID());
        check(t,SettlementRaids.warn(l,s.data(),v,true,SILENT),"Could not initialize wave");
        v.raid.left=20;
        SettlementRaids.step(l,s.data(),v,s.owner(),true,SILENT,count->java.util.List.of(start,other));
        check(t,v.raid.phase==SettlementRaids.WAVE&&v.raid.members.size()==2,"Raider fixture was not spawned");
        var id=v.raid.members.keySet().iterator().next();
        t.startSequence().thenWaitUntil(()->{
            var raider=l.getEntity(id);
            check(t,raider instanceof SettlementRaider&&raider.distanceToSqr(v.bell.getX()+.5,v.bell.getY(),v.bell.getZ()+.5)<16,
                "Raider did not approach the bell from the boundary: "+(raider==null?"missing":raider.blockPosition()));
        }).thenExecute(()->SettlementRaids.enable(l,s.data(),v,false)).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=270)
    public static void twoRealWavesAreSeparateFromVanillaRaids(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var d=new SettlementData();d.create(s.owner(),s.village().bell);
        var v=d.get(s.owner());
        java.util.function.IntFunction<java.util.List<BlockPos>> fixture=count->java.util.stream.IntStream.range(0,count)
            .mapToObj(i->t.absolutePos(new BlockPos(2+i*2,1,8))).toList();
        check(t,SettlementRaids.warn(l,d,v,false,SILENT),"Could not initialize warning");
        v.raid.max=2;v.raid.left=20;
        SettlementRaids.step(l,d,v,s.owner(),true,SILENT,fixture);
        check(t,v.raid.phase==SettlementRaids.WAVE&&v.raid.wave==1&&!v.raid.members.isEmpty()&&v.wartime,"No first wave or automatic wartime: "+v.raid.view());
        var first=java.util.Set.copyOf(v.raid.members.keySet());
        for(var id:first){
            var raider=l.getEntity(id);
            check(t,raider instanceof SettlementRaider rr&&rr.belongs(s.owner())&&!rr.canJoinRaid()&&!rr.canJoinPatrol(),"Wave contained a vanilla raid member");
            raider.discard();
        }
        for(int i=0;i<4;i++)SettlementRaids.step(l,d,v,s.owner(),true,SILENT,fixture);
        check(t,v.raid.phase==SettlementRaids.BREAK&&v.raid.members.isEmpty()&&v.wartime,"Wave did not leave an intermission");
        v.raid.left=20;SettlementRaids.step(l,d,v,s.owner(),true,SILENT,fixture);
        check(t,v.raid.phase==SettlementRaids.WAVE&&v.raid.wave==2&&v.raid.members.keySet().stream().noneMatch(first::contains),"Second wave did not create its own hostile mobs");
        SettlementRaids.enable(l,d,v,false);
        check(t,v.raid.phase==SettlementRaids.IDLE&&v.raid.members.isEmpty()&&!v.wartime,"Disabling left an active raid or imposed wartime");
        t.succeed();
    }

    @GameTest(template="settlement_test")
    public static void unloadedLastKnownRaiderIsNotMistakenForVictory(GameTestHelper t){
        var l=t.getLevel();var d=new SettlementData();var owner=UUID.randomUUID();
        var at=t.absolutePos(new BlockPos(1,1,1));d.create(owner,at);var v=d.get(owner);
        v.raid.enabled=true;v.raid.phase=SettlementRaids.WAVE;v.raid.wave=v.raid.max=1;v.raid.left=1000;
        var id=UUID.randomUUID();var far=at.offset(1280,0,1280);v.raid.members.put(id,far);
        for(int i=0;i<5;i++)SettlementRaids.step(l,d,v,owner,true,SILENT);
        check(t,!l.hasChunkAt(far)&&v.raid.members.containsKey(id)&&v.raid.phase==SettlementRaids.WAVE,"Forced a chunk or counted absent raider as defeated");
        t.succeed();
    }

    @GameTest(template="settlement_test",timeoutTicks=230)
    public static void loadedRaidThiefStealsRegisteredStockWithoutOnlineOwner(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        s.data().add(s.owner(),UUID.randomUUID()); // population exists; no player is logged in as owner
        var supplies=Worker.stock(l,v);supplies.setItem(0,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BREAD,16));
        check(t,l.getPlayerByUUID(s.owner())==null&&SettlementRaids.warn(l,s.data(),v,true,SILENT),"Bad offline fixture");
        v.raid.left=20;
        SettlementRaids.step(l,s.data(),v,s.owner(),true,SILENT,count->java.util.List.of(t.absolutePos(new BlockPos(5,1,4)),t.absolutePos(new BlockPos(8,1,5))));
        check(t,v.wartime&&SettlementRaids.inPlay(l,s.owner(),v),"Offline loaded raid did not activate");
        t.startSequence().thenWaitUntil(()->check(t,stockCount(t,s,net.minecraft.world.item.Items.BREAD)<16,"Raider did not loot the assigned warehouse"))
            .thenExecute(()->{
                check(t,v.raid.members.keySet().stream().map(l::getEntity).anyMatch(e->e instanceof SettlementRaider rr&&rr.lootCount()>0)||v.raid.stolen>0,"No physical or escaped loot");
                SettlementRaids.enable(l,s.data(),v,false);
            }).thenSucceed();
    }
}
