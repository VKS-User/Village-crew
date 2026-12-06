package dev.settlement.workers;

import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class ResidentChoiceTests {
    @GameTest(template="settlement_test",timeoutTicks=90)
    public static void dietIsPerWorkerPersistedAndHonoredAtStock(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var w=worker(t,s,5,2);w.setNoAi(true);
        var other=worker(t,s,4,4);other.setNoAi(true);
        var c=Worker.stock(l,s.village());
        c.setItem(1,new ItemStack(Items.BREAD,3));c.setItem(2,new ItemStack(Items.APPLE,2));
        check(t,ResidentChoices.set(w,ResidentChoices.FOOD,"minecraft:apple"),"Apple setting rejected");
        check(t,!ResidentChoices.set(w,ResidentChoices.FOOD,"minecraft:diamond")
            &&!ResidentChoices.set(w,ResidentChoices.LEGS,"minecraft:iron_boots")
            &&!ResidentChoices.set(w,ResidentChoices.MAIN,"bad id"),"Invalid filters accepted");
        var saved=new CompoundTag();w.saveWithoutId(saved);
        var copy=SettlementMod.WORKER.get().create(l);
        check(t,copy!=null,"Cannot create restored resident");copy.load(saved);
        check(t,"minecraft:apple".equals(ResidentChoices.value(copy,ResidentChoices.FOOD))
            &&ResidentChoices.value(other,ResidentChoices.FOOD).isEmpty(),"Preference not saved or leaked between workers");
        t.runAfterDelay(12,()->{
            var routine=new Routine(w);var n=new CompoundTag();n.putLong("FedUntil",1);routine.load(n);
            check(t,routine.idle(l,s.village(),l.getGameTime(),1000)&&"routine_eat".equals(w.status()),"Resident did not eat");
            check(t,stockCount(t,s,Items.BREAD)==3&&stockCount(t,s,Items.APPLE)==1,"Resident ignored selected food");
            check(t,ResidentChoices.set(w,ResidentChoices.FOOD,"")&&ResidentChoices.value(w,ResidentChoices.FOOD).isEmpty(),"Could not reset diet");
            t.succeed();
        });
    }

    @GameTest(template="settlement_test",timeoutTicks=600)
    public static void combatKitPicksRequestedArmorAndWeapon(GameTestHelper t){
        var s=setup(t,0);var v=s.village();v.wartime=true;
        var c=Worker.stock(t.getLevel(),v);
        c.setItem(1,new ItemStack(Items.IRON_HELMET));c.setItem(2,new ItemStack(Items.LEATHER_HELMET));
        c.setItem(3,new ItemStack(Items.IRON_SWORD));c.setItem(4,new ItemStack(Items.STONE_AXE));c.setItem(5,new ItemStack(Items.SHIELD));
        var w=worker(t,s,3,3);
        check(t,ResidentChoices.set(w,ResidentChoices.MAIN,"minecraft:stone_axe")
            &&ResidentChoices.set(w,ResidentChoices.HEAD,"minecraft:leather_helmet"),"Equipment preference rejected");
        t.startSequence().thenWaitUntil(()->{
            check(t,w.combatVisible()&&w.getMainHandItem().is(Items.STONE_AXE)
                &&w.getItemBySlot(EquipmentSlot.HEAD).is(Items.LEATHER_HELMET),"Resident ignored selected equipment: "+w.status());
            check(t,stockCount(t,s,Items.IRON_HELMET)==1&&stockCount(t,s,Items.IRON_SWORD)==1,"Resident took unrelated equipment");
        }).thenExecute(()->{
            check(t,ResidentChoices.set(w,ResidentChoices.MAIN,"minecraft:iron_sword")
                &&ResidentChoices.set(w,ResidentChoices.HEAD,"minecraft:iron_helmet"),"Cannot change equipment at runtime");
        }).thenWaitUntil(()->{
            check(t,w.getMainHandItem().is(Items.IRON_SWORD)&&w.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET),"Changed kit was not equipped");
        }).thenExecute(()->v.wartime=false).thenWaitUntil(()->{
            check(t,stockCount(t,s,Items.STONE_AXE)==1&&stockCount(t,s,Items.LEATHER_HELMET)==1
                &&stockCount(t,s,Items.IRON_SWORD)==1&&stockCount(t,s,Items.IRON_HELMET)==1,"Kit replacement lost equipment");
        }).thenSucceed();
    }
}
