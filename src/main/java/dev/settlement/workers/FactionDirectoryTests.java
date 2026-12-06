package dev.settlement.workers;

import io.netty.buffer.Unpooled;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.Difficulty;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.check;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class FactionDirectoryTests {
    @GameTest(template="settlement_test")
    public static void factionDirectoryDoesNotDiscloseForeignRaidAndBoundsPacket(GameTestHelper t){
        var d=new SettlementData();var self=UUID.randomUUID();var other=UUID.randomUUID();
        d.create(self,BlockPos.ZERO);d.create(other,new BlockPos(90000,75,-90000));
        d.get(other).name="Северное поселение";d.get(other).raid.enabled=true;d.get(other).raid.phase=SettlementRaids.WAVE;
        d.get(other).raid.members.put(UUID.randomUUID(),BlockPos.ZERO);
        var list=SettlementFactions.collect(d,self,Difficulty.NORMAL,id->{check(t,id.equals(other),"Own profile queried");
            return new SettlementFactions.Owner("OfflineName",false);});
        check(t,list.settlements().size()==1&&list.settlements().get(0).name().equals("Северное поселение")&&
            list.settlements().get(0).owner().equals("OfflineName")&&!list.settlements().get(0).online()&&
            list.threat()==SettlementFactions.Threat.DISABLED&&list.enemies()==0,"Foreign raid or self leaked");
        d.get(self).raid.enabled=true;d.get(self).raid.phase=SettlementRaids.WAVE;
        d.get(self).raid.members.put(UUID.randomUUID(),BlockPos.ZERO);
        for(int i=0;i<60;i++)d.create(UUID.randomUUID(),new BlockPos(i*150,10,0));
        var reads=new AtomicInteger();
        var full=SettlementFactions.collect(d,self,Difficulty.NORMAL,id->{reads.incrementAndGet();return new SettlementFactions.Owner("  "+String.valueOf((char)167)+"\n"+"Д".repeat(90),true);});
        check(t,full.truncated()&&full.settlements().size()==48&&reads.get()==48&&full.threat()==SettlementFactions.Threat.RAID&&full.enemies()==1,"Unbounded lookup or wrong own threat");
        var packet=new FriendlyByteBuf(Unpooled.buffer());
        try {
            SettlementFactions.encode(full,packet);
            check(t,SettlementFactions.decode(packet).equals(full),"Directory packet mismatch");
        } finally {packet.release();}
        t.succeed();
    }
}
