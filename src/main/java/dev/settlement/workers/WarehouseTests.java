package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class WarehouseTests {
    @GameTest(template="settlement_test")
    public static void warehouseFiltersAndPriority(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();var d=s.data();var player=s.owner();
        var near=new BlockPos(2,1,3);var high=new BlockPos(8,1,7);var future=new BlockPos(7,1,6);
        t.setBlock(near,Blocks.CHEST);t.setBlock(high,Blocks.CHEST);
        var a=t.absolutePos(near);var b=t.absolutePos(high);var c=t.absolutePos(future);
        var low=Warehouse.create(l,d,player,a.below(),a.below());
        var preferred=Warehouse.create(l,d,player,c.below(),b.below());
        check(t,low!=null&&preferred!=null,"Could not create warehouse zones");
        check(t,Warehouse.create(l,d,player,a,a)==null,"Overlapping warehouse admitted");
        check(t,Warehouse.create(l,d,player,a,a.east(16))==null,"Unbounded warehouse admitted");
        check(t,Warehouse.setPriority(d,player,preferred.id(),5),"Could not set priority");
        check(t,Warehouse.setDefault(d,player,preferred.id(),false),"Could not set whitelist");
        check(t,Warehouse.setCategory(d,player,preferred.id(),Warehouse.Category.MINING.ordinal(),Warehouse.ALLOW),"Could not allow mining");
        check(t,Warehouse.setItem(d,player,preferred.id(),Items.COAL,Warehouse.DENY),"Could not deny item");
        var stone=new ItemStack(Items.COBBLESTONE);var coal=new ItemStack(Items.COAL);
        check(t,Objects.equals(Stocks.depositTarget(l,v,a,List.of(stone),Set.of()),b),"High-priority warehouse did not win");
        check(t,Objects.equals(Stocks.depositTarget(l,v,a,List.of(coal),Set.of()),a),"Individual deny did not override category");
        var remote=Stocks.at(l,v,b);
        for(int i=0;i<remote.getContainerSize();i++)remote.setItem(i,new ItemStack(Items.STONE,64));
        check(t,Objects.equals(Stocks.depositTarget(l,v,a,List.of(stone),Set.of()),a),"Full warehouse did not fall back");
        Stocks.deposit(l,v,b,remote,coal);
        check(t,coal.getCount()==1,"Rejected deposit consumed its item");
        var restored=SettlementData.load(d.save(new CompoundTag())).get(player);
        var saved=restored.warehouses.get(preferred.id());
        check(t,saved!=null&&saved.priority()==5&&saved.permits(stone)&&!saved.permits(coal),"Warehouse lost filters after reload");
        check(t,Stocks.registered(l,v,v.stock)&&Stocks.available(l,v).contains(v.stock),"Old stock ceased operating");
        t.setBlock(future,Blocks.CHEST);
        t.runAfterDelay(21,()->{
            check(t,Stocks.available(l,v).contains(c),"Newly added warehouse chest not discovered");
            check(t,Warehouse.remove(d,player,preferred.id())&&!Stocks.registered(l,v,c)&&l.getBlockState(c).is(Blocks.CHEST),"Removing zone changed chest or left it assigned");
            t.succeed();
        });
    }

    @GameTest(template="settlement_test")
    public static void wholeDoubleChestAndOtherOwnerProtection(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var d=s.data();var v=s.village();
        // Vanilla connected direction for a north-facing left half is EAST.
        var left=new BlockPos(6,1,7);var right=left.east();
        var face=Direction.NORTH;
        var state=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,face);
        t.setBlock(left,state.setValue(ChestBlock.TYPE,ChestType.LEFT));
        t.setBlock(right,state.setValue(ChestBlock.TYPE,ChestType.RIGHT));
        var a=t.absolutePos(left);var b=t.absolutePos(right);
        check(t,Warehouse.create(l,d,s.owner(),a.below(),b.below())!=null,"Bounded double chest warehouse rejected");
        check(t,Stocks.registered(l,v,a)&&Stocks.registered(l,v,b)&&Stocks.at(l,v,a).getContainerSize()==54,"Double chest not registered as one");
        check(t,Stocks.positions(l,v).stream().filter(p->p.equals(a)||p.equals(b)).count()==1,"Double chest counted twice");
        var stranger=UUID.randomUUID();d.create(stranger,v.bell);
        check(t,Warehouse.create(l,d,stranger,a.below(),b.below())==null,"Foreign warehouse overlap allowed");
        check(t,Warehouse.create(l,d,stranger,v.stock.below(),v.stock.below())==null,"Foreign old stock seized by zone");
        t.succeed();
    }
}
