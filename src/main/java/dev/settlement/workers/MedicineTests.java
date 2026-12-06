package dev.settlement.workers;

import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.alchemy.*;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class MedicineTests {
    @GameTest(template="settlement_test",timeoutTicks=90)
    public static void selfHealingUsesOnlyRealPotionAndNoCivilianTreatmentInWar(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var w=worker(t,s,5,2);w.setNoAi(true);
        var stock=Worker.stock(l,s.village());
        stock.setItem(1,PotionUtils.setPotion(new ItemStack(Items.POTION),Potions.POISON));
        stock.setItem(2,PotionUtils.setPotion(new ItemStack(Items.POTION),Potions.HEALING));
        var job=new WorkerMedicine(w);
        t.runAfterDelay(12,()->{
            long now=l.getGameTime();
            w.setHealth(w.getMaxHealth()-4);
            s.village().wartime=true;
            check(t,!job.start(l,s.village(),now,WorkPriorities.Kind.PATIENT),"Civilian treatment started in combat");
            s.village().wartime=false;
            check(t,job.start(l,s.village(),now,WorkPriorities.Kind.PATIENT)&&job.active()
                &&job.discipline()==WorkPriorities.Kind.PATIENT,"Missing self-treatment job");
            check(t,job.tick(l,s.village(),now)&&!job.active()&&w.getHealth()==w.getMaxHealth(),"Healing failed beside registered stock");
            check(t,stock.getItem(2).isEmpty()&&PotionUtils.getPotion(stock.getItem(1))==Potions.POISON
                &&w.hasItem(Items.GLASS_BOTTLE),"Medicine consumed incorrect resources");
            t.succeed();
        });
    }

    @GameTest(template="settlement_test",timeoutTicks=90)
    public static void doctorTreatsOnlyAnOwnedNearbyResident(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var w=worker(t,s,5,2);w.setNoAi(true);
        var patient=worker(t,s,6,2);patient.setNoAi(true);
        var other=worker(t,s,5,3);other.setNoAi(true);other.setOwner(java.util.UUID.randomUUID());
        var stock=Worker.stock(l,s.village());stock.setItem(2,PotionUtils.setPotion(new ItemStack(Items.POTION),Potions.STRONG_HEALING));
        var job=new WorkerMedicine(w);
        t.runAfterDelay(12,()->{
            long now=l.getGameTime();
            patient.setHealth(patient.getMaxHealth()-7);other.setHealth(other.getMaxHealth()-12);
            check(t,job.start(l,s.village(),now,WorkPriorities.Kind.MEDICINE)&&job.active()
                &&job.discipline()==WorkPriorities.Kind.MEDICINE,"Missing physician job");
            check(t,job.tick(l,s.village(),now)&&patient.getHealth()==patient.getMaxHealth()
                &&other.getHealth()<other.getMaxHealth(),"Treated wrong resident or ignored chosen patient");
            check(t,stock.getItem(2).isEmpty()&&w.hasItem(Items.GLASS_BOTTLE),"Potion was duplicated or not used");
            t.succeed();
        });
    }
}
