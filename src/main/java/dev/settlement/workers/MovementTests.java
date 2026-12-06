package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class MovementTests {
    @GameTest(template="settlement_test",timeoutTicks=760)
    public static void idleWalkKeepsReasonAndCanYield(GameTestHelper t){
        var setup=WorkerTests.setup(t,0);
        var worker=t.spawn(SettlementMod.WORKER.get(),new BlockPos(5,1,6));
        var level=t.getLevel();
        var v=setup.village();
        var idle=new IdleMovement(worker);
        var start=worker.position();
        worker.workState("need_work");
        t.startSequence().thenWaitUntil(()->{
            idle.tick(level,v,level.getGameTime());
            WorkerTests.check(t,worker.position().distanceToSqr(start)>1,"Idle resident never took a walk");
        }).thenExecute(()->{
            WorkerTests.check(t,worker.status().equals("need_work"),"Walk hid the reason for having no work");
            WorkerTests.check(t,v.contains(worker.blockPosition()),"Wandered outside settlement");
            idle.stop();
            WorkerTests.check(t,worker.getNavigation().isDone(),"Idle path did not yield");
            WorkerTests.check(t,Math.abs(worker.getAttributeBaseValue(Attributes.MOVEMENT_SPEED)-IdleMovement.WALK_SPEED)<.00001,
                "Worker did not use balanced walking speed");
        }).thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=760)
    public static void enclosedResidentCannotWanderThroughWalls(GameTestHelper t){
        var setup=WorkerTests.setup(t,0);
        var loc=new BlockPos(5,1,6);
        for(var direction:net.minecraft.core.Direction.Plane.HORIZONTAL){
            t.setBlock(loc.relative(direction),Blocks.STONE);
            t.setBlock(loc.relative(direction).above(),Blocks.STONE);
        }
        var worker=t.spawn(SettlementMod.WORKER.get(),loc);
        var idle=new IdleMovement(worker);
        var origin=worker.blockPosition();
        var end=t.getLevel().getGameTime()+405;
        t.startSequence().thenWaitUntil(()->{
            var l=t.getLevel();
            idle.tick(l,setup.village(),l.getGameTime());
            WorkerTests.check(t,worker.blockPosition().equals(origin)&&l.getGameTime()>=end,"Still observing enclosed resident");
        }).thenSucceed();
    }
}
