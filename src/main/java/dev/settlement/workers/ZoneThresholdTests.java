package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class ZoneThresholdTests {
    private static WorkZones.Area zone(GameTestHelper t,SettlementData.Village v,WorkZones.Kind kind,int option,int size){
        var at=t.absolutePos(new BlockPos(6,0,6));
        return v.workZones.add(kind,at,at.offset(size,0,size),option,0L);
    }

    @GameTest(template="settlement_test")
    public static void thresholdsUseRegisteredStockAndPersist(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        var fish=zone(t,v,WorkZones.Kind.FISH,0,2);var pen=zone(t,v,WorkZones.Kind.PADDOCK,0,2);
        var trees=zone(t,v,WorkZones.Kind.TREE_FARM,TreeFarmJob.Species.SPRUCE.ordinal(),2);
        var field=zone(t,v,WorkZones.Kind.FIELD,Fields.Crop.CARROT.ordinal(),2);
        for(var a:new WorkZones.Area[]{fish,pen,trees,field})
            check(t,a!=null&&v.workZones.setThreshold(a.id(),8),"Could not configure test thresholds");
        var c=Worker.stock(l,v);
        c.setItem(0,new ItemStack(Items.COD,4));c.setItem(1,new ItemStack(Items.SALMON,4));
        c.setItem(2,new ItemStack(Items.WHITE_WOOL,5));c.setItem(3,new ItemStack(Items.BLUE_WOOL,3));
        c.setItem(4,new ItemStack(Items.OAK_LOG,32));c.setItem(5,new ItemStack(Items.SPRUCE_LOG,7));
        c.setItem(6,new ItemStack(Items.POTATO,16));c.setItem(7,new ItemStack(Items.CARROT,8));
        var ignored=t.absolutePos(new BlockPos(7,1,3));l.setBlockAndUpdate(ignored,Blocks.CHEST.defaultBlockState());
        Stocks.at(l,v,ignored).setItem(0,new ItemStack(Items.SPRUCE_LOG,64));
        check(t,WorkZones.thresholdReached(l,v,v.workZones.get(fish.id()))&&WorkZones.thresholdReached(l,v,v.workZones.get(pen.id()))
            &&WorkZones.thresholdReached(l,v,v.workZones.get(field.id()))&&!WorkZones.thresholdReached(l,v,v.workZones.get(trees.id())),
            "Wrong category, wrong colors, wrong species or counted unregistered stock");
        c.setItem(1,new ItemStack(Items.COOKED_SALMON,4));
        check(t,!WorkZones.thresholdReached(l,v,v.workZones.get(fish.id())),"Cooked fish counted toward raw fish");
        c.getItem(5).grow(1);
        check(t,WorkZones.thresholdReached(l,v,v.workZones.get(trees.id())),"Exact tree species quantity not recognized");
        check(t,!v.workZones.setThreshold(pen.id(),-1)&&!v.workZones.setThreshold(pen.id(),WorkZones.MAX_THRESHOLD+1),"Accepted invalid threshold");
        check(t,v.workZones.configure(field.id(),Fields.Crop.CARROT.ordinal(),0),"Normal field edit failed");
        var restored=new WorkZones();restored.load(v.workZones.save(),v);
        check(t,restored.get(field.id()).threshold()==8&&restored.get(fish.id()).threshold()==8,"Field config or reload lost the limit");
        check(t,v.workZones.setThreshold(pen.id(),0)&&!WorkZones.thresholdReached(l,v,v.workZones.get(pen.id())),"Zero must disable threshold");
        t.succeed();
    }

    @GameTest(template="settlement_test")
    public static void saturatedFieldYieldsSchedulingToAnUnsaturatedField(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        var blocked=new BlockPos(4,0,6);var allowed=new BlockPos(7,0,6);
        for(var p:new BlockPos[]{blocked,allowed}){
            t.setBlock(p,Blocks.FARMLAND);
            t.setBlock(p.above(),Blocks.CARROTS.defaultBlockState().setValue(net.minecraft.world.level.block.CarrotBlock.AGE,7));
        }
        var a=v.workZones.add(WorkZones.Kind.FIELD,t.absolutePos(blocked),t.absolutePos(blocked),Fields.Crop.CARROT.ordinal(),0);
        var b=v.workZones.add(WorkZones.Kind.FIELD,t.absolutePos(allowed),t.absolutePos(allowed),Fields.Crop.CARROT.ordinal(),0);
        check(t,a!=null&&b!=null&&v.workZones.setThreshold(a.id(),1),"Setup field thresholds");
        Worker.stock(l,v).setItem(0,new ItemStack(Items.CARROT,2));
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(6,1,6));var job=new FarmJob(w);
        check(t,job.start(l,s.data(),v,l.getGameTime(),true),"Other marked field failed to claim when first was saturated");
        check(t,!s.data().fieldClaims.containsKey(t.absolutePos(blocked).asLong())
            &&w.getUUID().equals(s.data().fieldClaims.get(t.absolutePos(allowed).asLong())),"Wrong field claimed");
        job.clear(s.data());
        t.succeed();
    }
    @GameTest(template="settlement_test")
    public static void woolThresholdDoesNotBlockOtherAnimalCare(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        var area=zone(t,v,WorkZones.Kind.PADDOCK,0,3);
        check(t,area!=null&&v.workZones.setThreshold(area.id(),1),"Setup paddock limit");
        var p=v.workZones.get(area.id()).pen();
        t.spawn(net.minecraft.world.entity.EntityType.SHEEP,new BlockPos(6,1,6)).setNoAi(true);
        var sheep=t.spawn(net.minecraft.world.entity.EntityType.SHEEP,new BlockPos(7,1,6));sheep.setNoAi(true);
        var stock=Worker.stock(l,v);stock.setItem(0,new ItemStack(Items.WHITE_WOOL));stock.setItem(1,new ItemStack(Items.SHEARS));
        stock.setItem(2,new ItemStack(Items.WHEAT,2));
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(6,1,5));var care=new Husbandry(w);
        check(t,care.start(l,s.data(),v,l.getGameTime()),"Wool quota incorrectly blocks breeding");
        check(t,"animal_get_feed".equals(w.status()),"At the wool quota the first job must be feeding, not shearing: "+w.status());
        care.clear(s.data());
        t.succeed();
    }

}
