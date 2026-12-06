package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class FarmCropTests {
    private static Fields.Plot plot(GameTestHelper t,Setup s,int x,int z,int last,Fields.Crop crop){
        var field=Fields.of(t.absolutePos(new BlockPos(x,0,z)),t.absolutePos(new BlockPos(last,0,z)),crop);
        check(t,s.data().setField(s.owner(),field),"Could not mark test field");
        return field;
    }
    private static Setup setupField(GameTestHelper t){
        var s=setup(t,0);
        s.village().low=s.village().high=null;
        t.setBlock(new BlockPos(5,0,8),Blocks.WATER);
        for(int x=2;x<=9;x++)t.setBlock(new BlockPos(x,1,9),Blocks.GLOWSTONE);
        return s;
    }

    @GameTest(template="settlement_test",timeoutTicks=660)
    public static void fieldClearsOnlyItsGrassBeforePlanting(GameTestHelper t){
        var s=setupField(t);var l=t.getLevel();
        var f=plot(t,s,4,7,5,Fields.Crop.CARROT);
        var outside=f.low().west().above();
        DoublePlantBlock.placeAt(l,Blocks.TALL_GRASS.defaultBlockState(),f.low().above(),3);
        l.setBlockAndUpdate(f.high().above(),Blocks.GRASS.defaultBlockState());
        l.setBlockAndUpdate(outside,Blocks.GRASS.defaultBlockState());
        Worker.stock(l,s.village()).setItem(0,new ItemStack(Items.CARROT,2));
        var w=worker(t,s,4,2);
        t.startSequence().thenWaitUntil(()->{
            check(t,w.status().equals("farm_clear"),"Waiting for actual clearance "+w.status());
            check(t,l.getBlockState(f.low().above()).is(Blocks.TALL_GRASS),"Tall grass vanished before a worker cleared it");
        }).thenWaitUntil(()->{
            check(t,l.getBlockState(f.low().above()).is(Blocks.CARROTS)&&l.getBlockState(f.high().above()).is(Blocks.CARROTS),
                "Waiting for both cleared beds to be sown "+w.status());
            check(t,l.getBlockState(f.low().above(2)).isAir(),"Upper half of tall grass not removed");
            check(t,l.getBlockState(outside).is(Blocks.GRASS),"Farmer touched grass outside plot");
        }).thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=880)
    public static void pumpkinAndMelonLeaveFruitSpaceAndKeepStems(GameTestHelper t){
        var s=setupField(t);var l=t.getLevel();
        var pumpkin=plot(t,s,4,6,5,Fields.Crop.PUMPKIN);
        var stem=pumpkin.low().above();var fruit=pumpkin.high().above();
        var melonStem=t.absolutePos(new BlockPos(7,1,6));var melonFruit=melonStem.east();
        var chest=Worker.stock(l,s.village());
        chest.setItem(0,new ItemStack(Items.PUMPKIN_SEEDS));chest.setItem(1,new ItemStack(Items.MELON_SEEDS));
        var w=worker(t,s,4,2);
        t.startSequence()
            .thenWaitUntil(()->check(t,l.getBlockState(stem).is(Blocks.PUMPKIN_STEM),"Waiting for pumpkin stem "+w.status()))
            .thenExecute(()->{
                check(t,l.getBlockState(fruit).isAir(),"No pumpkin fruit space");
                l.setBlockAndUpdate(fruit,Blocks.PUMPKIN.defaultBlockState());
                l.setBlockAndUpdate(stem,Blocks.ATTACHED_PUMPKIN_STEM.defaultBlockState()
                    .setValue(HorizontalDirectionalBlock.FACING,Direction.EAST));
            })
            .thenWaitUntil(()->check(t,stockCount(t,s,Items.PUMPKIN)==1,"Waiting for harvested pumpkin "+w.status()))
            .thenExecute(()->{
                check(t,l.getBlockState(stem).is(Blocks.PUMPKIN_STEM)||l.getBlockState(stem).is(Blocks.ATTACHED_PUMPKIN_STEM),"Pumpkin stem destroyed");
                l.setBlockAndUpdate(melonStem.below(),Blocks.DIRT.defaultBlockState());
                l.setBlockAndUpdate(melonFruit.below(),Blocks.DIRT.defaultBlockState());
                l.setBlockAndUpdate(melonFruit.south().below(),Blocks.WATER.defaultBlockState());
                plot(t,s,7,6,8,Fields.Crop.MELON);
            })
            .thenWaitUntil(()->check(t,l.getBlockState(melonStem).is(Blocks.MELON_STEM),"Waiting for melon stem "+w.status()))
            .thenExecute(()->{
                check(t,l.getBlockState(melonFruit).isAir(),"No melon fruit space");
                l.setBlockAndUpdate(melonFruit,Blocks.MELON.defaultBlockState());
                l.setBlockAndUpdate(melonStem,Blocks.ATTACHED_MELON_STEM.defaultBlockState()
                    .setValue(HorizontalDirectionalBlock.FACING,Direction.EAST));
            })
            .thenWaitUntil(()->check(t,stockCount(t,s,Items.MELON_SLICE)>0,"Waiting for harvested melon "+w.status()))
            .thenExecute(()->check(t,l.getBlockState(melonStem).is(Blocks.MELON_STEM)||l.getBlockState(melonStem).is(Blocks.ATTACHED_MELON_STEM),"Melon stem destroyed"))
            .thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=880)
    public static void caneAndCactusGrowOnTheRightGroundAndKeepBase(GameTestHelper t){
        var s=setupField(t);var l=t.getLevel();
        var cane=plot(t,s,4,7,4,Fields.Crop.CANE).low().above();
        t.setBlock(new BlockPos(5,0,7),Blocks.WATER);
        t.setBlock(new BlockPos(6,-1,7),Blocks.STONE);
        t.setBlock(new BlockPos(6,0,7),Blocks.SAND);
        var cactus=t.absolutePos(new BlockPos(6,1,7));
        var chest=Worker.stock(l,s.village());
        chest.setItem(0,new ItemStack(Items.SUGAR_CANE));chest.setItem(1,new ItemStack(Items.CACTUS));
        var w=worker(t,s,3,2);
        t.startSequence()
            .thenWaitUntil(()->check(t,l.getBlockState(cane).is(Blocks.SUGAR_CANE),"Waiting for cane next to water "+w.status()))
            .thenExecute(()->{l.setBlockAndUpdate(cane.above(),Blocks.SUGAR_CANE.defaultBlockState());l.setBlockAndUpdate(cane.above(2),Blocks.SUGAR_CANE.defaultBlockState());})
            .thenWaitUntil(()->check(t,stockCount(t,s,Items.SUGAR_CANE)==2,"Waiting for trimmed cane "+w.status()))
            .thenExecute(()->{
                check(t,l.getBlockState(cane).is(Blocks.SUGAR_CANE)&&!l.getBlockState(cane.below()).is(Blocks.FARMLAND),"Cane base or ground changed");
                plot(t,s,6,7,6,Fields.Crop.CACTUS);
            })
            .thenWaitUntil(()->check(t,l.getBlockState(cactus).is(Blocks.CACTUS),"Waiting for cactus on sand "+w.status()))
            .thenExecute(()->{
                l.setBlockAndUpdate(cactus.above(2),Blocks.GLASS.defaultBlockState());
                l.setBlockAndUpdate(cactus.above(),Blocks.CACTUS.defaultBlockState());
            })
            .thenWaitUntil(()->check(t,stockCount(t,s,Items.CACTUS)==1,"Waiting for trimmed cactus "+w.status()+" base="+l.getBlockState(cactus)+" tip="+l.getBlockState(cactus.above())))
            .thenExecute(()->check(t,l.getBlockState(cactus).is(Blocks.CACTUS)&&l.getBlockState(cactus.below()).is(Blocks.SAND),"Cactus base or soil changed"))
            .thenSucceed();
    }
}
