package dev.settlement.workers;

import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class Stocks {
    static final int CAP=12;
    static List<BlockPos> positions(SettlementData.Village v){
        var p=new ArrayList<BlockPos>();if(v.stock!=null)p.add(v.stock);p.addAll(v.extraStocks);return p;
    }
    static List<BlockPos> positions(ServerLevel l,SettlementData.Village v){
        var points=new LinkedHashSet<BlockPos>();
        for(var p:positions(v))points.add(canonical(l,p));
        if(!v.warehouses.isEmpty()){
            refresh(l,v);
            for(var p:v.warehouseCache)if(Warehouse.at(l,v,p)!=null)points.add(canonical(l,p));
        }
        points.removeIf(at->PersonalStorage.privateAt(l,v,at));
        return List.copyOf(points);
    }
    private static void refresh(ServerLevel l,SettlementData.Village v){
        long now=l.getGameTime();
        if(now<v.warehouseCacheExpiry)return;
        var found=new LinkedHashSet<BlockPos>();
        // Warehouse edges and counts are bounded; examine only already loaded chunks.
        for(var zone:v.warehouses.values()){
            for(int x=zone.low().getX()>>4;x<=zone.high().getX()>>4;x++)
                for(int z=zone.low().getZ()>>4;z<=zone.high().getZ()>>4;z++){
                    var chunk=l.getChunkSource().getChunkNow(x,z);if(chunk==null)continue;
                    for(var p:chunk.getBlockEntitiesPos()){
                        if(!zone.contains(p)||!isStorage(chunk.getBlockState(p)))continue;
                        var other=SettlementData.otherChest(l,p);
                        if(zone.contains(other)&&v.contains(p)&&v.contains(other))found.add(canonical(l,p));
                    }
                }
        }
        v.warehouseCache=List.copyOf(found);
        v.warehouseCacheExpiry=now+20;
    }
    static BlockPos canonical(net.minecraft.world.level.Level l,BlockPos at){
        var other=SettlementData.otherChest(l,at);
        return at.compareTo(other)<=0?at:other;
    }
    static boolean isStorage(BlockState state){
        return state.getBlock() instanceof ChestBlock||state.is(Blocks.BARREL);
    }
    static boolean isStorage(ServerLevel l,BlockPos at){
        return at!=null&&l.hasChunkAt(at)&&isStorage(l.getBlockState(at));
    }
    // Existing job call sites use this to route to a stock container's accessible face.
    static boolean isChest(ServerLevel l,BlockPos at){return isStorage(l,at);}
    private static List<BlockPos> parts(ServerLevel l,BlockPos at){
        if(!isChest(l,at))return List.of();
        var second=SettlementData.otherChest(l,at);
        return second.equals(at)?List.of(at):List.of(at,second);
    }
    private static final double[][] FACES={{.5,.58,.5},{.5,.82,.5},{.16,.65,.5},{.84,.65,.5},{.5,.65,.16},{.5,.65,.84}};
    private static boolean canSee(ServerLevel l,Worker w,Vec3 eye,BlockPos half,List<BlockPos> parts){
        for(var f:FACES){
            var ray=l.clip(new ClipContext(eye,new Vec3(half.getX()+f[0],half.getY()+f[1],half.getZ()+f[2]),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,w));
            if(ray.getType()==HitResult.Type.MISS||parts.contains(ray.getBlockPos()))return true;
        }
        return false;
    }
    static boolean accessible(ServerLevel l,Worker w,BlockPos at){
        var parts=parts(l,at);
        for(var p:parts)if(w.adjacent(p,false)&&canSee(l,w,w.getEyePosition(),p,parts))return true;
        return false;
    }
    static Set<BlockPos> approaches(ServerLevel l,Worker w,BlockPos at){
        Set<BlockPos> options=new HashSet<>();
        var parts=parts(l,at);
        for(var half:parts)for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-1;dy<=1;dy++){
            if(dx*dx+dz*dz>5||dx==0&&dz==0)continue;
            var p=half.offset(dx,dy,dz);
            if(l.isOutsideBuildHeight(p)||!l.hasChunkAt(p)||!l.getWorldBorder().isWithinBounds(p)||WorkerGroundNavigation.blockedFoot(l,p))continue;
            var floor=l.getBlockState(p.below());
            if(!floor.isFaceSturdy(l,p.below(),Direction.UP)&&!floor.is(Blocks.FARMLAND))continue;
            if(!l.getBlockState(p).getCollisionShape(l,p).isEmpty()||!l.getBlockState(p.above()).getCollisionShape(l,p.above()).isEmpty()
                ||!l.getFluidState(p).isEmpty())continue;
            if(!l.getEntitiesOfClass(Worker.class,new AABB(p).inflate(-.13,.05,-.13),candidate->candidate!=w).isEmpty())continue;
            Vec3 from=new Vec3(p.getX()+.5,p.getY()+w.getEyeHeight(),p.getZ()+.5);
            if(canSee(l,w,from,half,parts))options.add(p.immutable());
        }
        return options;
    }
    static Container at(ServerLevel l,SettlementData.Village v,BlockPos p){
        if(p==null||l.isOutsideBuildHeight(p)||!l.hasChunkAt(p)||!v.contains(p)||!l.getWorldBorder().isWithinBounds(p))return null;
        var b=l.getBlockState(p);
        if(b.is(Blocks.BARREL))return l.getBlockEntity(p) instanceof BarrelBlockEntity barrel?barrel:null;
        if(!(b.getBlock() instanceof ChestBlock chest))return null;
        if(b.getValue(ChestBlock.TYPE)!=net.minecraft.world.level.block.state.properties.ChestType.SINGLE){
            var other=p.relative(ChestBlock.getConnectedDirection(b));
            if(!l.hasChunkAt(other)||!v.contains(other)||!l.getWorldBorder().isWithinBounds(other)||!SettlementData.otherChest(l,p).equals(other))return null;
        }
        return ChestBlock.getContainer(chest,b,l,p,false);
    }
    static boolean registered(ServerLevel l,SettlementData.Village v,BlockPos p){
        if(p==null||PersonalStorage.privateAt(l,v,p))return false;
        var at=canonical(l,p);
        return Warehouse.at(l,v,p)!=null||positions(v).stream().anyMatch(q->canonical(l,q).equals(at));
    }
    static boolean admit(ServerLevel l,SettlementData d,UUID owner,SettlementData.Village v,List<BlockPos> input,boolean remove){
        var set=new LinkedHashSet<BlockPos>();
        for(var p:positions(v))set.add(canonical(l,p));
        for(var p:input){
            var q=canonical(l,p);
            if(remove)set.remove(q);
            else{
                if(at(l,v,p)==null||PersonalStorage.privateAt(l,v,p)||d.stockIsTaken(l,p,owner))return false;
                set.add(q);
            }
        }
        if(set.size()>CAP)return false;
        var i=set.iterator();v.stock=i.hasNext()?i.next():null;v.extraStocks.clear();
        i.forEachRemaining(v.extraStocks::add);d.setDirty();return true;
    }
    static List<BlockPos> available(ServerLevel l,SettlementData.Village v){
        var out=new ArrayList<BlockPos>();var seen=new HashSet<BlockPos>();
        for(var p:positions(l,v))if(at(l,v,p)!=null&&seen.add(canonical(l,p)))out.add(p);
        return out;
    }
    static BlockPos pickSupplies(ServerLevel l,SettlementData.Village v,BlockPos origin,Item item,int demand,Set<BlockPos> skip){
        var points=available(l,v);points.sort(Comparator.comparingDouble(p->p.distSqr(origin)));
        BlockPos best=null;int score=0,limit=Math.max(1,Math.min(demand,item.getMaxStackSize()));
        for(var p:points){
            if(skip.contains(p))continue;
            int n=Math.min(limit,Blueprints.largestBatch(at(l,v,p),item));
            if(n>score){best=p;score=n;if(n>=limit)break;}
        }
        return best;
    }
    static BlockPos pick(ServerLevel l,SettlementData.Village v,BlockPos origin,Predicate<Container> ok,Set<BlockPos> skip){
        var points=available(l,v);points.sort(Comparator.comparingDouble(p->p.distSqr(origin)));
        for(var p:points)if(!skip.contains(p)&&ok.test(at(l,v,p)))return p;
        return null;
    }
    // Existing contents may still be withdrawn after filters change; only deliveries are filtered.
    static boolean accepts(ServerLevel l,SettlementData.Village v,BlockPos at,ItemStack stack){
        if(stack.isEmpty()||!registered(l,v,at))return false;
        var zone=Warehouse.at(l,v,at);
        return zone==null||zone.permits(stack);
    }
    static boolean canDeposit(ServerLevel l,SettlementData.Village v,BlockPos at,Container chest,Collection<ItemStack> cargo){
        if(chest==null)return false;
        for(var stack:cargo)if(accepts(l,v,at,stack)&&fits(chest,stack))return true;
        return false;
    }
    static BlockPos depositTarget(ServerLevel l,SettlementData.Village v,BlockPos origin,Collection<ItemStack> cargo,Set<BlockPos> skip){
        if(cargo.isEmpty()||cargo.stream().allMatch(ItemStack::isEmpty))return null;
        var points=available(l,v);
        points.sort(Comparator.<BlockPos>comparingInt(p->{var z=Warehouse.at(l,v,p);return z==null?0:-z.priority();})
            .thenComparingDouble(p->p.distSqr(origin)).thenComparingLong(BlockPos::asLong));
        for(var p:points)if(!skip.contains(p)&&canDeposit(l,v,p,at(l,v,p),cargo))return p;
        return null;
    }
    static void deposit(ServerLevel l,SettlementData.Village v,BlockPos at,Container chest,ItemStack stack){
        if(chest!=null&&accepts(l,v,at,stack)){Worker.insert(chest,stack);chest.setChanged();}
    }
    static int count(ServerLevel l,SettlementData.Village v,Item item){
        int amount=0;for(var p:available(l,v))amount+=Blueprints.count(at(l,v,p),item);return amount;
    }
    static int capacity(Container c,ItemStack s,int limit){
        if(c==null||s.isEmpty()||limit<=0)return 0;
        int room=0, stackLimit=Math.min(s.getMaxStackSize(),c.getMaxStackSize());
        for(int i=0;i<c.getContainerSize()&&room<limit;i++){
            if(!c.canPlaceItem(i,s))continue;
            var slot=c.getItem(i);
            if(slot.isEmpty())room+=stackLimit;
            else if(ItemStack.isSameItemSameTags(slot,s))room+=Math.max(0,stackLimit-slot.getCount());
        }
        return Math.min(room,limit);
    }
    static boolean fits(Container c,ItemStack s){return capacity(c,s,1)>0;}
}
