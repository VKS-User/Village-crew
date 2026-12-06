package dev.settlement.workers;

import java.util.List;
import net.minecraft.world.item.*;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.registries.ForgeRegistries;

final class SettlementOptions {
    private static final ForgeConfigSpec.Builder BUILDER=new ForgeConfigSpec.Builder();
    private static final ForgeConfigSpec.IntValue HUNGER=BUILDER.defineInRange("hungerDays",3,1,30);
    private static final ForgeConfigSpec.IntValue MIN_HP=BUILDER.defineInRange("hungerMinimumHealthPercent",50,50,100);
    private static final ForgeConfigSpec.IntValue FATIGUE=BUILDER.defineInRange("fatigueLimit",3600,600,48000);
    private static final ForgeConfigSpec.IntValue BED=BUILDER.defineInRange("sleepRecoveryPerTick",12,2,64);
    private static final ForgeConfigSpec.IntValue RESIDENTS=BUILDER.defineInRange("residentLimit",4,1,4);
    private static final ForgeConfigSpec.IntValue CHUNKS=BUILDER.defineInRange("newSettlementSizeChunks",8,3,8);
    private static final ForgeConfigSpec.BooleanValue DEBUG=BUILDER.define("enableDebugWand",false);
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> FOOD=
        BUILDER.defineListAllowEmpty(List.of("residentFood"),()->List.<String>of(),s->s instanceof String id&&net.minecraft.resources.ResourceLocation.tryParse(id)!=null);
    static final ForgeConfigSpec SPEC=BUILDER.build();
    static int hungerDays(){return SPEC.isLoaded()?HUNGER.get():3;}
    static int minHealth(){return SPEC.isLoaded()?MIN_HP.get():50;}
    static int fatigue(){return SPEC.isLoaded()?FATIGUE.get():3600;}
    static int bedRecovery(){return SPEC.isLoaded()?BED.get():12;}
    static int residents(){return SPEC.isLoaded()?RESIDENTS.get():4;}
    static int chunks(){return SPEC.isLoaded()?CHUNKS.get():8;}
    static boolean debug(){return SPEC.isLoaded()&&DEBUG.get();}
    static boolean isFood(ItemStack s){
        if(s.isEmpty()||!s.isEdible())return false;
        var allowed=SPEC.isLoaded()?FOOD.get():List.of();
        if(!allowed.isEmpty()){var id=ForgeRegistries.ITEMS.getKey(s.getItem());return id!=null&&allowed.contains(id.toString());}
        return !s.is(Items.ROTTEN_FLESH)&&!s.is(Items.PUFFERFISH)&&!s.is(Items.SPIDER_EYE)
            &&!s.is(Items.POISONOUS_POTATO)&&!s.is(Items.CHORUS_FRUIT);
    }
}
