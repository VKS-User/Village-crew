package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class Patch42Tests {
    @GameTest(template="settlement_test",timeoutTicks=470)
    public static void oneItemBuildsAnOrientedBedOnlyAfterConfirmation(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        var foot=t.absolutePos(new BlockPos(4,1,7));var head=foot.east();
        int kind=Blueprints.orientedBed(Blueprints.type(Blocks.RED_BED),Direction.EAST);
        l.setBlockAndUpdate(head,Blocks.COBBLESTONE.defaultBlockState());
        check(t,"occupied".equals(Blueprints.draft(l,s.data(),v,foot,kind))&&v.projects.isEmpty(),"Partially accepted an obstructed bed");
        l.removeBlock(head,false);
        check(t,Blueprints.draft(l,s.data(),v,foot,kind)==null,"Bed did not enter the draft");
        var q=v.projects.values().iterator().next();
        check(t,q.cells.keySet().containsAll(java.util.Set.of(foot,head))&&q.cells.size()==2,"Bed did not reserve both parts");
        var saved=SettlementData.load(s.data().save(new CompoundTag())).get(s.owner());
        check(t,Blueprints.state(saved.projects.get(q.id).cells.get(head)).getValue(BedBlock.PART)==BedPart.HEAD
                 &&Blueprints.state(saved.projects.get(q.id).cells.get(foot)).getValue(BedBlock.FACING)==Direction.EAST,"Bed orientation did not persist");
        check(t,Blueprints.views(l,s.data(),v).get(0).shortages().stream().mapToInt(Blueprints.Deficit::count).sum()==1,"Bed needed more than one item");
        Worker.stock(l,v).setItem(0,new ItemStack(Items.RED_BED));
        var w=worker(t,s,3,2);
        t.startSequence().thenIdle(35).thenExecute(()->{
            check(t,l.getBlockState(foot).isAir()&&l.getBlockState(head).isAir(),"Draft placed real bed blocks");
            check(t,Blueprints.activate(l,s.data(),v,q.id)==null,"Failed to activate bed project");
        }).thenWaitUntil(()->{
            check(t,Blueprints.matches(l,foot,kind),"Builder did not place both bed halves: "+w.status());
            check(t,stockCount(t,s,Items.RED_BED)==0&&v.projects.isEmpty(),"Incorrect stock or project state after building bed");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test")
    public static void erasingHeadRemovesWholeDraftBed(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        var foot=t.absolutePos(new BlockPos(4,1,7));var head=foot.east();
        int kind=Blueprints.orientedBed(Blueprints.type(Blocks.WHITE_BED),Direction.EAST);
        check(t,Blueprints.draft(l,s.data(),v,foot,kind)==null,"Could not plan bed");
        check(t,Blueprints.eraseLine(l,s.data(),v,head,head)&&v.projects.isEmpty(),"Erasing head left a partial blueprint");
        check(t,l.getBlockState(foot).isAir()&&l.getBlockState(head).isAir(),"Erase touched world blocks");
        t.succeed();
    }
    @GameTest(template="settlement_test",timeoutTicks=310)
    public static void matureCropTakenEvenWithoutWarehouse(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();var box=v.stock;v.low=null;v.high=null;v.stock=null;
        var a=t.absolutePos(new BlockPos(4,1,6));
        l.setBlockAndUpdate(a,Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7));
        l.setBlockAndUpdate(a.above(),Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE,7));
        l.setBlockAndUpdate(a.east(),Blocks.WATER.defaultBlockState());
        check(t,s.data().setField(s.owner(),Fields.of(a,a,Fields.Crop.WHEAT)),"can't designate farm");var w=worker(t,s,4,4);
        t.startSequence().thenWaitUntil(()->check(t,w.hasItem(Items.WHEAT)&&l.isEmptyBlock(a.above()),"Mature wheat was ignored: "+w.status()))
            .thenExecute(()->v.stock=box).thenWaitUntil(()->check(t,stockCount(t,s,Items.WHEAT)==1,"Harvest was not delivered on reopening warehouse")).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=650)
    public static void wartimeFetchesWeaponAndHoldsUnsharedPositions(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.wartime=true;
        var a=worker(t,s,3,3);var b=worker(t,s,6,3);
        var c=Worker.stock(l,v);c.setItem(0,new ItemStack(Items.BOW));c.setItem(1,new ItemStack(Items.ARROW,16));
        c.setItem(2,new ItemStack(Items.IRON_SWORD));c.setItem(3,new ItemStack(Items.SHIELD));
        a.combatRoleOrder(Defense.RANGED);
        var positions=Defense.formation(l,v,java.util.List.of(a,b),t.absolutePos(new BlockPos(5,1,7)),0);
        check(t,positions.size()==2&&!positions.get(0).equals(positions.get(1)),"Formation positions overlap");
        t.startSequence().thenWaitUntil(()->{
            check(t,a.getMainHandItem().is(Items.BOW)&&b.getMainHandItem().is(Items.IRON_SWORD)&&b.getOffhandItem().is(Items.SHIELD),
                "Weapons not collected: "+a.status()+" / "+b.status());
        }).thenExecute(()->{a.combatMove(positions.get(0),false);b.combatMove(positions.get(1),true);})
            .thenWaitUntil(()->check(t,a.status().equals("war_position")&&b.status().equals("war_position")
                &&a.distanceToSqr(Vec3.atBottomCenterOf(positions.get(0)))<2&&b.distanceToSqr(Vec3.atBottomCenterOf(positions.get(1)))<2,
                "Squad did not reach formation: "+a.status()+" "+a.position()+" → "+positions.get(0)+" / "+b.status()+" "+b.position()+" → "+positions.get(1)))
            .thenExecute(()->v.wartime=false).thenIdle(12)
            .thenExecute(()->check(t,a.getMainHandItem().isEmpty()&&b.getMainHandItem().isEmpty()&&b.getOffhandItem().isEmpty(),"War items leaked into civilian job loadout"))
            .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=330)
    public static void workerReplansWhenDepotChanges(GameTestHelper t){
        setup(t,0);var l=t.getLevel();
        var a=t.absolutePos(new BlockPos(2,1,8));var b=t.absolutePos(new BlockPos(8,1,7));
        l.setBlockAndUpdate(a,Blocks.CHEST.defaultBlockState());l.setBlockAndUpdate(b,Blocks.CHEST.defaultBlockState());
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,1,2));
        t.startSequence().thenExecute(()->w.reach(l,a,l.getGameTime(),false)).thenIdle(9)
            .thenWaitUntil(()->check(t,w.reach(l,b,l.getGameTime(),false),"Worker did not reroute to replacement depot"))
            .thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=320)
    public static void workerFindsChestPastWoodenDoor(GameTestHelper t){
        setup(t,0);var l=t.getLevel();
        var target=t.absolutePos(new BlockPos(5,1,8));
        l.setBlockAndUpdate(target,Blocks.CHEST.defaultBlockState());
        for(int x=0;x<=10;x++)for(int y=1;y<=3;y++)if(x!=5||y==3)t.setBlock(new BlockPos(x,y,5),Blocks.STONE);
        var door=t.absolutePos(new BlockPos(5,1,5));
        var state=Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING,Direction.NORTH);
        l.setBlock(door,state,18);
        l.setBlock(door.above(),state.setValue(DoorBlock.HALF,net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER),18);
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(5,1,2));
        t.startSequence().thenWaitUntil(()->check(t,w.reach(l,target,l.getGameTime(),false)
            &&w.getZ()>door.getZ()+.5,"Worker never reached the stockpile through the door")).thenSucceed();
    }
}
