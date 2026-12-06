package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class LadderNavigationTests {
    private static Vec3 center(GameTestHelper t,BlockPos p){return Vec3.atBottomCenterOf(t.absolutePos(p));}
    private static boolean arrives(Worker w,Vec3 p){return w.position().distanceToSqr(p)<.40&&w.isOnGround();}
    @GameTest(template="settlement_test",timeoutTicks=300)
    public static void workersNavigateLaddersInBothDirections(GameTestHelper t){
        setup(t,0);
        var lower=new BlockPos(4,1,6);var upper=new BlockPos(7,6,6);
        for(int y=1;y<=5;y++){
            t.setBlock(new BlockPos(6,y,6),Blocks.STONE);
            t.setBlock(new BlockPos(5,y,6),Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING,Direction.WEST));
        }
        t.setBlock(upper.below(),Blocks.STONE);
        // No mining assignments or special MineClimb state: use the same path
        // request ordinary fetching, hauling and building use.
        var w=t.spawn(SettlementMod.WORKER.get(),lower);var nav=w.getNavigation();
        var last=new Vec3[]{w.position()};float hp=w.getHealth();
        t.onEachTick(()->{
            check(t,w.position().distanceToSqr(last[0])<1.6,"Movement jumped instead of climbing");
            check(t,w.getHealth()==hp,"Climbing damaged the worker");
            last[0]=w.position();
        });
        t.startSequence().thenIdle(5).thenExecute(()->{
            var path=nav.createPath(t.absolutePos(upper),0);
            check(t,path!=null&&path.canReach(),"No route up the ladder");
            check(t,nav.moveTo(path,1),"Couldn't start climbing up");
        }).thenWaitUntil(()->check(t,arrives(w,center(t,upper)),"Not on upper landing: "+w.position()))
          .thenExecute(()->{
            var path=nav.createPath(t.absolutePos(lower),0);
            check(t,path!=null&&path.canReach(),"No route down the ladder");
            check(t,nav.moveTo(path,1),"Couldn't start climbing down");
        }).thenWaitUntil(()->check(t,arrives(w,center(t,lower)),"Not on lower landing: "+w.position())).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=75)
    public static void deepFreeFallIsNotAMiningShortcut(GameTestHelper t){
        setup(t,0);
        var high=new BlockPos(5,6,7);var low=new BlockPos(7,1,7);
        for(int x=4;x<=6;x++)for(int z=6;z<=8;z++)t.setBlock(new BlockPos(x,5,z),Blocks.STONE);
        var w=t.spawn(SettlementMod.WORKER.get(),high);
        t.startSequence().thenIdle(8).thenExecute(()->{
            var path=w.getNavigation().createPath(t.absolutePos(low),0);
            check(t,path==null||!path.canReach(),"Navigation planned an unassisted five-block fall");
        }).thenSucceed();
    }
}
