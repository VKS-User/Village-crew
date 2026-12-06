package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class StockAccessTests {
    @GameTest(template="settlement_test")
    public static void doubleChestCanBeReachedFromNoncanonicalHalf(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        var a=t.absolutePos(new BlockPos(4,1,7));var b=a.east();
        var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH);
        l.setBlockAndUpdate(a,chest.setValue(ChestBlock.TYPE,ChestType.LEFT));
        l.setBlockAndUpdate(b,chest.setValue(ChestBlock.TYPE,ChestType.RIGHT));
        var w=worker(t,s,7,7);
        check(t,Stocks.canonical(l,b).equals(a)&&!w.adjacent(a,false)&&w.adjacent(b,false),"Test must place resident beside only far half");
        check(t,Stocks.accessible(l,w,a),"Canonical warehouse target could not be reached from its other half");
        check(t,Stocks.approaches(l,w,a).contains(t.absolutePos(new BlockPos(7,1,7))),"Other side not used for route");
        t.succeed();
    }

    @GameTest(template="settlement_test")
    public static void warehouseCornersUseXzOnlyWithoutCapturingUpperChests(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        var a=t.absolutePos(new BlockPos(6,0,6));var b=t.absolutePos(new BlockPos(9,5,8));
        var chest=t.absolutePos(new BlockPos(8,1,7));var upstairs=chest.above(4);
        l.setBlockAndUpdate(chest,Blocks.CHEST.defaultBlockState());
        l.setBlockAndUpdate(upstairs,Blocks.CHEST.defaultBlockState());
        var zone=Warehouse.create(l,s.data(),s.owner(),a,b);
        check(t,zone!=null&&zone.high().getY()==a.getY()+2&&zone.contains(chest),"Second click height changed the warehouse anchor");
        check(t,Stocks.registered(l,s.village(),chest)&&!Stocks.registered(l,s.village(),upstairs),"Warehouse claimed upstairs chest");
        t.succeed();
    }

    @GameTest(template="settlement_test")
    public static void haulersCombineCompatibleSlotsWithoutOverfilling(GameTestHelper t){
        var from=new SimpleContainer(4);var to=new SimpleContainer(2);
        from.setItem(0,new ItemStack(Items.OAK_PLANKS,1));
        from.setItem(1,new ItemStack(Items.OAK_PLANKS,18));
        var named=new ItemStack(Items.OAK_PLANKS,20);
        named.getOrCreateTag().putBoolean("tagged",true);
        from.setItem(2,named);
        from.setItem(3,new ItemStack(Items.OAK_PLANKS,12));
        to.setItem(0,new ItemStack(Items.OAK_PLANKS,38));
        to.setItem(1,new ItemStack(Items.DIRT,64));
        var parcel=HaulJob.pickup(from,to,0);
        check(t,parcel.is(Items.OAK_PLANKS)&&parcel.getCount()==26,"Only one source slot was used or destination overfilled");
        check(t,from.getItem(2).getCount()==20&&from.getItem(3).getCount()==5,"Tagged stacks were merged or extra cargo was lost");
        t.succeed();
    }
}
