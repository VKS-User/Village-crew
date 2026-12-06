package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder(SettlementMod.ID)
@net.minecraftforge.gametest.PrefixGameTestTemplate(false)
public final class TrainingTests {
    @GameTest(template="settlement_test",timeoutTicks=300)
    public static void practicingRequiresRealPlacedTarget(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var l=t.getLevel();var v=s.village();
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(4,1,6));
        var training=new TrainingJob(w);
        WorkerTests.check(t,!training.start(l,v,l.getGameTime()),"No target present");
        var at=new BlockPos(9,1,6);t.setBlock(at,Blocks.TARGET);
        var origin=w.position();
        t.startSequence().thenIdle(101).thenExecute(()->{
            WorkerTests.check(t,training.start(l,v,l.getGameTime()),"Did not see target");
        }).thenWaitUntil(()->{
            if(training.active())training.tick(l,v,l.getGameTime());
            WorkerTests.check(t,w.professions.xp(WorkPriorities.Kind.TRAIN)==1&&w.position().distanceToSqr(origin)>1,"Practice never completed: XP "+w.professions.xp(WorkPriorities.Kind.TRAIN)+" at "+w.blockPosition()+" for "+t.absolutePos(at));
            WorkerTests.check(t,l.getBlockState(t.absolutePos(at)).is(Blocks.TARGET),"Practice removed target");
        }).thenSucceed();
    }
}
