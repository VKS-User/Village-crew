package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@net.minecraftforge.gametest.PrefixGameTestTemplate(false)
public final class ProductionTests {
    @GameTest(template="settlement_test",timeoutTicks=300)
    public static void stonecutterUsesVanillaRecipeAndSeparatePriority(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        var local=new BlockPos(4,1,7);t.setBlock(local,Blocks.STONECUTTER);
        var station=t.absolutePos(local);var kind=Crafting.Station.STONECUTTER;
        check(t,Crafting.Station.at(l,station)==kind&&Crafting.catalog(l,kind).contains(Items.STONE_STAIRS),"Missing stonecutter catalog");
        Worker.stock(l,v).setItem(0,new ItemStack(Items.STONE,2));
        for(var job:WorkPriorities.KINDS)v.priorities.set(job.ordinal(),0);
        v.priorities.set(WorkPriorities.Kind.STONECUTTING.ordinal(),1);
        check(t,Crafting.add(l,s.data(),v,Items.STONE_STAIRS,1,false,station,kind)==null,"Could not queue stonecutting");
        var w=worker(t,s,4,4);
        t.startSequence().thenWaitUntil(()->{
            check(t,v.crafts.isEmpty()&&stockCount(t,s,Items.STONE_STAIRS)==1,"Waiting for stonecutter: "+w.status());
            check(t,stockCount(t,s,Items.STONE)==1&&stockCount(t,s,Items.COAL)==0,"Wrong stonecutter input");
        }).thenSucceed();
    }
}
