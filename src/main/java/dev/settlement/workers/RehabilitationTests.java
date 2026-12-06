package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class RehabilitationTests {
    @GameTest(template="settlement_test",timeoutTicks=40)
    public static void skillsPrivateStorageAndScheduleSurviveSave(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();var w=worker(t,s,4,5);var other=worker(t,s,6,5);
        var forest=WorkPriorities.Kind.FOREST;
        check(t,!w.professions.choose(forest),"Inexperienced worker could specialize");
        w.professions.earn(forest,24);
        check(t,w.professions.choose(forest)&&w.professions.ticks(forest,40)<40&&w.professions.ticks(WorkPriorities.Kind.FARM,40)==40,"Specialization affected wrong work");
        var at=t.absolutePos(new BlockPos(5,1,7));
        l.setBlockAndUpdate(at,Blocks.CHEST.defaultBlockState());
        check(t,PersonalStorage.assign(l,s.data(),s.owner(),w,at),"Private chest assignment failed");
        other.professions.earn(forest,24);other.professions.choose(forest);
        check(t,!PersonalStorage.assign(l,s.data(),s.owner(),other,at)&&!Stocks.registered(l,v,at),"Private storage shared");
        var cargo=java.util.List.of(new ItemStack(Items.STONE));
        check(t,PersonalStorage.target(l,v,w,cargo,java.util.Set.of()).equals(v.stock),"Public storage must win");
        var c=Worker.stock(l,v);for(int i=0;i<c.getContainerSize();i++)c.setItem(i,new ItemStack(Items.DIRT,64));
        check(t,at.equals(PersonalStorage.target(l,v,w,cargo,java.util.Set.of()))&&PersonalStorage.target(l,v,other,cargo,java.util.Set.of())==null,"Wrong fallback depot");
        v.schedule.set(15,Routine.FREE);v.schedule.set(1,Routine.ANY);
        var restored=SettlementData.load(s.data().save(new CompoundTag())).get(s.owner());
        var tag=new CompoundTag();w.professions.save(tag);var skills=new WorkerProfessions();skills.load(tag);
        check(t,restored.schedule.mode(15000)==Routine.FREE&&restored.schedule.mode(25000)==Routine.ANY&&restored.schedule.mode(14000)==Routine.SLEEP
            &&at.equals(restored.personalChests.get(w.getUUID()))&&skills.specialty()==forest&&skills.level(forest)==2,"Save lost schedule, private chest or profession");
        t.succeed();
    }
    @GameTest(template="settlement_test",timeoutTicks=40)
    public static void hungerAffectsMaxHealthAndFoodRemovesPenalty(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var w=worker(t,s,4,5);var v=s.village();
        var r=new Routine(w);var n=new CompoundTag();n.putLong("NeedsLastMeal",0);n.putLong("FedUntil",1);r.load(n);
        float max=w.getMaxHealth();long now=(SettlementOptions.hungerDays()+1)*Routine.DAY;
        r.tickNeeds(now,v);
        check(t,w.getMaxHealth()<max&&w.getMaxHealth()>=max/2&&r.workTicks(20)>20,"Invalid starvation penalty");
        w.stash(new ItemStack(Items.BREAD));
        check(t,r.idle(l,v,now+1,1000)&&w.getMaxHealth()==max&&r.workTicks(20)==20&&!w.hasItem(Items.BREAD),"Food failed to remove health and work penalties");
        t.succeed();
    }
    @GameTest(template="settlement_test",timeoutTicks=40)
    public static void allMiningPatternsStayWithinMark(GameTestHelper t){
        var a=MineJob.Area.of(new BlockPos(0,20,0),new BlockPos(7,20,6));
        var stairs=MinePatterns.of(MinePatterns.Mode.STRAIGHT,a,6,a.low());
        var spiral=MinePatterns.of(MinePatterns.Mode.SPIRAL,a,6,a.low());
        var quarry=MinePatterns.of(MinePatterns.Mode.TERRACE,a,6,a.low());
        var tunnel=MinePatterns.of(MinePatterns.Mode.TUNNEL,a,6,a.low());
        check(t,stairs.contains(new BlockPos(5,15,0))&&stairs.contains(new BlockPos(5,15,1))&&!stairs.contains(new BlockPos(5,15,2)),"Stairs were not two-wide");
        check(t,spiral.contains(new BlockPos(5,15,0))&&!spiral.contains(new BlockPos(3,17,3))
            &&quarry.contains(new BlockPos(3,15,3))&&!quarry.contains(new BlockPos(0,15,0)),"Broken spiral or quarry plan");
        check(t,tunnel.contains(new BlockPos(5,19,0))&&tunnel.contains(new BlockPos(5,20,0))&&!tunnel.contains(new BlockPos(5,18,0)),"Wrong tunnel height");
        check(t,java.util.List.of(stairs,spiral,quarry,tunnel).stream().allMatch(p->p.cells().stream().allMatch(p::contains)),"Pattern left its bounds");
        t.succeed();
    }
    @GameTest(template="settlement_test",timeoutTicks=60)
    public static void campBlocksRescueUntilGuardsDieAndRecruitOnlyOnce(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var d=RescueCamps.Data.get(l);
        var at=t.absolutePos(new BlockPos(5,1,7));
        for(int x=-2;x<=2;x++)for(int z=-1;z<=1;z++){
            l.setBlockAndUpdate(at.offset(x,-1,z),Blocks.DIRT.defaultBlockState());
            l.setBlockAndUpdate(at.offset(x,0,z),Blocks.AIR.defaultBlockState());
            l.setBlockAndUpdate(at.offset(x,1,z),Blocks.AIR.defaultBlockState());
        }
        check(t,RescueCamps.start(l,d,s.owner(),at,true),"Camp did not open on clear ground");
        var camp=d.states.get(s.owner());var captive=camp.captive;
        check(t,camp.guards.size()==2&&"rescue_guards".equals(RescueCamps.recruit(l,s.data(),d,s.owner(),captive)),"Guards failed to restrict rescue");
        check(t,"rescue_no_claim".equals(RescueCamps.recruit(l,s.data(),d,java.util.UUID.randomUUID(),captive)),"Not owner-only");
        var restored=RescueCamps.Data.load(d.save(new CompoundTag())).states.get(s.owner());
        check(t,restored.captive.equals(captive)&&restored.guards.size()==2,"Rescue camp did not persist");
        for(var id:java.util.List.copyOf(camp.guards.keySet())){
            var e=l.getEntity(id);check(t,e instanceof net.minecraft.world.entity.monster.Pillager p&&!p.canJoinRaid(),"Invalid guard");((net.minecraft.world.entity.Mob)e).setNoAi(true);e.kill();
        }
        t.startSequence().thenWaitUntil(()->check(t,camp.guards.isEmpty(),"Guard death not counted")).thenExecute(()->{
            check(t,RescueCamps.recruit(l,s.data(),d,s.owner(),captive)==null&&s.data().countWorkers(s.owner())==1,"Rescue did not enroll one worker");
            check(t,"rescue_no_claim".equals(RescueCamps.recruit(l,s.data(),d,s.owner(),captive)),"Duplicate recruitment");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=700)
    public static void sheepRequireRealShearsAndDeliverWool(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=v.high=null;
        var pen=Husbandry.Paddock.of(t.absolutePos(new BlockPos(3,0,6)),t.absolutePos(new BlockPos(8,0,8)));
        check(t,s.data().setPaddock(s.owner(),pen),"Could not mark pen");
        var sheep=t.spawn(EntityType.SHEEP,new BlockPos(4,1,7));sheep.setNoAi(true);sheep.setColor(DyeColor.WHITE);
        var w=worker(t,s,4,3);
        t.startSequence().thenIdle(40).thenExecute(()->{
            check(t,!sheep.isSheared(),"Sheared without a tool");
            Worker.stock(l,v).setItem(0,new ItemStack(Items.SHEARS));
        }).thenWaitUntil(()->check(t,sheep.isSheared()&&stockCount(t,s,Items.WHITE_WOOL)>0,"Waiting for wool: "+w.status()))
        .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=780)
    public static void slaughterIsOptInAndRespectsAdultThreshold(GameTestHelper t){
        var s=setup(t,0);var v=s.village();v.low=v.high=null;
        var pen=Husbandry.Paddock.of(t.absolutePos(new BlockPos(3,0,6)),t.absolutePos(new BlockPos(8,0,8)));
        check(t,s.data().setPaddock(s.owner(),pen),"Could not mark pen");
        var a=t.spawn(EntityType.COW,new BlockPos(4,1,6));var b=t.spawn(EntityType.COW,new BlockPos(6,1,6));
        var c=t.spawn(EntityType.COW,new BlockPos(7,1,8));c.setCustomName(net.minecraft.network.chat.Component.literal("Keep"));
        var all=java.util.List.of(a,b,c);all.forEach(x->{x.setAge(0);x.setNoAi(true);});var w=worker(t,s,4,3);var more=worker(t,s,7,3);
        t.startSequence().thenIdle(55).thenExecute(()->{
            check(t,all.stream().allMatch(x->x.isAlive()),"Default pen slaughtered livestock");
            var tuned=pen.withKeep(Husbandry.Species.COW,2);
            check(t,tuned.equals(Husbandry.Paddock.load(tuned.save()))&&s.data().setPaddock(s.owner(),tuned),"Threshold did not persist");
        }).thenWaitUntil(()->check(t,all.stream().filter(x->x.isAlive()).count()==2&&stockCount(t,s,Items.BEEF)>0,"Waiting for excess adult: "+w.status()+"/"+more.status()))
          .thenIdle(60).thenExecute(()->check(t,c.isAlive()&&all.stream().filter(x->x.isAlive()).count()==2,"Below threshold or named animal targeted"))
          .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=520)
    public static void workersCutHorizontalTunnelWithoutAVerticalLadder(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=v.high=null;
        for(int x=5;x<=7;x++)for(int y=1;y<=2;y++)t.setBlock(new BlockPos(x,y,7),Blocks.STONE);
        t.setBlock(new BlockPos(6,1,8),Blocks.STONE);
        var a=t.absolutePos(new BlockPos(5,2,7));var b=t.absolutePos(new BlockPos(7,2,7));
        check(t,s.data().setMine(s.owner(),MineJob.Area.of(a,b)),"Tunnel zone could not be marked");
        v.mineVolume=true;v.mineDepth=3;v.minePattern=MinePatterns.Mode.TUNNEL;v.mineOrigin=a;
        var w=worker(t,s,4,5);w.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_PICKAXE));
        t.startSequence().thenWaitUntil(()->{
            for(var at:BlockPos.betweenClosed(a.below(),b))check(t,l.isEmptyBlock(at),"Tunnel block not removed: "+w.status()+" at "+w.blockPosition());
            check(t,l.getBlockState(t.absolutePos(new BlockPos(6,1,8))).is(Blocks.STONE),"Tunnel cut into another lane");
        }).thenWaitUntil(()->check(t,stockCount(t,s,Items.COBBLESTONE)==6,"Tunnel did not return all ore")).thenSucceed();
    }
}
