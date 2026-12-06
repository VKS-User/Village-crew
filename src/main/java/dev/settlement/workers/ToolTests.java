package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class ToolTests {
    @GameTest(template="settlement_test",timeoutTicks=80)
    public static void workSpeedAndHarvestFollowToolType(GameTestHelper t){
        var l=t.getLevel();var p=t.absolutePos(new BlockPos(4,1,6));
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,1,4));
        var log=Blocks.BIRCH_LOG.defaultBlockState();var stone=Blocks.STONE.defaultBlockState();
        var wood=new ItemStack(Items.WOODEN_AXE);var iron=new ItemStack(Items.IRON_AXE);var diamond=new ItemStack(Items.DIAMOND_AXE);
        int hand=WorkTools.ticks(log,l,p,ItemStack.EMPTY),weak=WorkTools.ticks(log,l,p,wood);
        int solid=WorkTools.ticks(log,l,p,iron),good=WorkTools.ticks(log,l,p,diamond);
        WorkerTests.check(t,hand>weak&&weak>solid&&solid>good&&good>=6,"Timings do not scale: "+hand+" / "+weak+" / "+solid+" / "+good);
        WorkerTests.check(t,!WorkTools.suitable(stone,diamond),"Axe selected for stone");
        WorkerTests.check(t,WorkTools.drops(stone,l,p,null,w,ItemStack.EMPTY).isEmpty(),"Hands harvested stone as if using a pick");
        WorkerTests.check(t,WorkTools.drops(stone,l,p,null,w,new ItemStack(Items.IRON_PICKAXE)).stream().anyMatch(x->x.is(Items.COBBLESTONE)),
            "A valid iron pick failed to get vanilla cobblestone drops");
        t.succeed();
    }

    @GameTest(template="settlement_test",timeoutTicks=600)
    public static void foresterCollectsOneAxeSpendsDurabilityAndReplants(GameTestHelper t){
        var s=WorkerTests.setup(t,1);
        var l=t.getLevel();var root=WorkerTests.tree(t,5,7);
        var stock=Worker.stock(l,s.village());
        stock.setItem(1,new ItemStack(Items.WOODEN_AXE));stock.setItem(2,new ItemStack(Items.IRON_AXE));
        stock.setItem(3,new ItemStack(Items.DIAMOND_SHOVEL));
        var damage=new ItemStack(Items.DIAMOND_AXE);damage.setDamageValue(9);stock.setItem(4,damage);
        var w=WorkerTests.worker(t,s,3,7);
        t.succeedWhen(()->{
            WorkerTests.check(t,l.getBlockState(root).is(Blocks.BIRCH_SAPLING),"Tool-fetch forester did not replant: "+w.status());
            WorkerTests.check(t,Blueprints.count(stock,Items.BIRCH_LOG)==3,"Tool-fetch forester did not deliver logs");
            WorkerTests.check(t,w.getMainHandItem().is(Items.DIAMOND_AXE)&&w.getMainHandItem().getDamageValue()==12,
                "Expected one real axe to retain initial damage and incur wear for three logs");
            WorkerTests.check(t,stock.getItem(4).isEmpty()&&stock.getItem(1).is(Items.WOODEN_AXE)&&stock.getItem(2).is(Items.IRON_AXE)
                &&stock.getItem(3).is(Items.DIAMOND_SHOVEL),"Unexpected duplicate or incompatible tool withdrawal");
        });
    }

    @GameTest(template="settlement_test",timeoutTicks=80)
    public static void workToolsPersistAcrossChangesOfHand(GameTestHelper t){
        var first=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,1,4));
        var second=t.spawn(SettlementMod.WORKER.get(),new BlockPos(5,1,4));
        var stock=new SimpleContainer(2);
        stock.setItem(0,new ItemStack(Items.IRON_AXE));stock.setItem(1,new ItemStack(Items.IRON_PICKAXE));
        var log=Blocks.BIRCH_LOG.defaultBlockState();var stone=Blocks.STONE.defaultBlockState();
        WorkerTests.check(t,first.toolKit().take(first,log,stock)&&first.toolKit().take(first,stone,stock),"Could not obtain two tools");
        first.wearTool(first.workTool(stone));
        var saved=new CompoundTag();first.addAdditionalSaveData(saved);second.readAdditionalSaveData(saved);
        var a=second.workTool(log);
        WorkerTests.check(t,a.is(Items.IRON_AXE)&&a.getDamageValue()==0,"Stored axe missing after save");
        var p=second.workTool(stone);
        WorkerTests.check(t,p.is(Items.IRON_PICKAXE)&&p.getDamageValue()==1,"Held pick or durability missing after save");
        WorkerTests.check(t,stock.isEmpty(),"Tools were not withdrawn");
        t.succeed();
    }
}
