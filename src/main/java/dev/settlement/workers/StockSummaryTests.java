package dev.settlement.workers;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder(SettlementMod.ID)
@net.minecraftforge.gametest.PrefixGameTestTemplate(false)
public final class StockSummaryTests {
    @GameTest(template="settlement_test")
    public static void communalSummaryCountsDoubleWithoutPersonal(GameTestHelper t){
        var s=WorkerTests.setup(t,0);var l=t.getLevel();var v=s.village();
        var a=t.absolutePos(new BlockPos(4,1,7));var b=t.absolutePos(new BlockPos(5,1,7));var own=t.absolutePos(new BlockPos(7,1,7));
        var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,net.minecraft.core.Direction.NORTH);
        l.setBlock(a,chest.setValue(ChestBlock.TYPE,ChestType.LEFT),2);
        l.setBlock(b,chest.setValue(ChestBlock.TYPE,ChestType.RIGHT),2);
        l.setBlock(own,chest,2);
        ((ChestBlockEntity)l.getBlockEntity(a)).setItem(0,new ItemStack(Items.WHEAT,10));
        ((ChestBlockEntity)l.getBlockEntity(b)).setItem(0,new ItemStack(Items.WHEAT,18));
        ((ChestBlockEntity)l.getBlockEntity(own)).setItem(0,new ItemStack(Items.WHEAT,41));
        v.stock=a;v.extraStocks.add(b);v.extraStocks.add(own);
        v.personalChests.put(java.util.UUID.randomUUID(),own);
        var summary=StockSummary.collect(l,v);
        var total=summary.rows().stream().filter(r->r.item().getPath().equals("wheat")).mapToLong(StockSummary.Row::count).sum();
        WorkerTests.check(t,total==28,"Double chest counted incorrectly or personal items leaked: "+total);
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        try{StockSummary.encode(summary,buf);WorkerTests.check(t,StockSummary.decode(buf).equals(summary),"Stock packet roundtrip failed");}finally{buf.release();}
        t.succeed();
    }
}
