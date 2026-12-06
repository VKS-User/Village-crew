package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class WarfareKitTests {
    @GameTest(template="settlement_test",timeoutTicks=520)
    public static void ironAndArrowsReturnWhenWarehouseCanAcceptThem(GameTestHelper t){
        var s=setup(t,0);var v=s.village();v.wartime=true;
        var stock=Worker.stock(t.getLevel(),v);
        var pants=new ItemStack(Items.IRON_LEGGINGS);pants.setDamageValue(7);
        stock.setItem(0,new ItemStack(Items.IRON_HELMET));stock.setItem(1,new ItemStack(Items.IRON_CHESTPLATE));
        stock.setItem(2,pants);stock.setItem(3,new ItemStack(Items.IRON_BOOTS));
        stock.setItem(4,new ItemStack(Items.BOW));stock.setItem(5,new ItemStack(Items.ARROW,24));
        var w=worker(t,s,3,3);w.combatRoleOrder(Defense.RANGED);
        t.startSequence().thenWaitUntil(()->{
            check(t,w.combatVisible()&&w.getMainHandItem().is(Items.BOW),"Bow or synced wartime state missing");
            check(t,w.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET)&&w.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE)
                &&w.getItemBySlot(EquipmentSlot.LEGS).getDamageValue()==7&&w.getItemBySlot(EquipmentSlot.FEET).is(Items.IRON_BOOTS),"Iron kit or wear data missing");
            check(t,stockCount(t,s,Items.ARROW)==8,"Arrows not accounted for");
        }).thenExecute(()->{
            for(int i=0;i<stock.getContainerSize();i++)if(stock.getItem(i).isEmpty())stock.setItem(i,new ItemStack(Items.COBBLESTONE,64));
            v.wartime=false;
        }).thenIdle(25).thenExecute(()->{
            var saved=new CompoundTag();w.addAdditionalSaveData(saved);
            check(t,!w.combatVisible()&&w.getMainHandItem().isEmpty()&&w.getItemBySlot(EquipmentSlot.HEAD).isEmpty(),"War kit/HP bar not removed in peace");
            check(t,saved.getCompound("SettlementArms").getList("ReturnKit",net.minecraft.nbt.Tag.TAG_COMPOUND).size()>=5,"Overflowing chest destroyed or dropped pending kit");
            for(int i=0;i<stock.getContainerSize();i++)if(stock.getItem(i).is(Items.COBBLESTONE))stock.setItem(i,ItemStack.EMPTY);
        }).thenWaitUntil(()->{
            check(t,stockCount(t,s,Items.BOW)==1&&stockCount(t,s,Items.IRON_HELMET)==1&&stockCount(t,s,Items.IRON_CHESTPLATE)==1
                &&stockCount(t,s,Items.IRON_BOOTS)==1&&stockCount(t,s,Items.ARROW)==24,"Kit not restored: "+w.status());
            for(int i=0;i<stock.getContainerSize();i++)if(stock.getItem(i).is(Items.IRON_LEGGINGS)){
                check(t,stock.getItem(i).getDamageValue()==7,"Changed the condition of returned armor");return;
            }
            t.fail("Returned leggings are missing");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test")
    public static void followCanRestorePreviousGuardPost(GameTestHelper t){
        var s=setup(t,0);var w=worker(t,s,3,3);
        var d=new Defense();var post=t.absolutePos(new BlockPos(6,1,7));
        d.order(w,post,false);d.follow(w,s.owner());
        var data=new CompoundTag();d.save(data);
        var reload=new Defense();reload.load(data);
        check(t,reload.returnPrevious(w),"Previous post lost after save");
        var restored=new CompoundTag();reload.save(restored);
        var kit=restored.getCompound("SettlementArms");
        check(t,kit.getLong("Post")==post.asLong()&&!kit.hasUUID("Following")&&!reload.returnPrevious(w),"Returning did not restore just the prior post");
        t.succeed();
    }
}
