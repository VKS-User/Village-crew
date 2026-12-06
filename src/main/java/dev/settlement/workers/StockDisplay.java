package dev.settlement.workers;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Material;
import static dev.settlement.workers.Warehouse.Category.*;

/** Visual grouping only: storage filters still use Warehouse.category unchanged. */
final class StockDisplay {
    enum Section {
        WOOD(BUILDING,"wood"), STONE(BUILDING,"stone"), BUILDING_OTHER(BUILDING,"other"),
        RAW(FOOD,"raw"), PREPARED(FOOD,"prepared"), FOOD_OTHER(FOOD,"other"),
        SEEDS(FARMING,"seeds"), CROPS(FARMING,"crops"),
        ORES(MINING,"ores"), METALS(MINING,"metals"), MINING_OTHER(MINING,"other"),
        TOOLS(EQUIPMENT,"tools"), GEAR(EQUIPMENT,"gear"), MISCELLANEOUS(MISC,"other");

        final Warehouse.Category group;
        final String key;
        Section(Warehouse.Category group,String key){this.group=group;this.key=key;}
    }

    record Entry(ItemStack icon,long count){}
    record Subgroup(Section section,List<Entry> items,long count){}
    record Group(Warehouse.Category category,List<Subgroup> subgroups,long count){}

    private static TagKey<Item> forge(String path){return ItemTags.create(new ResourceLocation("forge",path));}
    private static final TagKey<Item> WOODEN_RODS=forge("rods/wooden"), COBBLESTONE=forge("cobblestone"),
        STONES=forge("stone"), ORE_BLOCKS=forge("ores"), RAW_METALS=forge("raw_materials"), INGOTS=forge("ingots"),
        NUGGETS=forge("nuggets"), SEED_ITEMS=forge("seeds"), RAW_MEATS=forge("raw_meats"), RAW_FISHES=forge("raw_fishes");
    private static final Set<Item> RAW_FOOD=Set.of(Items.BEEF,Items.CHICKEN,Items.PORKCHOP,Items.MUTTON,Items.RABBIT,
        Items.COD,Items.SALMON,Items.TROPICAL_FISH,Items.PUFFERFISH);
    private static final Set<Item> PREPARED_FOOD=Set.of(Items.BREAD,Items.COOKIE,Items.CAKE,Items.PUMPKIN_PIE,
        Items.MUSHROOM_STEW,Items.RABBIT_STEW,Items.BEETROOT_SOUP,Items.SUSPICIOUS_STEW,Items.COOKED_BEEF,
        Items.COOKED_CHICKEN,Items.COOKED_PORKCHOP,Items.COOKED_MUTTON,Items.COOKED_RABBIT,Items.COOKED_COD,
        Items.COOKED_SALMON,Items.BAKED_POTATO,Items.DRIED_KELP);
    private static final Set<Item> SEED_FALLBACK=Set.of(Items.WHEAT_SEEDS,Items.BEETROOT_SEEDS,Items.MELON_SEEDS,Items.PUMPKIN_SEEDS);
    private static final Set<Item> RAW_METAL_FALLBACK=Set.of(Items.RAW_IRON,Items.RAW_GOLD,Items.RAW_COPPER);
    private static final Set<Item> PROCESSED_METAL_FALLBACK=Set.of(Items.IRON_INGOT,Items.GOLD_INGOT,Items.COPPER_INGOT,
        Items.NETHERITE_INGOT,Items.NETHERITE_SCRAP,Items.IRON_NUGGET,Items.GOLD_NUGGET);

    static Section section(Warehouse.Category category,ItemStack stack){
        var item=stack.getItem();
        var material=item instanceof BlockItem block?block.getBlock().defaultBlockState().getMaterial():null;
        if(category==FOOD){
            if(RAW_FOOD.contains(item)||stack.is(RAW_MEATS)||stack.is(RAW_FISHES))return Section.RAW;
            return PREPARED_FOOD.contains(item)?Section.PREPARED:Section.FOOD_OTHER;
        }
        if(category==BUILDING||category==MINING||category==MISC){
            if(stack.is(ORE_BLOCKS)||stack.is(RAW_METALS)||RAW_METAL_FALLBACK.contains(item))return Section.ORES;
            if(item==Items.STICK||stack.is(WOODEN_RODS)||material==Material.WOOD||material==Material.NETHER_WOOD)return Section.WOOD;
            if(material==Material.STONE||stack.is(COBBLESTONE)||stack.is(STONES))return Section.STONE;
            if(stack.is(INGOTS)||stack.is(NUGGETS)||PROCESSED_METAL_FALLBACK.contains(item))return Section.METALS;
        }
        return switch(category){
            case BUILDING -> Section.BUILDING_OTHER;
            case FARMING -> SEED_FALLBACK.contains(item)||stack.is(SEED_ITEMS)||Worker.isSapling(item)?Section.SEEDS:Section.CROPS;
            case MINING -> Section.MINING_OTHER;
            case EQUIPMENT -> item instanceof net.minecraft.world.item.ArmorItem||item instanceof net.minecraft.world.item.ShieldItem
                ||item==Items.ELYTRA?Section.GEAR:Section.TOOLS;
            default -> Section.MISCELLANEOUS;
        };
    }

    static List<Group> groups(StockSummary.View view){
        var buckets=new EnumMap<Section,List<Entry>>(Section.class);
        for(var row:view.rows()){
            // Forge's lookup does not turn an unknown item into a visible air slot.
            var item=net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(row.item());
            if(item==null||item==Items.AIR)continue;
            var icon=new ItemStack(item);
            buckets.computeIfAbsent(section(row.category(),icon),key->new ArrayList<>()).add(new Entry(icon,row.count()));
        }
        var groups=new ArrayList<Group>();
        for(var category:Warehouse.Category.values()){
            var subgroups=new ArrayList<Subgroup>();
            long total=0;
            for(var section:Section.values()){
                var items=buckets.get(section);
                if(section.group!=category||items==null)continue;
                long count=items.stream().mapToLong(Entry::count).sum();
                subgroups.add(new Subgroup(section,List.copyOf(items),count));total+=count;
            }
            if(!subgroups.isEmpty())groups.add(new Group(category,List.copyOf(subgroups),total));
        }
        return List.copyOf(groups);
    }
}
