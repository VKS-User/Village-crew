package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class DemolitionTests {
    @GameTest(template="settlement_test")
    public static void draftLineCommitsAtomicallyAndNeverPlacesBlocks(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        var a=t.absolutePos(new BlockPos(4,1,7));var b=t.absolutePos(new BlockPos(7,1,7));var obstacle=a.east();
        check(t,"bad_line".equals(Blueprints.draftLine(l,s.data(),v,a,b.above(),0)),"Server accepted a diagonal");
        l.setBlockAndUpdate(obstacle,Blocks.STONE.defaultBlockState());
        check(t,"occupied".equals(Blueprints.draftLine(l,s.data(),v,a,b,0))&&v.projects.isEmpty(),"Failed row left a partial draft");
        l.removeBlock(obstacle,false);
        check(t,Blueprints.draftLine(l,s.data(),v,b,a,0)==null,"Reversed row was rejected");
        var plan=v.projects.values().iterator().next();
        check(t,plan.cells.size()==4&&!plan.active&&plan.cells.keySet().stream().allMatch(p->l.getBlockState(p).isAir()),"Row was not four draft-only cells");
        check(t,Blueprints.erase(s.data(),v,plan.id,obstacle)&&l.getBlockState(obstacle).isAir()&&plan.cells.size()==3,"Erasing draft changed the world");
        t.succeed();
    }

    @GameTest(template="settlement_test",timeoutTicks=540)
    public static void demolitionWaitsForConfirmationAndProtectsChest(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        var first=t.absolutePos(new BlockPos(4,1,7));var second=first.east();var chest=second.east();
        l.setBlockAndUpdate(first,Blocks.COBBLESTONE.defaultBlockState());
        l.setBlockAndUpdate(second,Blocks.COBBLESTONE.defaultBlockState());
        l.setBlockAndUpdate(chest,Blocks.CHEST.defaultBlockState());
        check(t,Demolition.mark(l,s.data(),v,first,chest)==null&&Demolition.view(v).cells().size()==2,"Protected chest was selected or group mark failed");
        check(t,Demolition.erase(l,s.data(),v,first)&&Demolition.view(v).cells().size()==1,"Unconfirmed draft could not be erased");
        check(t,Demolition.mark(l,s.data(),v,first,first)==null,"Could not restore a mark");
        var saved=SettlementData.load(s.data().save(new CompoundTag())).get(s.owner());
        check(t,saved.demolition!=null&&saved.demolition.cells.get(first).is(Blocks.COBBLESTONE)&&!saved.demolition.active,"Draft wasn't persisted correctly");
        Worker.stock(l,v).setItem(0,new ItemStack(Items.IRON_PICKAXE));
        var w=worker(t,s,3,2);
        t.startSequence().thenIdle(40).thenExecute(()->{
            check(t,l.getBlockState(first).is(Blocks.COBBLESTONE)&&l.getBlockState(second).is(Blocks.COBBLESTONE),"Worker demolished before confirmation");
            check(t,Demolition.activate(l,s.data(),v)==null,"Could not confirm demolition");
        }).thenWaitUntil(()->{
            check(t,l.getBlockState(first).isAir()||l.getBlockState(second).isAir(),"Waiting on first demolition: "+w.status());
            check(t,stockCount(t,s,Items.COBBLESTONE)==0,"Expected salvage still carried at first break");
        }).thenWaitUntil(()->{
            check(t,stockCount(t,s,Items.COBBLESTONE)==0,"Worker made a stock trip between breaks; state="+w.status()
                +" first="+l.getBlockState(first)+" second="+l.getBlockState(second)+" tick="+t.getTick());
            check(t,l.getBlockState(first).isAir()&&l.getBlockState(second).isAir(),"Waiting on demolition batch: "+w.status());
        }).thenWaitUntil(()->{
            check(t,stockCount(t,s,Items.COBBLESTONE)==2,"Demolition drops were not recovered: "+w.status());
        }).thenExecute(()->{
            check(t,l.getBlockState(chest).is(Blocks.CHEST)&&v.demolition==null,"Demolition lost a chest or did not finish");
            check(t,!s.data().demolitionClaims.containsKey(first.asLong())&&!s.data().demolitionClaims.containsKey(second.asLong()),"Demolition left reservations");
        }).thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=300)
    public static void demolitionNeverBreaksAReplacementBlock(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        var at=t.absolutePos(new BlockPos(4,1,7));
        l.setBlockAndUpdate(at,Blocks.OAK_PLANKS.defaultBlockState());
        check(t,Demolition.mark(l,s.data(),v,at,at)==null&&Demolition.activate(l,s.data(),v)==null,"Could not confirm single mark");
        var w=worker(t,s,3,2);
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals("demolition_work"),"Demolition was not assigned"))
            .thenExecute(()->l.setBlockAndUpdate(at,Blocks.STONE.defaultBlockState()))
            .thenWaitUntil(()->check(t,v.demolition==null,"Changed target wasn't removed"))
            .thenExecute(()->check(t,l.getBlockState(at).is(Blocks.STONE)&&stockCount(t,s,Items.OAK_PLANKS)==0,"Replacement was broken or resources were duplicated"))
            .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=490)
    public static void builderReplacesDryGrassOnlyAfterActivation(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        var at=t.absolutePos(new BlockPos(4,1,7));var other=at.east();
        l.setBlockAndUpdate(at,Blocks.GRASS.defaultBlockState());
        l.setBlockAndUpdate(other,Blocks.OAK_SAPLING.defaultBlockState());
        Worker.stock(l,v).setItem(0,new ItemStack(Items.OAK_PLANKS));
        check(t,Blueprints.draft(l,s.data(),v,at,0)==null,"Draft did not accept actual grass");
        check(t,"occupied".equals(Blueprints.draft(l,s.data(),v,other,0)),"Draft incorrectly allowed a sapling");
        var plan=v.projects.values().iterator().next();var w=worker(t,s,3,2);
        t.startSequence().thenIdle(35).thenExecute(()->{
            check(t,l.getBlockState(at).is(Blocks.GRASS)&&stockCount(t,s,Items.OAK_PLANKS)==1,"Draft modified the world or stock");
            check(t,Blueprints.activate(l,s.data(),v,plan.id)==null,"Grass blocked activation");
        }).thenWaitUntil(()->{
            check(t,l.getBlockState(at).is(Blocks.OAK_PLANKS),"Builder did not clear grass: "+w.status());
            check(t,l.getBlockState(other).is(Blocks.OAK_SAPLING)&&stockCount(t,s,Items.OAK_PLANKS)==0,"Adjacent sapling or material balance changed");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=350)
    public static void salvageWithoutAStockStaysAtTheDemolitionSite(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;v.stock=null;
        BlockPos at=new BlockPos(4,1,7);var world=t.absolutePos(at);
        l.setBlockAndUpdate(world,Blocks.OAK_PLANKS.defaultBlockState());
        check(t,Demolition.mark(l,s.data(),v,world,world)==null&&Demolition.activate(l,s.data(),v)==null,"Could not confirm no-stock demolition");
        var w=worker(t,s,3,2);
        t.startSequence().thenWaitUntil(()->{
            check(t,l.getBlockState(world).isAir(),"Worker could not break wooden block by hand: "+w.status());
            t.assertItemEntityCountIs(Items.OAK_PLANKS,at,2.0,1);
        }).thenSucceed();
    }
}
