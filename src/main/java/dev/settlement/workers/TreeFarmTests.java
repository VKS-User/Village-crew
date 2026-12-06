package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class TreeFarmTests {
    @GameTest(batch="isolated_tree_farm",template="settlement_test",timeoutTicks=690)
    public static void darkOakFarmUsesFourSaplingsAndLeavesGap(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var l=t.getLevel();var v=s.village();v.low=v.high=null;
        var area=v.workZones.add(WorkZones.Kind.TREE_FARM,t.absolutePos(new BlockPos(4,0,5)),
            t.absolutePos(new BlockPos(8,0,7)),TreeFarmJob.Species.DARK_OAK.ordinal(),0);
        WorkerTests.check(t,area!=null,"Could not mark designed tree farm");
        for(int x=4;x<=8;x++)for(int z=5;z<=7;z++){
            t.setBlock(new BlockPos(x,0,z),Blocks.DIRT);t.setBlock(new BlockPos(x,1,z),Blocks.AIR);
            t.setBlock(new BlockPos(x,2,z),Blocks.AIR);
        }
        var stock=Worker.stock(l,v);stock.setItem(0,new ItemStack(Items.DARK_OAK_SAPLING,8));
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(4,1,4));
        var job=new TreeFarmJob(w);
        t.succeedWhen(()->{
            long now=l.getGameTime();
            if(job.active())job.tick(l,s.data(),v,now);else job.start(l,s.data(),v,area,now);
            for(int x:new int[]{4,5,7,8})for(int z=5;z<=6;z++)
                WorkerTests.check(t,l.getBlockState(t.absolutePos(new BlockPos(x,1,z))).is(Blocks.DARK_OAK_SAPLING),
                    "Missing a valid dark oak footprint: "+x+","+z+" worker "+w.status()+" at "+w.blockPosition()+" stock="+stock.getItem(0)+" carried="+job.carried()+" issue="+TreeFarmJob.plantingIssue(l,s.data(),v,area,t.absolutePos(new BlockPos(x<6?4:7,1,5)),TreeFarmJob.Species.DARK_OAK,w.getUUID()));
            for(int z=5;z<=7;z++)WorkerTests.check(t,l.getBlockState(t.absolutePos(new BlockPos(6,1,z))).isAir(),"Gap was planted");
            WorkerTests.check(t,stock.getItem(0).isEmpty()&&job.carried().isEmpty(),"Dark-oak planting did not use physical saplings");
            var saved=new WorkZones();saved.load(v.workZones.save(),v);
            WorkerTests.check(t,saved.wasPlanted(area.id(),t.absolutePos(new BlockPos(4,1,5)))
                &&saved.wasPlanted(area.id(),t.absolutePos(new BlockPos(7,1,5))),"Planted ownership was not persisted");
        });
    }

    @GameTest(template="settlement_test",timeoutTicks=620)
    public static void onlyRecordedTreeIsHarvested(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var l=t.getLevel();var v=s.village();
        var area=v.workZones.add(WorkZones.Kind.TREE_FARM,t.absolutePos(new BlockPos(5,0,6)),
            t.absolutePos(new BlockPos(7,0,8)),TreeFarmJob.Species.BIRCH.ordinal(),0);
        WorkerTests.check(t,area!=null,"Could not mark harvest farm");
        var planted=WorkerTests.tree(t,5,6);var wild=WorkerTests.tree(t,6,6);
        v.workZones.planted(area.id(),planted);
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,1,6));
        w.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_AXE));
        var job=new TreeFarmJob(w);
        t.succeedWhen(()->{
            long now=l.getGameTime();
            if(job.active())job.tick(l,s.data(),v,now);else job.start(l,s.data(),v,area,now);
            WorkerTests.check(t,l.getBlockState(planted).isAir()&&l.getBlockState(planted.above(2)).isAir(),"Recorded tree not harvested");
            for(int y=0;y<3;y++)WorkerTests.check(t,l.getBlockState(wild.above(y)).is(Blocks.BIRCH_LOG),"Unrecorded neighbor was chopped");
            WorkerTests.check(t,w.hasItem(Items.BIRCH_LOG)&&w.getMainHandItem().getDamageValue()==3,"Missing real harvest or wrong tool wear");
        });
    }
}
