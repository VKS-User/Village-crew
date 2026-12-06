package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class ForageTests {
    @GameTest(template="settlement_test",timeoutTicks=530)
    public static void forageOnlyMarkedRipePlantsAndPreservesPlant(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,1,6));var job=new ForageJob(w);
        var picked=new BlockPos(7,1,6);var outside=new BlockPos(4,1,8);var unripe=new BlockPos(6,1,7);
        var far=new BlockPos(8,1,8);
        var ripe=Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE,3);
        for(var p:new BlockPos[]{picked,outside,unripe,far})t.setBlock(p.below(),Blocks.DIRT);
        t.setBlock(picked,ripe);t.setBlock(outside,ripe);t.setBlock(unripe,ripe.setValue(SweetBerryBushBlock.AGE,1));
        check(t,!job.start(l,v,l.getGameTime()),"No mark still permits forage");
        v.workZones.add(WorkZones.Kind.FORAGE,t.absolutePos(far),t.absolutePos(far.offset(1,0,1)),0,0);
        v.workZones.add(WorkZones.Kind.FORAGE,t.absolutePos(new BlockPos(6,1,5)),t.absolutePos(new BlockPos(7,1,7)),0,0);
        var initial=w.position();
        t.succeedWhen(()->{
            long now=l.getGameTime();
            if(job.active())job.tick(l,v,now);else job.start(l,v,now);
            check(t,w.hasItem(Items.SWEET_BERRIES),"No forage collected: "+w.status()+" at "+w.blockPosition()+" marked "+t.absolutePos(picked));
            var bush=l.getBlockState(t.absolutePos(picked));
            check(t,bush.is(Blocks.SWEET_BERRY_BUSH)&&bush.getValue(SweetBerryBushBlock.AGE)==1,"Foraging removed marked plant");
            check(t,l.getBlockState(t.absolutePos(outside))==ripe&&w.position().distanceToSqr(initial)>1,"Worker altered outside plant or foraged from afar");
        });
    }
}
