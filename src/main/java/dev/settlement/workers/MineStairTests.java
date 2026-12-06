package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class MineStairTests {
    private static Worker prepare(GameTestHelper t,WorkerTests.Setup s,int depth){
        s.village().low=null;s.village().high=null;
        // Flat plateau on the east lane. The western entrance is already open.
        for(int x=3;x<=8;x++)for(int y=1;y<=3;y++)for(int z=5;z<=7;z++)
            t.setBlock(new BlockPos(x,y,z),Blocks.STONE);
        var area=MineJob.Area.of(t.absolutePos(new BlockPos(3,3,5)),t.absolutePos(new BlockPos(7,3,7)));
        check(t,s.data().setMine(s.owner(),area),"Cannot mark staircase");
        s.village().mineDepth=depth;
        var worker=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,4,6));
        worker.setOwner(s.owner());s.data().add(s.owner(),worker.getUUID());
        worker.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_PICKAXE));
        return worker;
    }

    @GameTest(template="settlement_test",timeoutTicks=690)
    public static void stairsLeaveSolidTreadsAndStopAtDepth(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var w=prepare(t,s,3);
        var plan=MineJob.Stair.of(s.village().mine,3);
        var target=plan.feet(3);
        var outside=target.offset(0,0,1);
        t.startSequence().thenWaitUntil(()->{
            check(t,l.getBlockState(target).isAir(),"Mine did not reach depth 3: "+w.status()+" at "+w.blockPosition());
            for(int step=1;step<=3;step++){
                var foot=plan.feet(step);
                check(t,l.getBlockState(foot.below()).isFaceSturdy(l,foot.below(),net.minecraft.core.Direction.UP),"A tread was removed");
                check(t,l.getBlockState(foot).isAir()&&l.getBlockState(foot.above()).isAir()&&l.getBlockState(foot.above(2)).isAir(),"Not enough stair clearance");
            }
        }).thenIdle(40).thenExecute(()->{
            check(t,l.getBlockState(outside).is(Blocks.STONE),"Removed a side wall");
            check(t,l.getBlockState(target.relative(plan.direction())).is(Blocks.STONE),"Dug beyond selected depth");
            check(t,s.data().mineClaims.isEmpty()||!s.data().mineClaims.containsValue(w.getUUID()),"Orphan mining claim");
        }).thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=240)
    public static void stairsDoNotDigTowardLiquidOrProtectedInventory(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var w=prepare(t,s,2);
        var plan=MineJob.Stair.of(s.village().mine,2);
        var first=plan.feet(1);
        // Chest in the first tread. Also put water beside a later cut.
        l.setBlockAndUpdate(first,Blocks.CHEST.defaultBlockState());
        var water=plan.feet(2).north();
        l.setBlockAndUpdate(water,Blocks.WATER.defaultBlockState());
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals("mine_stair_unsafe"),"Missing blocker status: "+w.status()))
          .thenIdle(40).thenExecute(()->{
              check(t,l.getBlockState(first).is(Blocks.CHEST),"Mined a container");
              check(t,l.getBlockState(plan.feet(2)).is(Blocks.STONE),"Skipped a blocked step to dig farther down");
          }).thenSucceed();
    }
}
