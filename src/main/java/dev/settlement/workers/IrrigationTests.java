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
public final class IrrigationTests {
    @GameTest(template="settlement_test",timeoutTicks=490)
    public static void workersPrepareDryPlotWithSpacedContainedSources(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        BlockPos a=new BlockPos(1,1,5),b=new BlockPos(10,1,7);
        for(int x=0;x<=11;x++)for(int z=4;z<=8;z++)
            t.setBlock(new BlockPos(x,1,z),Blocks.DIRT);
        // GameTest structures have an enclosed test ceiling. Light the outside of the plot.
        for(int x=1;x<=10;x++)t.setBlock(new BlockPos(x,1,9),Blocks.GLOWSTONE);
        var plot=Fields.of(t.absolutePos(a),t.absolutePos(b),Fields.CROPS[0]);
        check(t,s.data().setField(s.owner(),plot),"Cannot mark test field");
        var first=t.absolutePos(new BlockPos(2,1,6));var second=t.absolutePos(new BlockPos(8,1,6));
        var chest=Worker.stock(l,v);
        chest.setItem(0,new ItemStack(Items.WHEAT_SEEDS,5));
        var left=worker(t,s,2,3);var right=worker(t,s,8,3);
        t.startSequence().thenWaitUntil(()->{
            check(t,l.getBlockState(first).is(Blocks.WATER)&&l.getBlockState(second).is(Blocks.WATER),"Waiting for two water holes: "+left.status()+"/"+right.status());
            check(t,BlockPos.betweenClosedStream(plot.low(),plot.high()).allMatch(p->Fields.water(l,p)),"Dry beds remain after irrigation");
        }).thenWaitUntil(()->check(t,BlockPos.betweenClosedStream(plot.low(),plot.high()).anyMatch(p->l.getBlockState(p.above()).is(Blocks.WHEAT)),"Did not plant after watering: "+left.status()+"/"+right.status()+"; light "+l.getRawBrightness(first.above(),0)))
          .thenExecute(()->{
              check(t,l.getBlockState(first.below()).is(Blocks.DIRT)&&l.getBlockState(second.below()).is(Blocks.DIRT),"Water was not contained");
              check(t,l.getBlockState(t.absolutePos(new BlockPos(0,1,6))).is(Blocks.DIRT),"Irrigation altered land outside the zone");
          }).thenSucceed();
    }
}
