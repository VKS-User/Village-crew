package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.check;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class MapVisualRuleTests {
    @GameTest(template="settlement_test")
    public static void roofFilterKeepsWallsStairsAndLowerLevels(GameTestHelper t){
        var p=t.absolutePos(new BlockPos(4,4,4));
        var s=Blocks.OAK_STAIRS.defaultBlockState();
        var air=Blocks.AIR.defaultBlockState();
        var solid=Blocks.STONE.defaultBlockState();
        check(t,MapVisualRules.roof(p,s,p.getY(),q->air),"exposed suspended stairs should act as roof");
        check(t,MapVisualRules.roof(p,Blocks.OAK_PLANKS.defaultBlockState(),p.getY(),q->air),"elevated flat roof was not recognized");
        check(t,!MapVisualRules.roof(p,solid,p.getY(),q->air),"ordinary stone walls should not become roofs");
        check(t,!MapVisualRules.roof(p,s,p.getY()+1,q->air),"filtered below the roof plane");
        check(t,!MapVisualRules.roof(p,s,p.getY(),q->q.equals(p.below())?solid:air),"removed grounded stairs");
        check(t,!MapVisualRules.roof(p,s,p.getY(),q->q.equals(p.above(4))?solid:air),"removed a ceiling below another covering");
        check(t,MapVisualRules.foliage(Blocks.OAK_LEAVES.defaultBlockState())&&MapVisualRules.foliage(Blocks.VINE.defaultBlockState())
            &&!MapVisualRules.foliage(Blocks.OAK_LOG.defaultBlockState())&&!MapVisualRules.foliage(Blocks.WHEAT.defaultBlockState()),
            "foliage filter should keep trunks and crops");
        t.succeed();
    }
}
