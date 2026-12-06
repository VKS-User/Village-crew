package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class CraftProductionTests {
    @GameTest(template="settlement_test",timeoutTicks=690)
    public static void charcoalStartsWithoutCoalAndDiagnosesMissingFuel(GameTestHelper t){
        var s=workshop(t);var l=t.getLevel();var v=s.village();
        var rel=new BlockPos(4,1,7);var at=t.absolutePos(rel);
        t.setBlock(rel,Blocks.FURNACE);
        var stock=Worker.stock(l,v);
        stock.setItem(0,new ItemStack(Items.OAK_LOG));
        check(t,Crafting.add(l,s.data(),v,Items.CHARCOAL,1,false,at,Crafting.Station.FURNACE)==null,"Charcoal order rejected");
        var order=v.crafts.values().iterator().next();var w=worker(t,s,3,2);
        t.startSequence().thenWaitUntil(()->{
            check(t,order.status==Crafting.FUEL,"Missing fuel shown as unrelated blocker: "+order.status+"/"+w.status());
            check(t,stockCount(t,s,Items.OAK_LOG)==1,"Input disappeared without a fuel item");
        }).thenExecute(()->stock.setItem(1,new ItemStack(Items.OAK_PLANKS)))
          .thenWaitUntil(()->check(t,w.status().equals(Crafting.Station.FURNACE.workState())&&w.adjacent(at,false),
              "Crafter did not actually start at furnace: "+w.status()))
          .thenWaitUntil(()->check(t,v.crafts.isEmpty()&&stockCount(t,s,Items.CHARCOAL)==1,
              "Furnace did not finish and deliver charcoal: "+w.status()))
          .thenExecute(()->check(t,stockCount(t,s,Items.OAK_LOG)==0&&stockCount(t,s,Items.OAK_PLANKS)==0,
              "Furnace did not consume one log and one plank"))
          .thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=710)
    public static void smokerAndBlastCompleteAndDeliver(GameTestHelper t){
        var s=workshop(t);var l=t.getLevel();var v=s.village();
        var smokerPos=new BlockPos(3,1,7);var blastPos=new BlockPos(7,1,7);
        t.setBlock(smokerPos,Blocks.SMOKER);t.setBlock(blastPos,Blocks.BLAST_FURNACE);
        var smoker=t.absolutePos(smokerPos);var blast=t.absolutePos(blastPos);
        var stock=Worker.stock(l,v);
        stock.setItem(0,new ItemStack(Items.BEEF));stock.setItem(1,new ItemStack(Items.RAW_IRON));
        stock.setItem(2,new ItemStack(Items.COAL,2));
        check(t,Crafting.add(l,s.data(),v,Items.COOKED_BEEF,1,false,smoker,Crafting.Station.SMOKER)==null,"Smoker order rejected");
        check(t,Crafting.add(l,s.data(),v,Items.IRON_INGOT,1,false,blast,Crafting.Station.BLAST)==null,"Blast order rejected");
        var w=worker(t,s,4,2);
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals(Crafting.Station.SMOKER.workState())&&w.adjacent(smoker,false),
            "No smoker work: "+w.status()))
          .thenWaitUntil(()->check(t,w.status().equals(Crafting.Station.BLAST.workState())&&w.adjacent(blast,false),
            "No blast furnace work: "+w.status()))
          .thenWaitUntil(()->check(t,v.crafts.isEmpty()&&stockCount(t,s,Items.COOKED_BEEF)==1
              &&stockCount(t,s,Items.IRON_INGOT)==1&&stockCount(t,s,Items.COAL)==0,"Production did not reach storage: "+w.status()))
          .thenSucceed();
    }
}
