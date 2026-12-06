package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class IdleTests {
    @GameTest(template="settlement_test",timeoutTicks=520)
    public static void idleAfterReloadRecoversAfterEnablingWorkAndOpeningChest(GameTestHelper t){
        var s=WorkerTests.setup(t,1);
        var l=t.getLevel();
        var tree=WorkerTests.tree(t,4,7);
        var lid=s.village().stock.above();
        for(int i=0;i<WorkPriorities.KINDS.length;i++)s.village().priorities.set(i,0);
        // Exercise the same persistence format as upgrading an existing world.
        var saved=SettlementData.load(s.data().save(new net.minecraft.nbt.CompoundTag())).get(s.owner());
        s.data().villages.put(s.owner(),saved);
        l.setBlockAndUpdate(lid,Blocks.STONE.defaultBlockState());
        var w=WorkerTests.worker(t,s,4,3);
        t.startSequence().thenWaitUntil(()->WorkerTests.check(t,w.status().equals("disabled_jobs"),"Missing priority diagnosis: "+w.status()))
            .thenExecute(()->saved.priorities.set(WorkPriorities.Kind.FOREST.ordinal(),2))
            .thenWaitUntil(()->WorkerTests.check(t,w.status().equals("need_stock"),"Blocked chest not reported: "+w.status()))
            .thenExecute(()->l.removeBlock(lid,false))
            .thenWaitUntil(()->{
                WorkerTests.check(t,l.getBlockState(tree).is(Blocks.BIRCH_SAPLING),"Worker never resumed forestry: "+w.status());
                var chest=Worker.stock(l,saved);
                WorkerTests.check(t,Blueprints.count(chest,Items.BIRCH_LOG)==3,"Worker did not deliver the logs");
            }).thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=420)
    public static void missingStockDoesNotPreventReplantingAnActiveTree(GameTestHelper t){
        var s=WorkerTests.setup(t,1);
        var l=t.getLevel();
        var tree=WorkerTests.tree(t,4,7);
        var w=WorkerTests.worker(t,s,4,3);
        t.startSequence().thenWaitUntil(()->WorkerTests.check(t,l.getBlockState(tree).isAir(),"Worker hasn't felled the stump"))
            .thenExecute(()->s.village().stock=null)
            .thenWaitUntil(()->WorkerTests.check(t,l.getBlockState(tree).is(Blocks.BIRCH_SAPLING),
                "Stock removal trapped worker before replanting: "+w.status()))
            .thenSucceed();
    }
}
