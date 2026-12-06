package dev.settlement.workers;

import java.util.Set;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Block;
import static dev.settlement.workers.WorkPriorities.Kind.*;

final class WorkRecipeCategory {
    private static TagKey<Block> blocks(String path){return TagKey.create(Registry.BLOCK_REGISTRY,new ResourceLocation("minecraft",path));}
    private static TagKey<Item> items(String path){return TagKey.create(Registry.ITEM_REGISTRY,new ResourceLocation("minecraft",path));}
    private static final Set<TagKey<Block>> WOOD=Set.of(blocks("planks"),blocks("wooden_slabs"),blocks("wooden_stairs"),blocks("wooden_fences"),blocks("wooden_doors"),blocks("wooden_trapdoors"),blocks("wooden_buttons"),blocks("wooden_pressure_plates"),blocks("fence_gates"),blocks("signs"));
    private static final Set<TagKey<Block>> FABRIC=Set.of(blocks("wool"),blocks("wool_carpets"),blocks("beds"),blocks("banners"));
    private static final Set<Item> REAGENTS=Set.of(Items.SUGAR,Items.BLAZE_POWDER,Items.FERMENTED_SPIDER_EYE,Items.GLISTERING_MELON_SLICE,Items.MAGMA_CREAM);
    private static final TagKey<Item> DYES=TagKey.create(Registry.ITEM_REGISTRY,new ResourceLocation("forge","dyes"));
    private static final TagKey<Item> BOATS=items("boats");
    static WorkPriorities.Kind of(Crafting.Station station,Item item){
        if(station==Crafting.Station.STONECUTTER)return STONECUTTING;
        if(station==Crafting.Station.ANVIL||station==Crafting.Station.BLAST)return SMITH;
        if(station!=null&&station.cooks())return item.isEdible()?COOK:SMITH;
        if(item.isEdible())return COOK;
        if(REAGENTS.contains(item))return ALCHEMY;
        if(item instanceof ArmorItem armor&&armor.getMaterial()==ArmorMaterials.LEATHER)return TAILOR;
        var stack=item.getDefaultInstance();
        if(stack.is(DYES))return TAILOR;
        if(stack.is(BOATS))return CARPENTRY;
        if(item instanceof BlockItem b){var state=b.getBlock().defaultBlockState();
            if(FABRIC.stream().anyMatch(t->state.is(t)))return TAILOR;
            if(WOOD.stream().anyMatch(t->state.is(t)))return CARPENTRY;
        }
        if(item instanceof ArmorItem||item instanceof TieredItem||item instanceof ShearsItem||item instanceof ShieldItem)return SMITH;
        return CRAFT;
    }
}
