package dev.settlement.workers;

import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.registries.ForgeRegistries;
import static dev.settlement.workers.WorkerTests.check;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class StockDisplayTests {
    private static StockSummary.Row row(Item item,long count){
        return new StockSummary.Row(Warehouse.category(new ItemStack(item)),ForgeRegistries.ITEMS.getKey(item),count);
    }

    @GameTest(template="settlement_test")
    public static void stockDisplayRegroupsItemsWithoutChangingWarehouseRules(GameTestHelper t){
        var view=new StockSummary.View(List.of(row(Items.OAK_PLANKS,7),row(Items.STICK,5),row(Items.COBBLESTONE,9),
            row(Items.STONE_STAIRS,3),row(Items.BEEF,6),row(Items.COOKED_BEEF,4),row(Items.IRON_ORE,2)),false);
        var groups=StockDisplay.groups(view);
        check(t,groups.size()==3,"Missing display groups");
        var materials=groups.get(0);
        check(t,materials.category()==Warehouse.Category.BUILDING&&materials.count()==24,"Incorrect materials total");
        var wood=materials.subgroups().get(0);
        check(t,wood.section()==StockDisplay.Section.WOOD&&wood.items().size()==2&&wood.items().get(1).icon().is(Items.STICK)
            &&wood.count()==12,"Wood must include planks and sticks");
        var stone=materials.subgroups().get(1);
        check(t,stone.section()==StockDisplay.Section.STONE&&stone.items().size()==2&&stone.count()==12,"Stone must include cobble and stairs");
        var food=groups.get(1);
        check(t,food.subgroups().get(0).section()==StockDisplay.Section.RAW&&food.subgroups().get(0).count()==6
            &&food.subgroups().get(1).section()==StockDisplay.Section.PREPARED&&food.subgroups().get(1).count()==4,"Food groups mixed raw and cooked");
        check(t,groups.get(2).subgroups().get(0).section()==StockDisplay.Section.ORES,"Iron ore appeared under stone");
        check(t,Warehouse.category(new ItemStack(Items.COBBLESTONE))==Warehouse.Category.MINING
            &&Warehouse.category(new ItemStack(Items.STICK))==Warehouse.Category.MISC,"Display grouping changed warehouse rules");
        t.succeed();
    }
}
