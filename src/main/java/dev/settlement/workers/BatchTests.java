package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class BatchTests {
    @GameTest(template="settlement_test",timeoutTicks=490)
    public static void builderMakesSeveralCellsInOneTrip(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        var positions=java.util.List.of(t.absolutePos(new BlockPos(4,1,7)),t.absolutePos(new BlockPos(5,1,7)),t.absolutePos(new BlockPos(6,1,7)));
        for(var at:positions)check(t,Blueprints.draft(l,s.data(),v,at,0)==null,"Could not draw");
        var plan=v.projects.values().iterator().next();
        check(t,Blueprints.activate(l,s.data(),v,plan.id)==null,"Could not start");
        Worker.stock(l,v).setItem(0,new ItemStack(Items.OAK_PLANKS,8));
        var w=worker(t,s,3,2);
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals("build_place"),"Builder did not pick up a batch: "+w.status()))
            .thenExecute(()->check(t,stockCount(t,s,Items.OAK_PLANKS)==5,"Builder did not take exactly the three missing blocks"))
            .thenWaitUntil(()->{
                check(t,!w.status().equals("build_stock"),"Builder went back to the stockpile");
                check(t,positions.stream().allMatch(at->l.getBlockState(at).is(Blocks.OAK_PLANKS)),"Waiting on the three placements");
            }).thenExecute(()->{
                check(t,stockCount(t,s,Items.OAK_PLANKS)==5,"Placed blocks were not accounted for");
                check(t,positions.stream().noneMatch(at->s.data().buildClaims.containsKey(at.asLong())),"Construction reservation leaked");
            }).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=490)
    public static void farmerCarriesSeedsAndRefundsUnusedAfterRemoval(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        var f=demoField(t,s,Fields.Crop.CARROT);
        Worker.stock(l,v).setItem(0,new ItemStack(Items.CARROT,12));
        var w=worker(t,s,4,2);
        var cells=BlockPos.betweenClosedStream(f.low(),f.high()).map(BlockPos::immutable).toList();
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals("farm_sow"),"Waiting for seed pickup: "+w.status()))
            .thenExecute(()->check(t,stockCount(t,s,Items.CARROT)==7,"Farmer did not take a batch for five beds"))
            .thenWaitUntil(()->{
                check(t,!w.status().equals("farm_seed"),"Farmer went to the stockpile between beds");
                check(t,cells.stream().filter(p->l.getBlockState(p.above()).is(Blocks.CARROTS)).count()>=2,"Waiting for at least two crops: "+w.status());
            }).thenExecute(()->s.data().setField(s.owner(),null))
            .thenWaitUntil(()->{
                long planted=cells.stream().filter(p->l.getBlockState(p.above()).is(Blocks.CARROTS)).count();
                check(t,planted>=2&&planted<5&&stockCount(t,s,Items.CARROT)==12-planted,"Unused seeds were not returned: "+w.status());
            }).thenSucceed();
    }
}
