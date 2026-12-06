package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;

@Mod.EventBusSubscriber(modid=SettlementMod.ID)
public final class SettlementDebug extends Item {
    SettlementDebug(){super(new Item.Properties().stacksTo(1).tab(CreativeModeTab.TAB_TOOLS));}
    @Override public void fillItemCategory(CreativeModeTab t,net.minecraft.core.NonNullList<ItemStack> out){
        if(SettlementOptions.debug())super.fillItemCategory(t,out);
    }
    static boolean allowed(ServerPlayer p){
        return p.isCreative()&&p.hasPermissions(2)&&SettlementOptions.debug()
            &&(p.getMainHandItem().is(SettlementMod.DEBUG_WAND.get())||p.getOffhandItem().is(SettlementMod.DEBUG_WAND.get()));
    }
    record Menu(boolean bell){}
    @Override public InteractionResultHolder<ItemStack> use(Level l,Player p,InteractionHand hand){
        if(p instanceof ServerPlayer sp&&allowed(sp))open(sp,false);
        return InteractionResultHolder.sidedSuccess(p.getItemInHand(hand),l.isClientSide);
    }
    @Override public InteractionResult useOn(net.minecraft.world.item.context.UseOnContext ctx){
        if(ctx.getPlayer() instanceof ServerPlayer p&&allowed(p))
            open(p,p.isShiftKeyDown()&&ctx.getLevel().getBlockState(ctx.getClickedPos()).is(Blocks.BELL));
        return InteractionResult.sidedSuccess(ctx.getLevel().isClientSide);
    }
    static void open(ServerPlayer p,boolean bell){SettlementMod.WIRE.send(PacketDistributor.PLAYER.with(()->p),new Menu(bell));}
    @SubscribeEvent public static void inspect(PlayerInteractEvent.EntityInteract e){
        if(!(e.getEntity() instanceof ServerPlayer p)||!p.isShiftKeyDown()||!allowed(p)||!(e.getTarget() instanceof Worker w)||!p.getUUID().equals(w.getOwner()))return;
        if(p.distanceToSqr(w)>36)return;
        var line=Component.empty();
        for(var k:WorkPriorities.COLUMNS)if(WorkerProfessions.skill(k)){
            if(!line.getSiblings().isEmpty())line.append(" · ");
            line.append(Component.translatable("settlementworkers.ui.job_"+k.name().toLowerCase(java.util.Locale.ROOT))).append(" "+w.professions.level(k));
        }
        SettlementMod.say(p,"debug_worker",w.getName(),w.needsPercent(),w.fatigue(),line,Component.translatable(SettlementMod.PREFIX+w.status()));
        e.setCanceled(true);e.setCancellationResult(InteractionResult.SUCCESS);
    }
    static void action(ServerPlayer p,int op,int power){
        var l=p.getLevel();var d=SettlementData.get(l);var v=d.get(p.getUUID());
        if(!allowed(p)||v==null||!SettlementMod.near(p,v.bell)||!l.hasChunkAt(v.bell))return;
        if(op==29){
            var at=v.bell;
            if(l.getBlockState(at).is(Blocks.BELL)){SettlementMod.say(p,"debug_bell_ready");return;}
            if(!l.isEmptyBlock(at)||!l.mayInteract(p,at)||l.isOutsideBuildHeight(at)||!l.getWorldBorder().isWithinBounds(at))return;
            var bell=Blocks.BELL.defaultBlockState();
            if(!bell.canSurvive(l,at)||net.minecraftforge.event.ForgeEventFactory.onBlockPlace(p,
                net.minecraftforge.common.util.BlockSnapshot.create(l.dimension(),l,at),net.minecraft.core.Direction.UP))return;
            if(l.setBlockAndUpdate(at,bell)){
                v.bellPacked=false;d.setDirty();SettlementMod.say(p,"debug_bell_ready");SettlementMod.layout(p,v);
            }
            return;
        }
        if(!l.getBlockState(v.bell).is(Blocks.BELL))return;
        switch(op){
            case 20 -> {
                var place=RescueCamps.find(l,d,v);
                if(RescueCamps.start(l,RescueCamps.Data.get(l),p.getUUID(),place,true))SettlementMod.say(p,"rescue_found",place.toShortString());
                else SettlementMod.say(p,"debug_no_camp");
            }
            case 21 -> {
                if(l.getDifficulty()==Difficulty.PEACEFUL||!SettlementRaids.warn(l,d,v,true,(key,args)->SettlementMod.say(p,key,args)))return;
                v.raid.max=Math.max(1,Math.min(3,power));v.raid.debugWaveSize=Math.max(2,Math.min(5,power+1));
            }
            case 22 -> {
                if(v.workerNumbers.size()>=16){SettlementMod.say(p,"limit");return;}
                for(var at:BlockPos.betweenClosed(v.bell.offset(-3,-1,-3),v.bell.offset(3,3,3))){
                    if(!Defense.safeTile(l,v,at))continue;
                    var w=SettlementMod.WORKER.get().create(l);if(w==null)return;
                    w.setOwner(p.getUUID());w.moveTo(at.getX()+.5,at.getY(),at.getZ()+.5,0,0);
                    if(!l.noCollision(w)||!l.addFreshEntity(w))continue;
                    d.add(p.getUUID(),w.getUUID());
                    w.setCustomName(Component.translatable("settlementworkers.worker_name",v.workerNumbers.get(w.getUUID())));
                    SettlementMod.say(p,"added");break;
                }
            }
            case 23 -> {if(!v.raid.forcesWar())v.wartime=!v.wartime;}
            case 24 -> {
                int ticks=Math.max(1,Math.min(12,power))*1000;
                l.setDayTime(l.getDayTime()+ticks);
                l.getEntitiesOfClass(Worker.class,v.box().inflate(0,128,0),w->p.getUUID().equals(w.getOwner())).forEach(w->w.advanceNeeds(ticks));
            }
            case 25 -> {
                var c=Stocks.pick(l,v,v.bell,inv->true,java.util.Set.of());
                if(c!=null){var inv=Stocks.at(l,v,c);if(inv!=null){
                    for(var item:new Item[]{Items.IRON_HELMET,Items.IRON_CHESTPLATE,Items.IRON_LEGGINGS,Items.IRON_BOOTS,Items.IRON_SWORD,Items.CROSSBOW,Items.SHIELD})
                        Worker.insert(inv,new ItemStack(item));
                    Worker.insert(inv,new ItemStack(Items.ARROW,32));inv.setChanged();
                    SettlementMod.say(p,"debug_gear_added");
                }}
            }
            case 26 -> {
                for(var at:Stocks.positions(l,v))if(!d.stockIsTaken(l,at,p.getUUID())){
                    var c=Stocks.at(l,v,at);if(c!=null){c.clearContent();c.setChanged();}
                }
                SettlementMod.say(p,"debug_stock_cleared");
            }
            case 27 -> {
                for(var project:v.projects.values())project.cells.keySet().forEach(at->d.buildClaims.remove(at.asLong()));
                v.projects.clear();SettlementMod.say(p,"debug_projects_cleared");
            }
            case 28 -> {
                if(v.raid.phase!=SettlementRaids.IDLE)return;
                v.low=v.high=null;v.workZones.clear();v.field=null;v.paddock=null;v.mine=null;v.mineVolume=false;v.mineOrigin=null;
                v.extraStocks.clear();v.stock=null;v.warehouses.clear();v.personalChests.clear();v.invalidateWarehouses();
                SettlementMod.say(p,"debug_zones_cleared");
            }
            default -> {return;}
        }
        d.setDirty();SettlementMod.layout(p,v);SettlementMod.views(p,d,v);SettlementMod.workView(p,v);SettlementRaids.send(p,v);
    }
}
