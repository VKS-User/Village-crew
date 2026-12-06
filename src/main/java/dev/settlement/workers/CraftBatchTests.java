package dev.settlement.workers;

import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.world.item.*;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class CraftBatchTests {
    @GameTest(template="settlement_test",timeoutTicks=520)
    public static void artisanMakesSeveralRecipeRunsPerVisit(GameTestHelper t){
        var s=workshop(t);var l=t.getLevel();var v=s.village();
        Worker.stock(l,v).setItem(0,new ItemStack(Items.OAK_PLANKS,26));
        check(t,Crafting.add(l,s.data(),v,Items.CHEST,3,false)==null,"Could not queue three chests");
        var w=worker(t,s,3,2);
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals("craft_walk"),"Waiting for batch pickup: "+w.status()))
            .thenExecute(()->check(t,stockCount(t,s,Items.OAK_PLANKS)==2,"Crafter did not take ingredients for three operations"))
            .thenWaitUntil(()->{
                check(t,!w.status().equals("craft_fetch"),"Crafter returned for ingredients between runs");
                check(t,v.crafts.isEmpty()&&stockCount(t,s,Items.CHEST)==3,"Waiting for all delivered chests: "+w.status());
            }).thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=480)
    public static void cancelPartlyFinishedBatchReturnsOnlyUnspentItems(GameTestHelper t){
        var s=workshop(t);var l=t.getLevel();var v=s.village();
        Worker.stock(l,v).setItem(0,new ItemStack(Items.OAK_LOG,3));
        check(t,Crafting.add(l,s.data(),v,Items.OAK_PLANKS,12,false)==null,"Could not queue planks");
        var o=v.crafts.values().iterator().next();
        var w=worker(t,s,4,2);
        t.startSequence().thenWaitUntil(()->check(t,o.left==8,"Waiting for first recipe run: "+w.status()))
            .thenExecute(()->{
                var saved=new CompoundTag();w.addAdditionalSaveData(saved);
                int raw=0,done=0;
                for(var entry:saved.getList("CraftFreight",Tag.TAG_COMPOUND)){
                    var stack=ItemStack.of((CompoundTag)entry);
                    if(stack.is(Items.OAK_LOG))raw+=stack.getCount();
                    if(stack.is(Items.OAK_PLANKS))done+=stack.getCount();
                }
                check(t,raw==2&&done==4,"Saved batch did not separate spent and remaining materials");
                v.crafts.remove(o.id);
            }).thenWaitUntil(()->check(t,stockCount(t,s,Items.OAK_LOG)==2&&stockCount(t,s,Items.OAK_PLANKS)==4,
                "Cancellation did not return unspent logs and completed planks: "+w.status()))
              .thenSucceed();
    }
}
