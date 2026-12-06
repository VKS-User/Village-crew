package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class AuxiliaryTests {
    @GameTest(template="settlement_test",timeoutTicks=300)
    public static void fireCrewWalksToFlameAndLeavesCampfire(GameTestHelper t){
        var s=WorkerTests.setup(t,0);
        var l=t.getLevel();var v=s.village();v.stock=null;
        var flame=new BlockPos(7,1,6);var campfire=new BlockPos(7,1,7);
        t.setBlock(flame.below(),Blocks.NETHERRACK);
        t.setBlock(flame,Blocks.FIRE);
        t.setBlock(campfire,Blocks.CAMPFIRE);
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,1,5));
        var initial=w.position();
        var duty=new AuxiliaryWork(w);
        t.succeedWhen(()->{
            long now=l.getGameTime();
            if(duty.active())duty.tick(l,v,now);else duty.startFire(l,v,now);
            WorkerTests.check(t,l.getBlockState(t.absolutePos(flame)).isAir(),"Regular fire was not extinguished");
            WorkerTests.check(t,w.position().distanceToSqr(initial)>1,"Fire was extinguished without approaching");
            WorkerTests.check(t,l.getBlockState(t.absolutePos(campfire)).is(Blocks.CAMPFIRE),"Crew deleted a campfire");
            WorkerTests.check(t,l.getEntitiesOfClass(ItemEntity.class,new AABB(t.absolutePos(flame)).inflate(2)).isEmpty(),"Extinguishing spawned drops");
        });
    }
    @GameTest(template="settlement_test",timeoutTicks=850)
    public static void anglerFetchesRodCastsAtWaterAndPersistsWear(GameTestHelper t){
        var s=WorkerTests.setup(t,0);
        var l=t.getLevel();var v=s.village();
        var stock=Worker.stock(l,v);
        var rod=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.FISHING_ROD);
        rod.setDamageValue(3);stock.setItem(0,rod);
        for(int x=6;x<=10;x++)for(int z=4;z<=8;z++)
            t.setBlock(new BlockPos(x,1,z),x==6||x==10||z==4||z==8?Blocks.STONE:Blocks.WATER);
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(3,1,6));
        var job=new AuxiliaryWork(w);
        WorkerTests.check(t,!job.startFishing(l,v,l.getGameTime()),"No mark still permits fishing");
        v.workZones.add(WorkZones.Kind.FISH,t.absolutePos(new BlockPos(7,1,5)),t.absolutePos(new BlockPos(9,1,7)),0,0);
        boolean[] waited={false};
        t.succeedWhen(()->{
            var now=l.getGameTime();
            if(job.active())job.tick(l,v,now);else job.startFishing(l,v,now);
            waited[0]|=w.status().equals("fishing_wait");
            WorkerTests.check(t,w.hasHaul(),"No actual fishing loot: "+w.status()+" at "+w.blockPosition());
            WorkerTests.check(t,waited[0]&&stock.getItem(0).isEmpty(),"Fishing skipped actual cast or duplicated its stock rod");
            var n=new net.minecraft.nbt.CompoundTag();job.save(n);
            var held=net.minecraft.world.item.ItemStack.of(n.getCompound("FishingRod"));
            WorkerTests.check(t,held.is(net.minecraft.world.item.Items.FISHING_ROD)&&held.getDamageValue()==4,"Rod wear was not saved");
        });
    }
}
