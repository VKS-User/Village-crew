package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class PatchTests {
    @GameTest(template="settlement_test")
    public static void eraseDraftRowWithoutWorldChanges(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var l=t.getLevel();
        var a=t.absolutePos(new BlockPos(4,1,6));var b=t.absolutePos(new BlockPos(7,1,6));
        WorkerTests.check(t,Blueprints.draftLine(l,s.data(),s.village(),a,b,0)==null,"No draft");
        l.setBlockAndUpdate(a.east(),Blocks.GRASS.defaultBlockState());
        WorkerTests.check(t,Blueprints.eraseLine(l,s.data(),s.village(),a,a.east(2)),"Erase line failed");
        var q=s.village().projects.values().iterator().next();
        WorkerTests.check(t,q.cells.size()==1&&q.cells.containsKey(b)&&l.getBlockState(a.east()).is(Blocks.GRASS),"Wrong draft cells/world changed");
        WorkerTests.check(t,Blueprints.activate(l,s.data(),s.village(),q.id)==null,"Cannot activate draft");
        WorkerTests.check(t,!Blueprints.eraseLine(l,s.data(),s.village(),b,b),"Erased active project");
        t.succeed();
    }
    @GameTest(template="settlement_test")
    public static void newSettingsPersist(GameTestHelper t){
        var s=WorkerTests.setup(t,0);s.village().testMode=true;s.village().mineDepth=8;s.village().wartime=true;
        var loaded=SettlementData.load(s.data().save(new net.minecraft.nbt.CompoundTag())).get(s.owner());
        WorkerTests.check(t,loaded.testMode&&loaded.mineDepth==8&&loaded.wartime,"New state not persisted");
        WorkerTests.check(t,!SettlementMod.debugEnabled(t.getLevel(),s.owner()),"Offline settlement got free resources");
        t.succeed();
    }
    @GameTest(batch="isolated_wartime_resume",template="settlement_test",timeoutTicks=760)
    public static void wartimeReleasesWorkAndPeaceResumes(GameTestHelper t){
        var s=WorkerTests.setup(t,1);var l=t.getLevel();var log=WorkerTests.tree(t,5,7);
        var w=WorkerTests.worker(t,s,5,4);
        var enemy=t.spawn(EntityType.ZOMBIE,new BlockPos(5,1,5));
        enemy.setNoAi(true);enemy.setSilent(true);enemy.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,new ItemStack(Items.CARVED_PUMPKIN));
        t.startSequence().thenWaitUntil(()->WorkerTests.check(t,s.data().reserved.containsKey(log.asLong()),"No forestry claim before test"))
            .thenExecute(()->s.village().wartime=true)
            .thenWaitUntil(()->WorkerTests.check(t,!s.data().reserved.containsKey(log.asLong())&&enemy.getHealth()<20f,
                "Worker did not release its tree and engage hostile"))
            .thenIdle(20)
            .thenExecute(()->{
                WorkerTests.check(t,l.getBlockState(log).is(Blocks.BIRCH_LOG),"Continued cutting during war");
                s.village().wartime=false;enemy.discard();
            })
            .thenWaitUntil(()->WorkerTests.check(t,l.getBlockState(log).is(Blocks.BIRCH_SAPLING),"Peace did not restore forest work: "+w.status()+" at "+w.blockPosition()+" tree "+l.getBlockState(log)))
            .thenSucceed();
    }
}
