package dev.settlement.workers;

import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

final class WorkTools {
    private static final int CAP=8;

    static boolean toolItem(ItemStack stack){
        if(stack.isEmpty()||!stack.isDamageableItem())return false;
        // The break speed/tool correctness predicates below decide compatibility with a block.
        return stack.getItem() instanceof DiggerItem||stack.getItem() instanceof ShearsItem||stack.getItem() instanceof SwordItem
            ||(stack.canPerformAction(net.minecraftforge.common.ToolActions.PICKAXE_DIG)
                  ||stack.canPerformAction(net.minecraftforge.common.ToolActions.AXE_DIG)
                  ||stack.canPerformAction(net.minecraftforge.common.ToolActions.SHOVEL_DIG)
                  ||stack.canPerformAction(net.minecraftforge.common.ToolActions.HOE_DIG)
                  ||stack.canPerformAction(net.minecraftforge.common.ToolActions.SHEARS_DIG));
    }

    static boolean suitable(BlockState block,ItemStack stack){
        return toolItem(stack)&&stack.getDamageValue()<stack.getMaxDamage()&&stack.getDestroySpeed(block)>1
            &&(!block.requiresCorrectToolForDrops()||stack.isCorrectToolForDrops(block));
    }
    static double speed(BlockState block,ItemStack tool){
        if(!suitable(block,tool))return 1;
        int efficiency=EnchantmentHelper.getItemEnchantmentLevel(Enchantments.BLOCK_EFFICIENCY,tool);
        return tool.getDestroySpeed(block)+(efficiency>0?1+efficiency*efficiency:0);
    }
    static int ticks(BlockState block,ServerLevel l,BlockPos at,ItemStack tool){
        if(block.isAir())return 0;
        double hardness=block.getDestroySpeed(l,at);
        if(hardness<0)return 240;
        double base=16+23*Math.max(.2,hardness);
        if(block.requiresCorrectToolForDrops()&&!suitable(block,tool))base*=1.6;
        return Math.max(6,Math.min(240,(int)Math.ceil(base/speed(block,tool))));
    }
    static List<ItemStack> drops(BlockState block,ServerLevel l,BlockPos at,BlockEntity be,Worker worker,ItemStack tool){
        if(block.requiresCorrectToolForDrops()&&!tool.isCorrectToolForDrops(block))return List.of();
        return Block.getDrops(block,l,at,be,worker,tool);
    }

    static final class Kit {
        private final ArrayList<ItemStack> pouch=new ArrayList<>();
        private boolean room(Worker w){return pouch.size()+(w.getMainHandItem().isEmpty()?0:1)<CAP;}
        void save(CompoundTag n){
            var list=new ListTag();
            for(var stack:pouch)if(!stack.isEmpty())list.add(stack.save(new CompoundTag()));
            n.put("WorkToolPouch",list); // The actual main-hand stack is saved by Mob.
        }
        void load(CompoundTag n){
            pouch.clear();
            for(var tag:n.getList("WorkToolPouch",Tag.TAG_COMPOUND)){
                if(pouch.size()>=CAP)break;
                var stack=ItemStack.of((CompoundTag)tag);
                if(!stack.isEmpty())pouch.add(stack);
            }
        }
        ItemStack choose(Worker w,BlockState block){
            var hand=w.getMainHandItem();
            int best=-1;
            var selected=suitable(block,hand)?hand:ItemStack.EMPTY;
            for(int i=0;i<pouch.size();i++){
                var candidate=pouch.get(i);
                if(suitable(block,candidate)&&(selected.isEmpty()||better(block,candidate,selected))){best=i;selected=candidate;}
            }
            if(best>=0){
                pouch.remove(best);
                if(!hand.isEmpty())pouch.add(hand);
                w.setItemSlot(EquipmentSlot.MAINHAND,selected);
            }else if(selected.isEmpty()&&toolItem(hand)&&pouch.size()<CAP){
                pouch.add(hand);w.setItemSlot(EquipmentSlot.MAINHAND,ItemStack.EMPTY);
            }
            return selected;
        }
        void wear(Worker w,ItemStack stack){
            if(!stack.isEmpty()&&stack==w.getMainHandItem())stack.hurtAndBreak(1,w,e->e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
        }
        void drop(Worker w){
            for(var stack:pouch)if(!stack.isEmpty())w.spawnAtLocation(stack);
            pouch.clear();
            var hand=w.getMainHandItem();
            if(toolItem(hand)){w.setItemSlot(EquipmentSlot.MAINHAND,ItemStack.EMPTY);w.spawnAtLocation(hand);}
        }
        boolean take(Worker w,BlockState block,Container stock){
            if(!room(w))return false;
            int slot=bestSlot(block,stock);
            if(slot<0)return false;
            var tool=stock.removeItem(slot,1);
            if(tool.isEmpty())return false;
            var carried=w.getMainHandItem();
            if(!carried.isEmpty())pouch.add(carried);
            w.setItemSlot(EquipmentSlot.MAINHAND,tool);stock.setChanged();
            return true;
        }
    }

    private static boolean better(BlockState block,ItemStack a,ItemStack b){
        int bySpeed=Double.compare(speed(block,a),speed(block,b));
        return bySpeed>0||bySpeed==0&&a.getMaxDamage()-a.getDamageValue()>b.getMaxDamage()-b.getDamageValue();
    }
    private static int bestSlot(BlockState block,Container stock){
        int best=-1;
        for(int i=0;i<stock.getContainerSize();i++){
            var stack=stock.getItem(i);
            if(suitable(block,stack)&&(best<0||better(block,stack,stock.getItem(best))))best=i;
        }
        return best;
    }

    static final class Fetch {
        private BlockPos chest;
        private BlockState checked;
        private final Set<BlockPos> tried=new HashSet<>();
        private boolean none;
        void reset(){chest=null;checked=null;tried.clear();none=false;}
        boolean pending(Worker w,ServerLevel l,SettlementData.Village v,BlockState block,long now,WorkPriorities.Kind kind){
            var personal=w.professions.specialty()==kind?v.personalChests.get(w.getUUID()):null;
            if(!w.workTool(block).isEmpty()){
                if(chest!=null)done(w);
                checked=null;tried.clear();none=false;return false;
            }
            if(checked!=block){
                if(chest!=null)done(w);
                checked=block;tried.clear();none=false;
            }
            if(none||!w.toolKit().room(w))return false;
            // A short, bounded search: skip vanished/moved stock and switches while maintaining
            // vanilla pathfinding and physically arriving before any inventory transfer.
            while(tried.size()<3){
                if(chest==null){
                    var box=Stocks.at(l,v,personal);
                    chest=personal!=null?(box!=null&&!tried.contains(personal)&&bestSlot(block,box)>=0?personal:null):
                        Stocks.pick(l,v,w.blockPosition(),c->bestSlot(block,c)>=0,tried);
                    if(chest==null){none=true;return false;}
                    w.stopPath();
                }
                var stock=Stocks.at(l,v,chest);
                if(stock==null||!(Stocks.registered(l,v,chest)||PersonalStorage.own(l,v,w.getUUID(),chest))||bestSlot(block,stock)<0){tried.add(chest);done(w);continue;}
                if(!w.reach(l,chest,now,false)){
                    if(w.travelExpired(now)){tried.add(chest);done(w);continue;}
                    return true;
                }
                w.toolKit().take(w,block,stock);
                done(w);return false;
            }
            return false;
        }
        private void done(Worker w){chest=null;w.stopPath();}
    }
}
