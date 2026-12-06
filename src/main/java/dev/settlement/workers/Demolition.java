package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.ForgeEventFactory;

/** One draft or active demolition order per settlement; the recorded state is a strict target snapshot. */
final class Demolition {
    static final int CAP=180, SPAN=24;
    private static final int VOLUME=CAP*2;

    static final class Order {
        final LinkedHashMap<BlockPos,BlockState> cells=new LinkedHashMap<>();
        boolean active;
        CompoundTag save(){
            var out=new CompoundTag();out.putBoolean("Active",active);var targets=new ListTag();
            cells.forEach((p,state)->{var tag=new CompoundTag();tag.putLong("At",p.asLong());tag.put("State",NbtUtils.writeBlockState(state));targets.add(tag);});
            out.put("Targets",targets);return out;
        }
        static Order load(CompoundTag n,SettlementData.Village v){
            var order=new Order();order.active=n.getBoolean("Active");
            var list=n.getList("Targets",Tag.TAG_COMPOUND);
            for(int i=0;i<Math.min(CAP,list.size());i++){
                var cell=list.getCompound(i);var at=BlockPos.of(cell.getLong("At"));
                var state=NbtUtils.readBlockState(cell.getCompound("State"));
                if(v.contains(at)&&allowedState(state))order.cells.put(at,state);
            }
            return order.cells.isEmpty()?null:order;
        }
    }

    record View(boolean active,List<BlockPos> cells){}
    static View view(SettlementData.Village v){
        var q=v.demolition;
        return q==null?new View(false,List.of()):new View(q.active,List.copyOf(q.cells.keySet()));
    }

    static String mark(ServerLevel l,SettlementData d,SettlementData.Village v,BlockPos a,BlockPos b){
        var q=v.demolition;if(q!=null&&q.active)return "demolition_active";
        long sx=Math.abs((long)a.getX()-b.getX())+1, sy=Math.abs((long)a.getY()-b.getY())+1, sz=Math.abs((long)a.getZ()-b.getZ())+1;
        if(sx>SPAN||sy>SPAN||sz>SPAN||sx*sy*sz>VOLUME)return "demolition_limit";
        var addition=new LinkedHashMap<BlockPos,BlockState>();
        for(var at:BlockPos.betweenClosed(a,b)){
            if(!valid(l,v,at))return "bounds";
            if(q!=null&&q.cells.containsKey(at))continue;
            var state=l.getBlockState(at);
            if(!eligible(l,d,v,at,state))continue;
            addition.put(at.immutable(),state);
            if(addition.size()+(q==null?0:q.cells.size())>CAP)return "demolition_limit";
        }
        if(addition.isEmpty())return "demolition_empty";
        if(q==null)v.demolition=q=new Order();
        q.cells.putAll(addition);d.setDirty();return null;
    }
    static boolean erase(ServerLevel l,SettlementData d,SettlementData.Village v,BlockPos at){
        var q=v.demolition;
        if(q==null||q.active||!valid(l,v,at)||q.cells.remove(at)==null)return false;
        if(q.cells.isEmpty())v.demolition=null;
        d.setDirty();return true;
    }
    static String activate(ServerLevel l,SettlementData d,SettlementData.Village v){
        var q=v.demolition;
        if(q==null||q.active||q.cells.isEmpty())return "demolition_empty";
        for(var e:q.cells.entrySet()){
            var at=e.getKey();
            if(!valid(l,v,at))return "bounds";
            if(!sameTarget(e.getValue(),l.getBlockState(at))||!eligible(l,d,v,at,e.getValue()))return "demolition_changed";
        }
        q.active=true;d.setDirty();return null;
    }
    static boolean cancel(SettlementData d,SettlementData.Village v){
        var q=v.demolition;if(q==null)return false;
        for(var p:q.cells.keySet())d.demolitionClaims.remove(p.asLong());
        v.demolition=null;d.setDirty();return true;
    }

    private static boolean valid(ServerLevel l,SettlementData.Village v,BlockPos p){
        return v.contains(p)&&!l.isOutsideBuildHeight(p)&&l.hasChunkAt(p)&&l.getWorldBorder().isWithinBounds(p);
    }
    private static boolean allowedState(BlockState s){
        var block=s.getBlock();
        return !s.isAir()&&s.getFluidState().isEmpty()&&!(block instanceof EntityBlock||block instanceof GameMasterBlock
            ||block instanceof DoorBlock||block instanceof DoublePlantBlock||block instanceof BedBlock
            ||block instanceof NetherPortalBlock||block instanceof EndPortalBlock||block instanceof FireBlock
            ||block instanceof AnvilBlock||block instanceof CraftingTableBlock||block instanceof FaceAttachedHorizontalDirectionalBlock
            ||block instanceof TrapDoorBlock||block instanceof BaseRailBlock||block instanceof FenceGateBlock
            ||block==Blocks.BEDROCK||block==Blocks.BARRIER||block==Blocks.LIGHT||block==Blocks.PISTON_HEAD
            ||block==Blocks.END_PORTAL_FRAME||block==Blocks.REDSTONE_WIRE||block==Blocks.BELL||block==Blocks.TNT);
    }
    private static boolean sameTarget(BlockState intended,BlockState actual){
        if(intended==actual)return true;
        if(intended==null||!actual.is(intended.getBlock()))return false;
        var block=intended.getBlock();
        boolean connected=block instanceof FenceBlock||block instanceof WallBlock||block instanceof IronBarsBlock;
        if(!connected&&!(block instanceof StairBlock))return intended.equals(actual);
        for(var property:intended.getProperties()){
            var name=property.getName();
            if(connected&&(name.equals("north")||name.equals("south")||name.equals("east")||name.equals("west")||block instanceof WallBlock&&name.equals("up")))continue;
            if(block instanceof StairBlock&&name.equals("shape"))continue;
            if(!Objects.equals(intended.getValues().get(property),actual.getValues().get(property)))return false;
        }
        return true;
    }
    private static boolean supportsAttachment(BlockState neighbor,Direction towardNeighbor){
        var block=neighbor.getBlock();var props=net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;
        if(block instanceof FaceAttachedHorizontalDirectionalBlock){
            var face=neighbor.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.ATTACH_FACE);
            return switch(face){case FLOOR->towardNeighbor==Direction.UP;case CEILING->towardNeighbor==Direction.DOWN;
                case WALL->neighbor.getValue(props)==towardNeighbor;};
        }
        return towardNeighbor.getAxis().isHorizontal()
            &&(block instanceof WallTorchBlock||block instanceof WallSignBlock||block instanceof LadderBlock||block instanceof TripWireHookBlock)
            &&(!neighbor.hasProperty(props)||neighbor.getValue(props)==towardNeighbor);
    }
    private static boolean eligible(ServerLevel l,SettlementData d,SettlementData.Village v,BlockPos p,BlockState s){
        if(!allowedState(s)||s.getDestroySpeed(l,p)<0||l.getBlockEntity(p)!=null||d.buildClaims.containsKey(p.asLong())
            ||d.mineClaims.containsKey(p.asLong())||d.fieldClaims.containsKey(p.asLong())||d.reserved.containsKey(p.asLong())
            ||!l.getEntitiesOfClass(net.minecraft.world.entity.decoration.HangingEntity.class,new AABB(p).inflate(.75)).isEmpty())return false;
        for(var site:d.villages.values()){
            if(site.projects.values().stream().anyMatch(q->q.cells.containsKey(p)))return false;
            if(site!=v&&site.contains(p)&&(site.bell.distSqr(p)<=v.bell.distSqr(p)
                ||site.demolition!=null&&site.demolition.cells.containsKey(p)))return false;
        }
        for(var side:Direction.values()){
            var n=p.relative(side);if(l.isOutsideBuildHeight(n)||!l.hasChunkAt(n)||!l.getFluidState(n).isEmpty())return false;
            var other=l.getBlockState(n);if(other.isAir())continue;
            var block=other.getBlock();
            // Avoid dropping attachments, powered mechanisms or gravity stacks as collateral.
            if(block instanceof BellBlock||block instanceof NetherPortalBlock||block instanceof EndPortalBlock)return false;
            if(side==Direction.UP&&(block instanceof FallingBlock||block instanceof BushBlock||block instanceof BaseRailBlock
                ||block instanceof CarpetBlock||block instanceof TorchBlock||block instanceof SignBlock||block instanceof SugarCaneBlock||other.is(Blocks.REDSTONE_WIRE)))return false;
            if(supportsAttachment(other,side))return false;
        }
        return true;
    }

    private final Worker w;
    private Order order,resuming;
    private BlockPos cell;
    private static final int BATCH_BLOCKS=8, BATCH_ITEMS=CargoLimit.MAX;
    private long until,strike,resumeUntil,resumeAt;
    private int worked,collected;
    private boolean findingTool;
    private final WorkTools.Fetch tools=new WorkTools.Fetch();
    private final Map<BlockPos,Long> blocked=new HashMap<>();
    Demolition(Worker worker){w=worker;}
    boolean active(){return cell!=null||resuming!=null;}
    void clear(SettlementData d){
        clearTarget(d);worked=collected=0;resuming=null;resumeUntil=resumeAt=0;
    }
    private void clearTarget(SettlementData d){
        if(cell!=null)d.demolitionClaims.remove(cell.asLong(),w.getUUID());
        cell=null;order=null;until=strike=0;findingTool=false;tools.reset();w.stopPath();
    }
    static boolean pending(SettlementData.Village v){return v!=null&&v.demolition!=null&&v.demolition.active;}
    boolean start(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        var q=v.demolition;if(q==null||!q.active)return false;
        blocked.values().removeIf(t->t<=now);
        var candidates=new ArrayList<BlockPos>();boolean dirty=false;
        for(var it=q.cells.entrySet().iterator();it.hasNext();){
            var e=it.next();var p=e.getKey();
            if(!valid(l,v,p))continue;
            if(!sameTarget(e.getValue(),l.getBlockState(p))){
                it.remove();d.demolitionClaims.remove(p.asLong());dirty=true;continue;
            }
            if(!blocked.containsKey(p)&&!d.demolitionClaims.containsKey(p.asLong())&&eligible(l,d,v,p,l.getBlockState(p)))candidates.add(p);
        }
        if(q.cells.isEmpty()){v.demolition=null;dirty=true;}
        if(dirty)d.setDirty();
        candidates.sort(Comparator.<BlockPos>comparingInt(p->-p.getY()).thenComparingDouble(p->p.distSqr(w.blockPosition())));
        for(var p:candidates.subList(0,Math.min(16,candidates.size()))){
            var ready=ready(l,q,p);
            Path path=ready?null:path(l,q,p);
            if(!ready&&(path==null||!path.canReach())){blocked.put(p,now+120);continue;}
            if(d.demolitionClaims.putIfAbsent(p.asLong(),w.getUUID())!=null)continue;
            order=q;cell=p;until=now+200;w.stopPath();
            if(path!=null)w.getNavigation().moveTo(path,.85);
            w.workState("demolition_work");return true;
        }
        if(v.demolition!=null)w.workState("demolition_wait");
        return false;
    }
    private boolean sees(ServerLevel l,Vec3 eye,BlockPos p){
        if(rayHits(l,eye,Vec3.atCenterOf(p),p))return true;
        for(var box:l.getBlockState(p).getShape(l,p).toAabbs()){
            if(rayHits(l,eye,box.getCenter().add(p.getX(),p.getY(),p.getZ()),p))return true;
        }
        return false;
    }
    private boolean rayHits(ServerLevel l,Vec3 from,Vec3 to,BlockPos p){
        var hit=l.clip(new ClipContext(from,to,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,w));
        return hit.getType()==HitResult.Type.BLOCK&&hit.getBlockPos().equals(p);
    }
    private boolean ready(ServerLevel l,Order q,BlockPos p){
        return w.isOnGround()&&!q.cells.containsKey(w.blockPosition().below())
            &&w.distanceToSqr(Vec3.atCenterOf(p))<=10.25&&sees(l,w.getEyePosition(),p);
    }
    private Path path(ServerLevel l,Order q,BlockPos p){
        Set<BlockPos> stands=new HashSet<>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int y=-1;y<=1;y++){
            if(x*x+z*z>5||x==0&&z==0)continue;
            var at=p.offset(x,y,z);var ground=at.below();
            if(l.hasChunkAt(at)&&!q.cells.containsKey(ground)
                &&l.getBlockState(ground).isFaceSturdy(l,ground,Direction.UP)
                &&l.getBlockState(at).getCollisionShape(l,at).isEmpty()&&l.getBlockState(at.above()).getCollisionShape(l,at.above()).isEmpty()
                &&l.getFluidState(at).isEmpty()&&sees(l,Vec3.atBottomCenterOf(at).add(0,w.getEyeHeight(),0),p))stands.add(at);
        }
        return stands.isEmpty()?null:w.getNavigation().createPath(stands,0);
    }
    void tick(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        if(cell==null){
            if(resuming==null)return;
            if(v.demolition!=resuming||!resuming.active||now>=resumeUntil){finishBatch(d,now);return;}
            if(now>=resumeAt){
                resumeAt=now+12;
                if(start(l,d,v,now)){resuming=null;resumeAt=0;}
            }
            return;
        }
        if(v.demolition!=order||!order.active||!w.getUUID().equals(d.demolitionClaims.get(cell.asLong()))||!valid(l,v,cell)){clear(d);return;}
        var current=l.getBlockState(cell);var wanted=order.cells.get(cell);
        if(!sameTarget(wanted,current)){done(d,v,false);return;}
        if(!eligible(l,d,v,cell,current)){retry(d,now);return;}
        Path previousRoute=w.getNavigation().getPath();
        if(strike==0&&tools.pending(w,l,v,current,now,WorkPriorities.Kind.BUILD)){findingTool=true;return;}
        // An adjacent chest can complete the acquisition immediately, with no pending tick.
        if(findingTool||strike==0&&previousRoute!=null&&w.getNavigation().getPath()==null){
            findingTool=false;
            if(!ready(l,order,cell)){
                var route=path(l,order,cell);
                if(route==null||!route.canReach()){retry(d,now);return;}
                w.stopPath();w.getNavigation().moveTo(route,.85);
            }
            until=now+200;
        }
        if(!ready(l,order,cell)){if(now>=until)retry(d,now);return;}
        w.getNavigation().stop();w.getLookControl().setLookAt(cell.getX()+.5,cell.getY()+.55,cell.getZ()+.5);
        if(!l.getEntitiesOfClass(LivingEntity.class,new AABB(cell.above())).isEmpty()){retry(d,now);return;}
        var tool=w.workTool(current);
        if(strike==0){strike=now+WorkTools.ticks(current,l,cell,tool);w.swing(InteractionHand.MAIN_HAND);return;}
        if(now<strike){if((strike-now)%12==0)w.swing(InteractionHand.MAIN_HAND);return;}
        if(!ForgeEventFactory.getMobGriefingEvent(l,w)
            ||ForgeHooks.onBlockBreakEvent(l,GameType.SURVIVAL,FakePlayerFactory.getMinecraft(l),cell)==-1){retry(d,now);return;}
        if(!sameTarget(current,l.getBlockState(cell))){done(d,v,false);return;}
        var drops=l.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)?WorkTools.drops(current,l,cell,null,w,tool):List.<ItemStack>of();
        var stocks=Stocks.available(l,v);
        if(!l.destroyBlock(cell,false,w)){retry(d,now);return;}
        w.wearTool(tool);worked++;resumeUntil=0;
        for(var stack:drops){
            if(stocks.stream().anyMatch(at->Stocks.accepts(l,v,at,stack))){
                collected+=stack.getCount();w.stash(stack);
            }else Block.popResource(l,cell,stack);
        }
        var batch=order;
        order.cells.remove(cell);if(order.cells.isEmpty())v.demolition=null;
        clearTarget(d);d.setDirty();
        // Carry multiple salvage blocks in one trip, retaining only one world-target claim at a time.
        if(worked<BATCH_BLOCKS&&collected<BATCH_ITEMS&&w.carryRoom()>0&&v.demolition==batch){
            if(start(l,d,v,now))return;
            if(collected>0&&resume(batch,now))return;
        }
        finishBatch(d,now);
    }
    private boolean resume(Order batch,long now){
        if(resumeUntil==0)resumeUntil=now+144;
        if(now>=resumeUntil)return false;
        resuming=batch;resumeAt=now+8;w.workState("demolition_wait");return true;
    }
    private void finishBatch(SettlementData d,long now){
        boolean carried=collected>0;
        clear(d);w.workState(carried?"carry":"waiting");w.defer(now+5);
    }
    private void done(SettlementData d,SettlementData.Village v,boolean carried){
        order.cells.remove(cell);if(order.cells.isEmpty())v.demolition=null;
        clear(d);d.setDirty();w.workState(carried?"carry":"waiting");
    }
    private void retry(SettlementData d,long now){
        var batch=order;
        blocked.put(cell,now+(collected>0?60:160));
        if(collected>0){clearTarget(d);if(!resume(batch,now))finishBatch(d,now);return;}
        clear(d);w.workState("demolition_wait");w.defer(now+10);
    }
}
