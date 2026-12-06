package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class HusbandryTests {
    private static Husbandry.Paddock pen(GameTestHelper t) {
        return Husbandry.Paddock.of(t.absolutePos(new BlockPos(2, 0, 5)), t.absolutePos(new BlockPos(9, 0, 9)));
    }

    @GameTest(template = "settlement_test", timeoutTicks = 400)
    public static void herderFeedsTwoAdultsWithoutTouchingOutsideCow(GameTestHelper t) {
        var s = setup(t, 0);
        var l = t.getLevel();
        var v = s.village();
        v.low = v.high = null;
        var zone = pen(t);
        check(t, s.data().setPaddock(s.owner(), zone), "Paddock not selected");
        var copy = SettlementData.load(s.data().save(new CompoundTag())).get(s.owner());
        check(t, zone.equals(copy.paddock), "Paddock not persisted");
        var cow = t.spawn(EntityType.COW, new BlockPos(4, 1, 7));
        var mate = t.spawn(EntityType.COW, new BlockPos(6, 1, 7));
        var outside = t.spawn(EntityType.COW, new BlockPos(10, 1, 8));
        cow.setNoAi(true); mate.setNoAi(true); outside.setNoAi(true);
        var chest = Worker.stock(l, v);
        chest.setItem(0, new ItemStack(Items.WHEAT));
        chest.setItem(1, new ItemStack(Items.WHEAT));
        var w = worker(t, s, 4, 2);
        t.startSequence().thenWaitUntil(() -> {
            check(t, s.data().animalClaims.size() == 2, "Two adults were not uniquely reserved: " + w.status());
            check(t, !cow.isInLove() && !mate.isInLove() && !outside.isInLove(), "Fed from a distance");
        }).thenWaitUntil(() -> {
            check(t, cow.isInLove() && mate.isInLove(), "Waiting for feeding " + w.status());
            check(t, !outside.isInLove() && stockCount(t, s, Items.WHEAT) == 0, "Outside animals or feed accounting");
            check(t, s.data().animalClaims.isEmpty(), "Feeding claims leaked");
        }).thenSucceed();
    }

    @GameTest(template = "settlement_test", timeoutTicks = 400)
    public static void herderReturnsUnfedWheatWhenPaddockRemoved(GameTestHelper t) {
        var s = setup(t, 0);
        var l = t.getLevel();
        var v = s.village();
        v.low = v.high = null;
        check(t, s.data().setPaddock(s.owner(), pen(t)), "Paddock not selected");
        var cow = t.spawn(EntityType.COW, new BlockPos(4, 1, 7));
        var mate = t.spawn(EntityType.COW, new BlockPos(6, 1, 7));
        cow.setNoAi(true); mate.setNoAi(true);
        Worker.stock(l, v).setItem(0, new ItemStack(Items.WHEAT, 2));
        var w = worker(t, s, 4, 2);
        t.startSequence().thenWaitUntil(() -> check(t, w.status().equals("animal_feed"), "Herder did not take real feed " + w.status()))
          .thenExecute(() -> check(t, s.data().setPaddock(s.owner(), null), "Could not remove paddock"))
          .thenWaitUntil(() -> {
              check(t, stockCount(t, s, Items.WHEAT) == 2 && s.data().animalClaims.isEmpty(), "Feed not returned: " + w.status());
              check(t, !cow.isInLove() && !mate.isInLove(), "Feeding went through after removing paddock");
          }).thenSucceed();
    }
}
