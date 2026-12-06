package dev.settlement.workers;

import java.util.Arrays;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.check;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class CargoLimitTests {
    @GameTest(template="settlement_test")
    public static void mixedHaulSplitsRoomAndReallocatesShortfall(GameTestHelper t){
        var source=new SimpleContainer(5);
        var destination=new SimpleContainer(4);
        source.setItem(0,new ItemStack(Items.OAK_PLANKS,8));
        source.setItem(1,new ItemStack(Items.OAK_PLANKS,56));
        source.setItem(2,new ItemStack(Items.BIRCH_PLANKS,64));
        var preview=HaulJob.mixed(source,destination,32,s->true,false);
        check(t,preview.stream().filter(s->s.is(Items.OAK_PLANKS)).mapToInt(ItemStack::getCount).sum()==16
            &&preview.stream().filter(s->s.is(Items.BIRCH_PLANKS)).mapToInt(ItemStack::getCount).sum()==16
            &&CargoLimit.count(source)==128,"Mixed preview should be 16/16 and read-only");
        source.setItem(2,new ItemStack(Items.BIRCH_PLANKS,5));
        var taken=HaulJob.mixed(source,destination,32,s->true,true);
        check(t,CargoLimit.count(taken)==32&&CargoLimit.count(source)==37&&CargoLimit.count(destination)==0,
            "Mixed pickup did not return unused allocation or conserve items");
        check(t,Arrays.equals(CargoLimit.split(32,64,5),new int[]{27,5}),"Unequal demand did not return leftover capacity");
        t.succeed();
    }

    @GameTest(template="settlement_test")
    public static void mixedHaulSharesActualDestinationCapacity(GameTestHelper t){
        var source=new SimpleContainer(3);var destination=new SimpleContainer(2);
        source.setItem(0,new ItemStack(Items.OAK_PLANKS,64));
        source.setItem(1,new ItemStack(Items.BIRCH_PLANKS,64));
        source.setItem(2,new ItemStack(Items.BREAD,12));
        destination.setItem(0,new ItemStack(Items.BIRCH_PLANKS,60));
        var picked=HaulJob.mixed(source,destination,15,s->!s.is(Items.BREAD),true);
        check(t,CargoLimit.count(picked)==15&&picked.stream().filter(s->s.is(Items.BIRCH_PLANKS)).mapToInt(ItemStack::getCount).sum()==4
            &&source.getItem(2).getCount()==12,"Mixed loading overfilled a destination or ignored filters");
        t.succeed();
    }
    @GameTest(template="settlement_test")
    public static void artisanAccountsForExpandedProductsWithoutTakingExtraInputs(GameTestHelper t){
        var s=WorkerTests.workshop(t);var level=t.getLevel();var v=s.village();
        var box=Worker.stock(level,v);box.setItem(0,new ItemStack(Items.OAK_LOG,16));
        check(t,Crafting.add(level,s.data(),v,Items.OAK_PLANKS,36,false)==null,"Could not queue planks");
        var order=v.crafts.values().iterator().next();
        // Five operations grow five logs into twenty planks; the sixth would exceed an already occupied carrier.
        var plans=Crafting.takeBatch(level,v,v.stock,box,order,20);
        check(t,plans.size()==5&&WorkerTests.stockCount(t,s,Items.OAK_LOG)==11&&Crafting.peakFits(plans,20),
            "Craft planning withdrew beyond carrier room or did not account for output growth");
        t.succeed();
    }
}
