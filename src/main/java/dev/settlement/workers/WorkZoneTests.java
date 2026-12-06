package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder(SettlementMod.ID)
@net.minecraftforge.gametest.PrefixGameTestTemplate(false)
public final class WorkZoneTests {
    @GameTest(template="settlement_test",timeoutTicks=750)
    public static void twoWildForestsWorkWithoutSaplings(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var v=s.village();v.low=v.high=null;
        var left=WorkerTests.tree(t,3,7);var right=WorkerTests.tree(t,7,7);var outside=WorkerTests.tree(t,9,9);
        WorkerTests.check(t,v.workZones.add(WorkZones.Kind.WILD_FOREST,left,left,0,0)!=null&&
            v.workZones.add(WorkZones.Kind.WILD_FOREST,right,right,0,0)!=null,"Could not mark opposite forests");
        WorkerTests.worker(t,s,3,2);WorkerTests.worker(t,s,7,2);
        t.succeedWhen(()->{
            var l=t.getLevel();
            WorkerTests.check(t,WorkerTests.stockCount(t,s,Items.BIRCH_LOG)==6,"Both forest trips did not deposit 6 logs");
            WorkerTests.check(t,l.isEmptyBlock(left)&&l.isEmptyBlock(right)&&l.getBlockState(outside).is(Blocks.BIRCH_LOG),"Wild cutting replanted or left boundary");
            WorkerTests.check(t,WorkerTests.stockCount(t,s,Items.BIRCH_SAPLING)==0,"Invented saplings");
        });
    }
    @GameTest(template="settlement_test")
    public static void areaSettingsAreIndependentAndOldForestMigrates(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var v=s.village();
        var a=t.absolutePos(new BlockPos(2,1,7));var b=t.absolutePos(new BlockPos(4,1,9));
        var c=t.absolutePos(new BlockPos(6,1,6));var d=t.absolutePos(new BlockPos(8,1,8));
        var first=v.workZones.add(WorkZones.Kind.FIELD,a,b,0,0);
        var second=v.workZones.add(WorkZones.Kind.FIELD,c,d,1,0);
        WorkerTests.check(t,first!=null&&second!=null&&!first.equals(second),"Fields replaced each other");
        WorkerTests.check(t,v.workZones.configure(first.id(),2,0)&&v.workZones.get(second.id()).option()==1,"Editing one field changed another");
        var save=s.data().save(new CompoundTag());
        var loaded=SettlementData.load(save).get(s.owner());
        WorkerTests.check(t,WorkZones.fields(loaded).size()==2&&loaded.workZones.get(first.id()).option()==2,"Areas did not survive reload");
        loaded.workZones.remove(second.id());
        WorkerTests.check(t,WorkZones.fields(loaded).size()==1,"Failed to remove just one zone");
        for(var row:save.getList("Villages",10)){
            var record=(CompoundTag)row;if(record.getUUID("Owner").equals(s.owner()))record.remove("WorkZones");
        }
        var migrated=SettlementData.load(save).get(s.owner());
        WorkerTests.check(t,migrated.low==null&&migrated.workZones.positions(WorkZones.Kind.WILD_FOREST).size()==1,"Legacy forest not migrated");
        t.succeed();
    }
    @GameTest(template="settlement_test")
    public static void threeFurnacesHaveIndependentVanillaCatalogs(GameTestHelper t){
        var l=t.getLevel();
        var normal=Crafting.catalog(l,Crafting.Station.FURNACE);
        var smoker=Crafting.catalog(l,Crafting.Station.SMOKER);
        var blast=Crafting.catalog(l,Crafting.Station.BLAST);
        WorkerTests.check(t,normal.contains(Items.COOKED_BEEF)&&normal.contains(Items.IRON_INGOT)&&normal.contains(Items.GLASS),"Ordinary smelting recipe missing");
        WorkerTests.check(t,smoker.contains(Items.COOKED_BEEF)&&!smoker.contains(Items.IRON_INGOT),"Smoker accepted metal");
        WorkerTests.check(t,blast.contains(Items.IRON_INGOT)&&!blast.contains(Items.COOKED_BEEF)&&!blast.contains(Items.GLASS),"Blast furnace accepted food or glass");
        t.succeed();
    }
    @GameTest(template="settlement_test",timeoutTicks=520)
    public static void oneWorkerHarvestsTwoIndependentPlots(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var v=s.village();v.low=v.high=null;
        var a=new BlockPos(3,1,7);var b=new BlockPos(7,1,7);
        t.setBlock(a,Blocks.FARMLAND);t.setBlock(b,Blocks.FARMLAND);
        var wheat=Blocks.WHEAT.defaultBlockState().setValue(net.minecraft.world.level.block.CropBlock.AGE,7);
        var carrots=Blocks.CARROTS.defaultBlockState().setValue(net.minecraft.world.level.block.CarrotBlock.AGE,7);
        t.setBlock(a.above(),wheat);t.setBlock(b.above(),carrots);
        t.setBlock(a.east(),Blocks.WATER);t.setBlock(b.east(),Blocks.WATER);
        var first=t.absolutePos(a);var second=t.absolutePos(b);
        WorkerTests.check(t,v.workZones.add(WorkZones.Kind.FIELD,first,first,Fields.Crop.WHEAT.ordinal(),0)!=null
            &&v.workZones.add(WorkZones.Kind.FIELD,second,second,Fields.Crop.CARROT.ordinal(),0)!=null,"Field marking prevented independent crops");
        for(var kind:WorkPriorities.COLUMNS)v.priorities.set(kind.ordinal(),0);
        v.priorities.set(WorkPriorities.Kind.HARVEST.ordinal(),1);
        WorkerTests.worker(t,s,4,3);
        t.succeedWhen(()->WorkerTests.check(t,WorkerTests.stockCount(t,s,Items.WHEAT)>=1
            &&WorkerTests.stockCount(t,s,Items.CARROT)>=1,"Worker did not deliver both distinct crops"));
    }
}
