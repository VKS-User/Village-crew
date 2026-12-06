package dev.settlement.workers;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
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
public final class BarrelStockTests {
    @GameTest(template="settlement_test")
    public static void barrelTreatsWarehouseLikeChest(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();var d=s.data();
        var rel=new BlockPos(6,1,7);var at=t.absolutePos(rel);
        t.setBlock(rel,Blocks.BARREL);
        var zone=Warehouse.create(l,d,s.owner(),at.below(),at.below());
        check(t,zone!=null&&Stocks.registered(l,v,at),"Barrel in stock zone was not registered");
        check(t,Stocks.available(l,v).stream().filter(at::equals).count()==1,"Barrel was missed or counted twice");
        var box=Stocks.at(l,v,at);
        check(t,box!=null&&box.getContainerSize()==27,"Barrel did not expose its vanilla 27 slots");
        check(t,Warehouse.setPriority(d,s.owner(),zone.id(),5),"Could not set barrel zone priority");
        check(t,Warehouse.setItem(d,s.owner(),zone.id(),Items.COAL,Warehouse.DENY),"Could not configure barrel zone filter");
        var coal=new ItemStack(Items.COAL,4);var bricks=new ItemStack(Items.BRICKS,12);
        check(t,at.equals(Stocks.depositTarget(l,v,at,List.of(bricks),Set.of())),"Priority barrel not picked");
        Stocks.deposit(l,v,at,box,coal);Stocks.deposit(l,v,at,box,bricks);
        check(t,coal.getCount()==4&&bricks.isEmpty()&&Stocks.count(l,v,Items.BRICKS)==12,"Deposits ignored filter or were lost");
        check(t,StockSummary.collect(l,v).rows().stream()
            .anyMatch(row->row.item().equals(Registry.ITEM.getKey(Items.BRICKS))&&row.count()==12),"Stock summary excluded barrel");
        check(t,Warehouse.remove(d,s.owner(),zone.id())&&!Stocks.registered(l,v,at)
            &&l.getBlockState(at).is(Blocks.BARREL)&&box.getItem(0).getCount()==12,"Zone removal removed barrel or contents");
        t.succeed();
    }
}
