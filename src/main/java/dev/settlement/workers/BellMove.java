package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=SettlementMod.ID)
public final class BellMove {
    private static BlockPos shift(BlockPos p,BlockPos delta){return p==null?null:p.offset(delta);}
    @SubscribeEvent public static void pickUp(PlayerInteractEvent.RightClickBlock e){
        if(!(e.getEntity() instanceof ServerPlayer p)||e.getHand()!=InteractionHand.MAIN_HAND||!p.isShiftKeyDown()||!p.getMainHandItem().isEmpty())return;
        var l=p.getLevel();var d=SettlementData.get(l);var v=d.get(p.getUUID());var at=e.getPos();
        if(v==null||!at.equals(v.bell)||!l.getBlockState(at).is(Blocks.BELL)||p.isSpectator()||p.distanceToSqr(at.getX()+.5,at.getY()+.5,at.getZ()+.5)>36)return;
        if(v.raid.phase!=SettlementRaids.IDLE||v.projects.values().stream().anyMatch(x->x.active)||v.demolition!=null&&v.demolition.active){
            SettlementMod.say(p,"bell_move_jobs");return;
        }
        if(!l.mayInteract(p,at)||ForgeHooks.onBlockBreakEvent(l,p.gameMode.getGameModeForPlayer(),p,at)==-1)return;
        if(!l.removeBlock(at,false))return;
        var item=new ItemStack(Items.BELL);if(!p.addItem(item))p.drop(item,false);
        v.bellPacked=true;d.setDirty();SettlementMod.say(p,"bell_packed");
        e.setCanceled(true);e.setCancellationResult(InteractionResult.SUCCESS);
    }
    static boolean unpack(ServerPlayer player,SettlementData d,SettlementData.Village v,BlockPos to){
        var l=player.getLevel();var id=player.getUUID();
        if(!v.bellPacked||d.bellIsTaken(to,id)||!l.mayInteract(player,to))return false;
        var delta=to.subtract(v.bell);var target=new SettlementData.Village(to,v.chunks);
        var candidate=new ArrayList<BlockPos>();
        for(var p:new BlockPos[]{v.stock,v.table,v.low,v.high,v.mineOrigin})if(p!=null)candidate.add(p);
        for(var z:v.workZones.all()){candidate.add(z.low());candidate.add(z.high());}
        if(v.field!=null){candidate.add(v.field.low());candidate.add(v.field.high());}
        if(v.paddock!=null){candidate.add(v.paddock.low());candidate.add(v.paddock.high());}
        if(v.mine!=null){candidate.add(v.mine.low());candidate.add(v.mine.high());}
        candidate.addAll(v.extraStocks);candidate.addAll(v.personalChests.values());
        for(var zone:v.warehouses.values()){candidate.add(zone.low());candidate.add(zone.high());}
        for(var p:v.projects.values())candidate.addAll(p.cells.keySet());
        for(var job:v.crafts.values())if(job.station!=null)candidate.add(job.station);
        for(var from:candidate){
            var p=from.offset(delta);
            if(!target.contains(p)||l.isOutsideBuildHeight(p)||!l.getWorldBorder().isWithinBounds(p))return false;
        }
        // Avoid remapping work/storage onto another player's managed territory.
        for(var entry:d.villages.entrySet())if(!entry.getKey().equals(id)&&entry.getValue().box().inflate(0,384,0).intersects(target.box().inflate(0,384,0)))return false;
        v.stock=shift(v.stock,delta);v.table=shift(v.table,delta);v.low=shift(v.low,delta);v.high=shift(v.high,delta);
        var movedStocks=v.extraStocks.stream().map(p->p.offset(delta)).toList();v.extraStocks.clear();v.extraStocks.addAll(movedStocks);v.personalChests.replaceAll((w,p)->p.offset(delta));
        v.workZones.move(delta);
        if(v.field!=null)v.field=new Fields.Plot(v.field.low().offset(delta),v.field.high().offset(delta),v.field.crop());
        if(v.paddock!=null)v.paddock=new Husbandry.Paddock(v.paddock.low().offset(delta),v.paddock.high().offset(delta),v.paddock.limits());
        if(v.mine!=null){v.mine=new MineJob.Area(v.mine.low().offset(delta),v.mine.high().offset(delta));v.mineOrigin=shift(v.mineOrigin,delta);}
        v.warehouses.replaceAll((key,z)->{var n=z.save();n.putLong("Low",z.low().offset(delta).asLong());n.putLong("High",z.high().offset(delta).asLong());return Warehouse.Zone.load(n);});
        v.projects.replaceAll((key,q)->{
            var cells=new LinkedHashMap<BlockPos,Integer>();q.cells.forEach((p,k)->cells.put(p.offset(delta),k));
            return new Blueprints.Project(q.id,q.style,q.anchor.offset(delta),cells,q.total,false);
        });
        v.crafts.replaceAll((key,o)->new Crafting.Order(o.id,o.item,o.left,shift(o.station,delta),o.kind));
        v.demolition=null;v.buildBlocked.clear();v.invalidateWarehouses();v.bell=to.immutable();v.bellPacked=false;d.setDirty();return true;
    }
}
