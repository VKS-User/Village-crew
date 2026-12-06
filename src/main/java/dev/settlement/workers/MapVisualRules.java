package dev.settlement.workers;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Rendering predicates only: never used to change real terrain or collision. */
final class MapVisualRules {
    private static final TagKey<Block> ROOF_BLOCKS=BlockTags.create(new ResourceLocation(SettlementMod.ID,"roof_blocks"));
    private MapVisualRules(){}

    static boolean foliage(BlockState s){
        return s.is(BlockTags.LEAVES)||s.is(Blocks.VINE)||s.is(Blocks.CAVE_VINES)||s.is(Blocks.CAVE_VINES_PLANT)
            ||s.is(Blocks.WEEPING_VINES)||s.is(Blocks.WEEPING_VINES_PLANT)
            ||s.is(Blocks.TWISTING_VINES)||s.is(Blocks.TWISTING_VINES_PLANT);
    }

    static boolean roofCandidate(BlockPos p,BlockState s,int minRoofY){
        return !s.isAir()&&s.getFluidState().isEmpty()&&(s.is(ROOF_BLOCKS)
            ||p.getY()>=minRoofY&&(s.is(BlockTags.STAIRS)||s.is(BlockTags.SLABS)||s.is(BlockTags.PLANKS)));
    }

    static boolean roof(BlockPos p,BlockState s,int minRoofY,Function<BlockPos,BlockState> raw){
        if(!roofCandidate(p,s,minRoofY))return false;
        if(s.is(ROOF_BLOCKS))return true;
        // A roof candidate spans empty space; keep structural supports and normal stairs.
        if(!open(raw.apply(p.below()))||!open(raw.apply(p.below(2))))return false;
        for(int y=1;y<=5;y++){
            var above=raw.apply(p.above(y));
            // An adjacent upper tier of a sloped roof is in another column. An overhead
            // block in this column is normally a covering rather than the top layer below it.
            if(!open(above))return false;
        }
        return true;
    }

    private static boolean open(BlockState s){
        return s.isAir()||foliage(s);
    }
}
