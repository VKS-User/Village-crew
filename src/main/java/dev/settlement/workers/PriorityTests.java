package dev.settlement.workers;

import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder(SettlementMod.ID)
@net.minecraftforge.gametest.PrefixGameTestTemplate(false)
public final class PriorityTests {
    @GameTest(template="settlement_test",timeoutTicks=40)
    public static void originalPriorityScaleAndColumnOrder(GameTestHelper t){
        var s=WorkerTests.setup(t,0);
        var r=s.village().priorities;
        for(var kind:WorkPriorities.COLUMNS)r.set(kind.ordinal(),0);
        var forest=WorkPriorities.Kind.FOREST;
        var mine=WorkPriorities.Kind.MINE;
        var farm=WorkPriorities.Kind.FARM;
        var build=WorkPriorities.Kind.BUILD;
        r.set(forest.ordinal(),4);
        r.set(mine.ordinal(),1);
        r.set(farm.ordinal(),1);
        r.set(build.ordinal(),5);
        var expected=java.util.List.of(mine,farm,forest,build);
        WorkerTests.check(t,r.ranking().equals(expected),"Priority selection did not match column order");
        var saved=SettlementData.load(s.data().save(new CompoundTag())).get(s.owner()).priorities;
        WorkerTests.check(t,saved.ranking().equals(expected)&&saved.get(build)==5,"Priorities 4 and 5 were not saved");
        t.succeed();
    }

    @GameTest(template="settlement_test",timeoutTicks=40)
    public static void legacyWorkersKeepRelativePriorityAndDisabledJobs(GameTestHelper t){
        var s=WorkerTests.setup(t,0);
        var actor=WorkerTests.worker(t,s,4,5);
        var raw=s.data().save(new CompoundTag());
        raw.remove("WorkPriorityFormat");
        var n=raw.getList("Villages",10).stream().map(CompoundTag.class::cast)
            .filter(x->x.getUUID("Owner").equals(s.owner())).findFirst().orElseThrow();
        n.putIntArray("Priorities",new int[]{0,3,2,1,1});
        n.getList("Workers",10).getCompound(0).putIntArray("Priorities",new int[]{0,1,2,3,0});
        var village=SettlementData.load(raw).get(s.owner());
        var individual=village.prioritiesFor(actor.getUUID());
        WorkerTests.check(t,village.priorities.get(WorkPriorities.Kind.BUILD)==1&&individual.get(WorkPriorities.Kind.BUILD)==5
            &&individual.get(WorkPriorities.Kind.FOREST)==1&&individual.get(WorkPriorities.Kind.MINE)==0,
            "Legacy settings reversed or a disabled job enabled");
        t.succeed();
    }
}
