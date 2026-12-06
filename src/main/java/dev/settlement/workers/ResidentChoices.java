package dev.settlement.workers;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraftforge.registries.ForgeRegistries;

/** Server decisions persisted with the worker's Forge entity data. Empty means automatic. */
final class ResidentChoices {
    static final int FOOD=0, MAIN=1, OFF=2, HEAD=3, CHEST=4, LEGS=5, FEET=6, SIZE=7;
    private static final String[] KEYS={"Food","Main","Off","Head","Chest","Legs","Feet"};
    private static final String NBT="SettlementChoices";
    private ResidentChoices(){}

    static int armorField(EquipmentSlot slot){
        return switch(slot){case HEAD->HEAD;case CHEST->CHEST;case LEGS->LEGS;case FEET->FEET;default->-1;};
    }
    static String value(Worker w,int field){
        if(field<0||field>=SIZE)return "";
        return w.getPersistentData().getCompound(NBT).getString(KEYS[field]);
    }
    static boolean accepts(int field,Item candidate){
        var s=new ItemStack(candidate);
        return switch(field){
            case FOOD->SettlementOptions.isFood(s);
            case MAIN->candidate instanceof SwordItem||candidate instanceof AxeItem||candidate instanceof BowItem||candidate instanceof CrossbowItem;
            case OFF->candidate==Items.SHIELD;
            case HEAD,CHEST,LEGS,FEET->candidate instanceof ArmorItem armor&&armorField(armor.getSlot())==field;
            default->false;
        };
    }
    static boolean set(Worker w,int field,String id){
        if(field<0||field>=SIZE||id==null||id.length()>128)return false;
        var tag=w.getPersistentData().getCompound(NBT);
        if(id.isEmpty()){tag.remove(KEYS[field]);if(tag.isEmpty())w.getPersistentData().remove(NBT);else w.getPersistentData().put(NBT,tag);return true;}
        var key=ResourceLocation.tryParse(id);
        if(key==null)return false;
        var item=ForgeRegistries.ITEMS.getValue(key);
        if(item==null||!accepts(field,item))return false;
        tag.putString(KEYS[field],key.toString());w.getPersistentData().put(NBT,tag);return true;
    }
    static boolean matches(String id,ItemStack stack){
        if(stack.isEmpty())return false;
        if(id.isEmpty())return true;
        var key=ForgeRegistries.ITEMS.getKey(stack.getItem());
        return key!=null&&id.equals(key.toString());
    }
    static boolean mayEat(Worker w,ItemStack stack){
        return SettlementOptions.isFood(stack)&&matches(value(w,FOOD),stack);
    }
}
