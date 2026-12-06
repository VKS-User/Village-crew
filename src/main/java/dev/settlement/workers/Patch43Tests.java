package dev.settlement.workers;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class Patch43Tests {
    @GameTest(template="settlement_test")
    public static void settlementMovesOnlyIfItsWorkSurvives(GameTestHelper t){
        var d=new SettlementData();var owner=UUID.randomUUID();
        var old=t.absolutePos(new BlockPos(5,1,1));d.create(owner,old);var v=d.get(owner);
        var edge=new BlockPos(v.minX(),old.getY(),old.getZ());
        v.stock=edge;
        check(t,!d.relocate(owner,old.east(16))&&v.bell.equals(old)&&v.stock.equals(edge),"Unsafe relocation modified work or bell");
        check(t,d.relocate(owner,old.west(16))&&v.stock.equals(edge),"Safe relocation lost warehouse");
        var saved=SettlementData.load(d.save(new CompoundTag())).get(owner);
        check(t,saved.bell.equals(old.west(16))&&saved.stock.equals(edge),"Relocated bell did not survive reload");
        t.succeed();
    }
    @GameTest(template="settlement_test")
    public static void ownersAndUnloadedStockStaySeparate(GameTestHelper t){
        var d=new SettlementData();var a=UUID.randomUUID();var b=UUID.randomUUID();var wa=UUID.randomUUID();var wb=UUID.randomUUID();
        var p=t.absolutePos(new BlockPos(4,1,4));d.create(a,p);d.create(b,p.offset(640,0,640));
        var va=d.get(a);var vb=d.get(b);d.add(a,wa);d.add(b,wb);
        va.wartime=true;va.routine=true;va.mineDepth=9;vb.testMode=true;va.priority(wa,0,0);vb.priority(wb,0,3);vb.stock=vb.bell.east();
        var x=SettlementData.load(d.save(new CompoundTag()));var l=t.getLevel();
        check(t,x.get(a).wartime&&!x.get(b).wartime&&!x.get(a).testMode&&x.get(b).testMode&&x.get(a).routine&&x.get(a).mineDepth==9,"Owner settings mixed");
        check(t,!x.get(a).workerNumbers.containsKey(wb)&&x.get(a).prioritiesFor(wa).snapshot()[0]==0&&x.get(b).prioritiesFor(wb).snapshot()[0]==3,"Owner roster or priorities mixed");
        check(t,!l.hasChunkAt(vb.stock)&&Stocks.at(l,vb,vb.stock)==null&&Stocks.available(l,vb).isEmpty()&&!l.hasChunkAt(vb.stock),"Search loaded a far stock chunk");
        t.succeed();
    }
    @GameTest(template="settlement_test")
    public static void cargoAndGearSurviveEntityRoundTrip(GameTestHelper t){
        var s=setup(t,0);var w=worker(t,s,3,2);w.stash(new ItemStack(Items.BIRCH_LOG,7));
        var pick=new ItemStack(Items.IRON_PICKAXE);pick.setDamageValue(12);w.setItemSlot(EquipmentSlot.MAINHAND,pick);
        var saved=w.saveWithoutId(new CompoundTag());var restored=SettlementMod.WORKER.get().create(t.getLevel());restored.load(saved);
        check(t,s.owner().equals(restored.getOwner())&&restored.hasItem(Items.BIRCH_LOG)&&restored.getMainHandItem().is(Items.IRON_PICKAXE)
            &&restored.getMainHandItem().getDamageValue()==12,"Cargo or equipment lost");
        t.succeed();
    }
    @GameTest(template="settlement_test",timeoutTicks=660)
    public static void startWarCollectsGearAndCanAttackAfterMoving(GameTestHelper t){
        var s=setup(t,0);var v=s.village();var l=t.getLevel();var w=worker(t,s,3,2);
        var c=Worker.stock(l,v);c.setItem(0,new ItemStack(Items.IRON_SWORD));c.setItem(1,new ItemStack(Items.SHIELD));
        var post=t.absolutePos(new BlockPos(3,1,5));w.combatMove(post,false);v.wartime=true;
        var zombie=t.spawn(EntityType.ZOMBIE,new BlockPos(9,1,8));zombie.setNoAi(true);zombie.setSilent(true);
        zombie.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.CARVED_PUMPKIN));
        t.startSequence().thenWaitUntil(()->{
            check(t,w.status().equals("war_position")&&w.distanceToSqr(Vec3.atBottomCenterOf(post))<2,"Not on post: "+w.status());
            check(t,w.getMainHandItem().is(Items.IRON_SWORD)&&w.getOffhandItem().is(Items.SHIELD),"Move command skipped automatic arming");
        }).thenExecute(()->{
            check(t,zombie.getHealth()==20,"Post chased a remote target before being ordered");
            w.combatAttack(zombie);
        }).thenWaitUntil(()->check(t,zombie.getHealth()<20,"Attacker remained posted: "+w.status()))
          .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=580)
    public static void touchingTreeDoesNotBlockSmallMarkedForest(GameTestHelper t){
        var s=setup(t,1);var l=t.getLevel();
        var root=tree(t,5,7);var neighbor=tree(t,6,7);
        check(t,s.data().setForest(s.owner(),root,root),"Mark was rejected");
        var w=worker(t,s,4,3);
        t.startSequence().thenWaitUntil(()->check(t,l.getBlockState(root).is(Blocks.BIRCH_SAPLING),"Inside trunk was ignored: "+w.status()))
            .thenExecute(()->check(t,l.getBlockState(neighbor).is(Blocks.BIRCH_LOG)&&l.getBlockState(neighbor.above(2)).is(Blocks.BIRCH_LOG),"Touched outside tree"))
            .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=630)
    public static void eastCornerMineStartsDespiteWaitingField(GameTestHelper t){
        var s=setup(t,0);var v=s.village();var l=t.getLevel();v.low=v.high=null;
        for(int x=3;x<=8;x++)for(int z=5;z<=7;z++)for(int y=1;y<=3;y++)t.setBlock(new BlockPos(x,y,z),Blocks.STONE);
        for(int z=2;z<=4;z++)for(int y=1;y<=3;y++)t.setBlock(new BlockPos(7,y,z),Blocks.STONE);
        var first=t.absolutePos(new BlockPos(7,3,6));var other=t.absolutePos(new BlockPos(3,3,5));
        check(t,s.data().setMine(s.owner(),MineJob.Area.of(first,other)),"Could not mark mine");
        v.mineOrigin=first;v.mineDepth=2;
        var f=t.absolutePos(new BlockPos(9,1,3));l.setBlockAndUpdate(f,Blocks.FARMLAND.defaultBlockState().setValue(net.minecraft.world.level.block.FarmBlock.MOISTURE,7));
        l.setBlockAndUpdate(f.east(),Blocks.WATER.defaultBlockState());l.setBlockAndUpdate(f.above(),Blocks.WHEAT.defaultBlockState());
        s.data().setField(s.owner(),Fields.of(f,f,Fields.Crop.WHEAT));
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(7,4,2));
        w.setOwner(s.owner());s.data().add(s.owner(),w.getUUID());
        w.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_PICKAXE));
        var plan=MineJob.Stair.of(v.mine,v.mineDepth,v.mineOrigin);
        check(t,plan.entry().equals(first.above())&&plan.direction()==Direction.WEST,"Map corner did not orient the mine");
        t.startSequence().thenWaitUntil(()->check(t,l.getBlockState(plan.feet(1)).isAir(),"Mine remained idle: "+w.status()+" at "+w.blockPosition()))
            .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=420)
    public static void detoursCobbleWallsAndClosedGate(GameTestHelper t){
        setup(t,0);var l=t.getLevel();var target=t.absolutePos(new BlockPos(5,1,8));
        l.setBlockAndUpdate(target,Blocks.CHEST.defaultBlockState());
        for(int x=0;x<=10;x++)t.setBlock(new BlockPos(x,1,5),Blocks.COBBLESTONE_WALL);
        t.setBlock(new BlockPos(5,1,5),Blocks.OAK_FENCE_GATE.defaultBlockState());
        l.setBlockAndUpdate(t.absolutePos(new BlockPos(8,1,5)),Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.OPEN,true));
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(5,1,2));
        t.startSequence().thenWaitUntil(()->{
            w.reach(l,target,l.getGameTime(),false);
            var active=w.getNavigation().getPath();
            if(active!=null)for(int i=0;i<active.getNodeCount();i++){
                var n=active.getNode(i);
                check(t,!WorkerGroundNavigation.blockedFoot(l,new BlockPos(n.x,n.y,n.z)),"Path attempted to use wall as a stair");
            }
            check(t,Stocks.accessible(l,w,target)&&w.getZ()>t.absolutePos(new BlockPos(0,0,5)).getZ()+.5,"Worker never reached stock past wall");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=540)
    public static void builderCarriesBatchAroundWallWithoutStalling(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        var left=t.absolutePos(new BlockPos(4,1,7));var right=t.absolutePos(new BlockPos(6,1,7));
        for(int z=5;z<=8;z++)for(int y=1;y<=2;y++)t.setBlock(new BlockPos(5,y,z),Blocks.COBBLESTONE);
        check(t,Blueprints.draft(l,s.data(),v,left,0)==null&&Blueprints.draft(l,s.data(),v,right,0)==null,"Could not draft both sides of wall");
        var q=v.projects.values().iterator().next();
        check(t,Blueprints.activate(l,s.data(),v,q.id)==null,"Could not activate around-wall plan");
        Worker.stock(l,v).setItem(0,new ItemStack(Items.OAK_PLANKS,2));
        var w=worker(t,s,3,3);final long[] first={0};
        t.startSequence().thenWaitUntil(()->check(t,l.getBlockState(left).is(Blocks.OAK_PLANKS),"Waiting for first side: "+w.status()))
          .thenExecute(()->first[0]=l.getGameTime()).thenWaitUntil(()->{
              check(t,!w.status().equals("build_stock"),"Builder went back to stock mid-batch");
              check(t,l.getBlockState(right).is(Blocks.OAK_PLANKS),"Waiting for second side: "+w.status());
          }).thenExecute(()->{
              check(t,l.getGameTime()-first[0]<=175,"Builder stalled at wall too long");
              check(t,stockCount(t,s,Items.OAK_PLANKS)==0&&v.projects.isEmpty(),"Leftover stock or project state incorrect");
          }).thenSucceed();
    }
}
