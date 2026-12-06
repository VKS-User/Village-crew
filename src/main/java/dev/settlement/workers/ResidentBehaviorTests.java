package dev.settlement.workers;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.*;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class ResidentBehaviorTests {
    @GameTest(template="settlement_test",timeoutTicks=130)
    public static void residentNameAndIndividualDraftSurviveSave(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var w=WorkerTests.worker(t,s,3,3);
        var name=w.residentName();
        WorkerTests.check(t,w.hasCustomName()&&name.contains(" "),"NPC did not get a generated full name");
        w.setDrafted(true);
        var saved=w.saveWithoutId(new CompoundTag());
        var restored=SettlementMod.WORKER.get().create(t.getLevel());
        WorkerTests.check(t,restored!=null,"Missing worker type");
        restored.load(saved);
        WorkerTests.check(t,restored.drafted()&&restored.residentName().equals(name),"Personal draft or generated name was lost");
        restored.setCustomName(Component.literal("Сторож"));
        ResidentIdentity.ensure(restored);
        WorkerTests.check(t,restored.residentName().equals("Сторож"),"Generated identity overwrote a user nickname");
        restored.setCustomName(Component.translatable("settlementworkers.worker_name",1));
        ResidentIdentity.ensure(restored);
        WorkerTests.check(t,restored.residentName().equals(name),"Fingerprint does not migrate an old generic resident label");
        t.succeed();
    }

    @GameTest(template="settlement_test",timeoutTicks=180)
    public static void onlySelectedResidentEntersAndLeavesMilitaryDuty(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var v=s.village();
        var a=WorkerTests.worker(t,s,3,3);var b=WorkerTests.worker(t,s,7,3);
        a.setDrafted(true);
        t.startSequence().thenWaitUntil(()->{
            WorkerTests.check(t,a.combatVisible()&&a.inMilitary(v),"Draft did not enter military logic");
            WorkerTests.check(t,!b.drafted()&&!b.combatVisible()&&!v.wartime,"Draft silently put other residents or settlement at war");
        }).thenExecute(()->a.setDrafted(false)).thenWaitUntil(()->{
            WorkerTests.check(t,!a.combatVisible()&&!a.inMilitary(v),"Released worker remained military");
            WorkerTests.check(t,!a.status().startsWith("war_"),"Released status did not return to civilian work");
        }).thenSucceed();
    }

    @GameTest(template="settlement_test",timeoutTicks=180)
    public static void civilianDamageChoosesOnceAndEndsWithThreat(GameTestHelper t){
        var s=WorkerTests.setup(t,0);s.village().low=s.village().high=null;
        var w=WorkerTests.worker(t,s,4,5);
        var z=t.spawn(EntityType.ZOMBIE,new BlockPos(6,1,5));z.setNoAi(true);z.setSilent(true);
        z.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.CARVED_PUMPKIN));
        final String[] first={""};
        t.startSequence().thenIdle(4).thenExecute(()->{
            WorkerTests.check(t,w.hurt(DamageSource.mobAttack(z),2),"Failed to deliver a real hostile hit");
            var simple=new CivilianThreat();
            var draws=new AtomicInteger();
            simple.hit(z,20,()->{draws.incrementAndGet();return true;});
            simple.hit(z,60,()->{draws.incrementAndGet();return false;});
            WorkerTests.check(t,draws.get()==1&&simple.fleeing(),"Second hit rerolled the same encounter");
            simple.hit(z,400,()->{draws.incrementAndGet();return false;});
            WorkerTests.check(t,draws.get()==2&&!simple.fleeing(),"Later encounter did not pick independently");
        }).thenWaitUntil(()->{
            WorkerTests.check(t,w.status().equals("civilian_flee")||w.status().equals("civilian_defend"),"Real hit did not trigger a response");
            first[0]=w.status();
        }).thenIdle(24).thenExecute(()->{
            WorkerTests.check(t,w.hurt(DamageSource.mobAttack(z),1),"Failed to deliver follow-up hit");
        }).thenIdle(2).thenExecute(()->{
            WorkerTests.check(t,w.status().equals(first[0])&&!w.drafted(),"Call to defend itself changed response or drafted permanently");
            z.discard();
        }).thenWaitUntil(()->WorkerTests.check(t,!w.status().startsWith("civilian_"),"Civilian did not resume after threat vanished")).thenSucceed();
    }
}
