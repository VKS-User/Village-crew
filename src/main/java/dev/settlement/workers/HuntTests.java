package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder(SettlementMod.ID)
@net.minecraftforge.gametest.PrefixGameTestTemplate(false)
public final class HuntTests {
    @GameTest(template="settlement_test",timeoutTicks=280)
    public static void hunterPursuesWildAdultAndIgnoresNamedRabbit(GameTestHelper t){
        var l=t.getLevel();var d=new SettlementData();var owner=java.util.UUID.randomUUID();
        var bell=t.absolutePos(new BlockPos(5,1,6));d.create(owner,bell);var v=d.get(owner);
        var worker=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,1,6));var hunter=new HuntJob(worker);
        var pet=t.spawn(EntityType.RABBIT,new BlockPos(4,1,6));pet.setNoAi(true);pet.setCustomName(Component.literal("Pet"));
        var wild=t.spawn(EntityType.RABBIT,new BlockPos(7,1,6));wild.setNoAi(true);wild.setAge(0);
        var escape=t.spawn(EntityType.RABBIT,new BlockPos(3,1,7));escape.setNoAi(true);escape.setAge(0);
        var first=worker.position();
        t.startSequence().thenIdle(10).thenExecute(()->{
            WorkerTests.check(t,!hunter.start(l,d,v,l.getGameTime()),"No mark still permits hunting");
            v.workZones.add(WorkZones.Kind.HUNT,t.absolutePos(new BlockPos(4,1,5)),t.absolutePos(new BlockPos(8,1,7)),0,0);
            WorkerTests.check(t,hunter.start(l,d,v,l.getGameTime()),"No valid wild rabbit");
            WorkerTests.check(t,worker.getUUID().equals(d.animalClaims.get(wild.getUUID()))&&!d.animalClaims.containsKey(pet.getUUID()),"Claimed protected rabbit");
        }).thenWaitUntil(()->{
            if(hunter.active())hunter.tick(l,d,v,l.getGameTime());
            WorkerTests.check(t,!wild.isAlive()&&pet.isAlive()&&escape.isAlive()&&worker.position().distanceToSqr(first)>1,"Hunt did not approach/finish or hurt a pet");
        }).thenSucceed();
    }
}
