package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class Patch44Tests {
    private static Worker prepareVolume(GameTestHelper t,WorkerTests.Setup s,int ladders){
        var v=s.village();v.low=v.high=null;
        for(int x=2;x<=9;x++)for(int z=2;z<=9;z++)for(int y=1;y<=3;y++)t.setBlock(new BlockPos(x,y,z),Blocks.STONE);
        v.stock=t.absolutePos(new BlockPos(2,4,3));t.setBlock(new BlockPos(2,4,3),Blocks.CHEST);
        var a=t.absolutePos(new BlockPos(5,3,6));var b=t.absolutePos(new BlockPos(7,3,8));
        check(t,s.data().setMine(s.owner(),MineJob.Area.of(a,b)),"Cannot mark volume");
        v.mineVolume=true;v.mineDepth=2;v.mineOrigin=a;
        if(ladders>0)Worker.stock(t.getLevel(),v).setItem(0,new ItemStack(Items.LADDER,ladders));
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,4,4));
        w.setOwner(s.owner());s.data().add(s.owner(),w.getUUID());
        w.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_PICKAXE));
        return w;
    }
    @GameTest(template="settlement_test",timeoutTicks=1100)
    public static void excavatesAllColumnsLeavesNativeExitAndReturns(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();var w=prepareVolume(t,s,2);
        var shaft=VolumeMine.findShaft(l,v);
        check(t,shaft!=null,"Missing workable plan");
        t.startSequence().thenWaitUntil(()->{
            for(int x=v.mine.low().getX();x<=v.mine.high().getX();x++)for(int z=v.mine.low().getZ();z<=v.mine.high().getZ();z++)
                for(int y=shaft.bottom();y<=shaft.top().getY();y++){
                    var p=new BlockPos(x,y,z);
                    check(t,p.equals(shaft.at(y))?shaft.placed(l,y):l.isEmptyBlock(p),
                        "Unexcavated "+p+" worker "+w.status()+" at "+w.blockPosition());
                    check(t,l.getBlockState(new BlockPos(x,shaft.bottom()-1,z)).is(Blocks.STONE),"Removed bearing floor");
                }
            check(t,l.getBlockState(shaft.wall(shaft.bottom())).is(Blocks.STONE),"Removed external backing");
            check(t,stockCount(t,s,Items.LADDER)==0,"Supplies were not used");
        }).thenWaitUntil(()->check(t,w.blockPosition().getY()>=shaft.top().getY()+1&&stockCount(t,s,Items.COBBLESTONE)==18,
            "Worker did not climb out and deliver: "+w.status()+" at "+w.blockPosition())).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=1100)
    public static void volumePreservesExistingLadderAndBacking(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();var w=prepareVolume(t,s,1);
        var shaft=VolumeMine.findShaft(l,v);
        check(t,shaft!=null,"Missing workable plan");
        l.setBlockAndUpdate(shaft.top(),shaft.rung());
        var mark=v.mine;
        check(t,s.data().setMine(s.owner(),null),"Cannot clear legacy mark");
        check(t,v.workZones.add(WorkZones.Kind.MINE,mark.low(),mark.high(),2,MinePatterns.Mode.VOLUME.ordinal())!=null,
            "Cannot mark excavation through work zones");

        var ladder=t.absolutePos(new BlockPos(6,3,7));
        var backing=ladder.east();
        var rung=Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,net.minecraft.core.Direction.WEST);
        l.setBlockAndUpdate(ladder,rung);
        var target=t.absolutePos(new BlockPos(7,2,8));

        t.startSequence().thenWaitUntil(()->{
            check(t,l.isEmptyBlock(target)&&shaft.placed(l,shaft.bottom()),
                "Existing ladder blocked excavation: "+w.status()+" at "+w.blockPosition());
            check(t,l.getBlockState(ladder).equals(rung),"Removed an existing ladder");
            check(t,l.getBlockState(backing).is(Blocks.STONE),"Removed backing for an existing ladder");
            check(t,shaft.placed(l,shaft.top().getY()),"Removed the shaft entrance");
        }).thenWaitUntil(()->check(t,w.blockPosition().getY()>shaft.top().getY()&&stockCount(t,s,Items.COBBLESTONE)==15,
            "Worker did not climb out and deliver: "+w.status()+" at "+w.blockPosition())).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=1100)
    public static void volumeStillStopsAtProtectedContainer(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var w=prepareVolume(t,s,2);
        var chest=t.absolutePos(new BlockPos(6,3,7));
        var below=t.absolutePos(new BlockPos(7,2,8));
        l.setBlockAndUpdate(chest,Blocks.CHEST.defaultBlockState());
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals("mine_stair_unsafe"),
            "No protected block diagnosis: "+w.status())).thenIdle(40).thenExecute(()->{
                check(t,l.getBlockState(chest).is(Blocks.CHEST),"Mined a container");
                check(t,l.getBlockState(below).is(Blocks.STONE),"Dug deeper despite the protected block");
            }).thenSucceed();
    }
    @GameTest(template="settlement_test",batch="isolated_mine_deepening",timeoutTicks=2450)
    public static void increasingDepthExtendsWorkingShaft(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=v.high=null;
        for(int x=2;x<=9;x++)for(int z=2;z<=9;z++)for(int y=1;y<=6;y++)
            t.setBlock(new BlockPos(x,y,z),Blocks.STONE);
        v.stock=t.absolutePos(new BlockPos(2,7,3));t.setBlock(new BlockPos(2,7,3),Blocks.CHEST);
        var a=t.absolutePos(new BlockPos(5,6,6));var b=t.absolutePos(new BlockPos(7,6,8));
        var zone=v.workZones.add(WorkZones.Kind.MINE,a,b,2,MinePatterns.Mode.VOLUME.ordinal());
        check(t,zone!=null,"Cannot mark shallow mine");
        var ore=t.absolutePos(new BlockPos(6,2,7));
        l.setBlockAndUpdate(ore,Blocks.IRON_ORE.defaultBlockState());
        Worker.stock(l,v).setItem(0,new ItemStack(Items.LADDER,5));
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,7,4));
        w.setOwner(s.owner());s.data().add(s.owner(),w.getUUID());
        w.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_PICKAXE));
        var shaft=new VolumeMine.Shaft(a,net.minecraft.core.Direction.SOUTH,5);
        var rockOutside=t.absolutePos(new BlockPos(7,1,7));
        t.startSequence().thenWaitUntil(()->{
            check(t,stockCount(t,s,Items.COBBLESTONE)==18&&w.status().equals("mine_volume_complete"),
                "Initial mine not complete: "+w.status()+" at "+w.blockPosition());
            check(t,l.getBlockState(ore).is(Blocks.IRON_ORE),"Mined beyond initial depth");
            check(t,shaft.placed(l,a.getY())&&shaft.placed(l,a.getY()-1),"Wrong initial shaft");
        }).thenExecute(()->{
            check(t,v.workZones.configure(zone.id(),5,zone.settings()),"Cannot deepen the existing zone");
        }).thenWaitUntil(()->{
            check(t,stockCount(t,s,Items.RAW_IRON)==1&&stockCount(t,s,Items.COBBLESTONE)==44
                    &&w.status().equals("mine_volume_complete"),
                "Extended mine did not finish and deliver: "+w.status()+" at "+w.blockPosition()
                +" ore="+l.getBlockState(ore)+" stone="+stockCount(t,s,Items.COBBLESTONE));
            for(int y=a.getY();y>=shaft.bottom();y--)check(t,shaft.placed(l,y),"Shaft changed or lost rung "+y);
            check(t,l.getBlockState(rockOutside).is(Blocks.STONE),"Removed bearing floor");
        }).thenIdle(80).thenExecute(()->{
            check(t,w.blockPosition().getY()>a.getY(),"Worker went back into the completed shaft");
            check(t,s.data().mineClaims.isEmpty()||!s.data().mineClaims.containsValue(w.getUUID()),"Left stale mine claim");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=260)
    public static void noLadderNoTrap(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var w=prepareVolume(t,s,0);var shaft=VolumeMine.findShaft(l,s.village());
        check(t,shaft!=null,"Bad fixture");
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals("mine_ladders"),"Missing ladder diagnosis: "+w.status()))
            .thenIdle(20).thenExecute(()->check(t,l.getBlockState(shaft.top()).is(Blocks.STONE),"Dug a shaft without a ladder")).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=500)
    public static void threeRipeTilesBeforeOneDelivery(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=v.high=null;
        var a=t.absolutePos(new BlockPos(4,1,7));var b=a.east(2);
        for(int i=0;i<3;i++){
            var p=a.east(i);l.setBlockAndUpdate(p,Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7));
        }
        l.setBlockAndUpdate(a.above(3),Blocks.GLOWSTONE.defaultBlockState());
        l.setBlockAndUpdate(b.above(3),Blocks.GLOWSTONE.defaultBlockState());
        var water=a.north();
        for(var border:java.util.List.of(water.north(),water.west(),water.east()))l.setBlockAndUpdate(border,Blocks.DIRT.defaultBlockState());
        l.setBlockAndUpdate(water,Blocks.WATER.defaultBlockState());
        var w=worker(t,s,3,4);
        t.startSequence().thenWaitUntil(()->{
            for(int i=0;i<3;i++)check(t,l.getRawBrightness(a.east(i).above(),0)>=8,"Field fixture still dark");
        }).thenExecute(()->{
            for(int i=0;i<3;i++)l.setBlockAndUpdate(a.east(i).above(),Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE,7));
            check(t,s.data().setField(s.owner(),Fields.of(a,b,Fields.Crop.WHEAT)),"Field mark rejected");
        }).thenWaitUntil(()->{
            check(t,stockCount(t,s,Items.WHEAT)==0,"Returned to stock after one crop");
            check(t,l.isEmptyBlock(a.above())&&l.isEmptyBlock(a.east().above())&&l.isEmptyBlock(b.above()),"Harvest pending: "+w.status());
        }).thenWaitUntil(()->check(t,stockCount(t,s,Items.WHEAT)==3,"Batch not delivered: "+stockCount(t,s,Items.WHEAT)+" / "+w.status()+" at "+w.blockPosition()+" carries="+w.hasItem(Items.WHEAT))).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=625)
    public static void connectedAndThinDemolitionIsOneEquippedBatch(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        var first=t.absolutePos(new BlockPos(4,1,7));var second=first.east();var carpet=second.east();var sand=carpet.east();
        l.setBlockAndUpdate(first,Blocks.OAK_FENCE.defaultBlockState().setValue(CrossCollisionBlock.EAST,true));
        l.setBlockAndUpdate(second,Blocks.OAK_FENCE.defaultBlockState().setValue(CrossCollisionBlock.WEST,true));
        l.setBlockAndUpdate(carpet,Blocks.WHITE_CARPET.defaultBlockState());l.setBlockAndUpdate(sand,Blocks.SAND.defaultBlockState());
        var targets=java.util.List.of(first,second,carpet,sand);
        Worker.stock(l,v).setItem(0,new ItemStack(Items.IRON_AXE));
        check(t,Demolition.mark(l,s.data(),v,first,sand)==null&&Demolition.view(v).cells().size()==4,"Ordinary targets were not all marked");
        check(t,Demolition.activate(l,s.data(),v)==null,"Could not confirm ordinary demolition");
        var w=worker(t,s,3,2);
        t.startSequence().thenWaitUntil(()->{
            check(t,stockCount(t,s,Items.OAK_FENCE)==0&&stockCount(t,s,Items.WHITE_CARPET)==0&&stockCount(t,s,Items.SAND)==0,"Worker returned before finishing the batch");
            check(t,targets.stream().allMatch(at->l.getBlockState(at).isAir()),"Expected all four to be demolished: "+w.status());
        }).thenWaitUntil(()->{
            check(t,stockCount(t,s,Items.OAK_FENCE)==2&&stockCount(t,s,Items.WHITE_CARPET)==1&&stockCount(t,s,Items.SAND)==1,"Batch salvage not deposited: "+w.status());
        }).thenExecute(()->check(t,v.demolition==null&&targets.stream().noneMatch(at->s.data().demolitionClaims.containsKey(at.asLong())),
            "Leaked demolition order or reservation")).thenSucceed();
    }
    @GameTest(template="settlement_test")
    public static void sourceChoosesRealBatchInsteadOfNamedSingleton(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();var far=t.absolutePos(new BlockPos(8,1,6));
        t.setBlock(new BlockPos(8,1,6),Blocks.CHEST);v.extraStocks.add(far);
        var named=new ItemStack(Items.BIRCH_SAPLING);named.setHoverName(net.minecraft.network.chat.Component.literal("Keep"));
        Worker.stock(l,v).setItem(0,named);
        var other=Stocks.at(l,v,far);other.setItem(0,named.copy());other.setItem(1,new ItemStack(Items.BIRCH_SAPLING,16));
        check(t,far.equals(Stocks.pickSupplies(l,v,v.stock,Items.BIRCH_SAPLING,4,java.util.Set.of())),"Selected singleton");
        var selected=Blueprints.take(other,Items.BIRCH_SAPLING,4);
        check(t,selected.getCount()==4&&!selected.hasCustomHoverName()&&other.getItem(0).hasCustomHoverName(),"Took tagged singleton or lost it");
        t.succeed();
    }

    @GameTest(template="settlement_test",timeoutTicks=535)
    public static void forestCanTakeUprightTrunkWithoutOutsideBranch(GameTestHelper t){
        var s=setup(t,1);var l=t.getLevel();var root=tree(t,5,7);
        var branch=root.above(2).east();
        l.setBlockAndUpdate(branch,Blocks.BIRCH_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,net.minecraft.core.Direction.Axis.X));
        check(t,s.data().setForest(s.owner(),root,root),"Mark was rejected");
        var w=worker(t,s,4,3);
        t.startSequence().thenWaitUntil(()->check(t,l.getBlockState(root).is(Blocks.BIRCH_SAPLING),"Safe trunk stayed uncut: "+w.status()+" root="+l.getBlockState(root)+" loc="+w.blockPosition()+" alive="+w.isAlive()))
            .thenExecute(()->check(t,l.getBlockState(branch).is(Blocks.BIRCH_LOG),"Logging touched outside branch"))
            .thenSucceed();
    }
}
