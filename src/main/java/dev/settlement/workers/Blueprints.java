package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.AABB;

public final class Blueprints {
    static final int CAP=6, CELLS=180;
    static final Block[] BLOCKS={Blocks.OAK_PLANKS,Blocks.SPRUCE_PLANKS,Blocks.BIRCH_PLANKS,Blocks.OAK_LOG,Blocks.SPRUCE_LOG,
        Blocks.COBBLESTONE,Blocks.STONE_BRICKS,Blocks.BRICKS,Blocks.POLISHED_ANDESITE,Blocks.GLASS,Blocks.WHITE_WOOL,Blocks.TORCH,
        Blocks.TERRACOTTA,Blocks.DEEPSLATE_BRICKS,Blocks.BARREL,Blocks.CRAFTING_TABLE};
    static Block block(int type){
        if(type<0)return Blocks.AIR;
        type &= 0xffff;
        if(type<BLOCKS.length)return BLOCKS[type];
        return net.minecraft.core.Registry.BLOCK.byId(type-BLOCKS.length);
    }
    static int type(Block b){
        for(int i=0;i<BLOCKS.length;i++)if(BLOCKS[i]==b)return i;
        if(!canPlan(b))return -1;
        return BLOCKS.length+net.minecraft.core.Registry.BLOCK.getId(b);
    }
    static boolean canPlan(Block block){
        if(!(block.asItem() instanceof net.minecraft.world.item.BlockItem item)||item.getBlock()!=block)return false;
        // Placement uses one default block state and one stock item per cell.
        return !block.defaultBlockState().isAir()&&block.defaultBlockState().getFluidState().isEmpty()
            &&!(block instanceof DoorBlock||block instanceof DoublePlantBlock
                ||block instanceof GameMasterBlock||block instanceof LiquidBlock||block==Blocks.PISTON_HEAD
                ||block==Blocks.MOVING_PISTON||block instanceof FireBlock||block instanceof FallingBlock
                ||block instanceof NetherPortalBlock||block instanceof EndPortalBlock||block==Blocks.BEDROCK||block==Blocks.BARRIER||block==Blocks.LIGHT);
    }
    static boolean validType(int kind){
        if(kind<0)return false;
        int base=kind&0xffff,extra=kind>>>16;
        var block=block(kind);
        return (base<BLOCKS.length||canPlan(block)&&type(block)==base)&&(extra==0||extra<=8&&block instanceof BedBlock);
    }
    static int orientedBed(int kind,Direction dir){
        return block(kind) instanceof BedBlock?(kind&0xffff)|((1+2*dir.get2DDataValue())<<16):kind;
    }
    static boolean bedHead(int kind){return block(kind) instanceof BedBlock&&(kind>>>16)>0&&((kind>>>16)&1)==0;}
    private static Direction bedFacing(int kind){int extra=kind>>>16;return extra==0?Direction.NORTH:Direction.from2DDataValue((extra-1)/2);}
    static BlockState state(int kind){
        var b=block(kind);var state=b.defaultBlockState();
        return b instanceof BedBlock?state.setValue(BedBlock.FACING,bedFacing(kind)).setValue(BedBlock.PART,bedHead(kind)?BedPart.HEAD:BedPart.FOOT):state;
    }
    static BlockPos bedMate(BlockPos at,int kind){return block(kind) instanceof BedBlock?at.relative(bedHead(kind)?bedFacing(kind).getOpposite():bedFacing(kind)):null;}
    static int bedMateKind(int kind){int foot=orientedBed(kind,bedFacing(kind));return bedHead(kind)?foot:foot+(1<<16);}
    private static boolean paired(Project q,BlockPos at,int kind){
        var mate=bedMate(at,kind);return mate==null||Objects.equals(q.cells.get(mate),bedMateKind(kind));
    }
    static boolean matches(ServerLevel l,BlockPos at,int kind){
        if(!l.hasChunkAt(at))return false;
        var actual=l.getBlockState(at);var mate=bedMate(at,kind);
        if(mate==null)return actual.is(block(kind));
        if(!l.hasChunkAt(mate)||!actual.is(block(kind)))return false;
        var other=l.getBlockState(mate);
        return other.is(block(kind))&&actual.getValue(BedBlock.FACING)==bedFacing(kind)&&actual.getValue(BedBlock.PART)==(bedHead(kind)?BedPart.HEAD:BedPart.FOOT)
            &&other.getValue(BedBlock.FACING)==bedFacing(kind)&&other.getValue(BedBlock.PART)==(bedHead(kind)?BedPart.FOOT:BedPart.HEAD);
    }
    static class Project {
        final int id,style; int total; final BlockPos anchor;
        boolean active;
        final LinkedHashMap<BlockPos,Integer> cells;
        List<BlockPos> footprint;
        Project(int id,int style,BlockPos a,Map<BlockPos,Integer> cells,int total,boolean active){
            this.id=id;this.style=style;this.anchor=a;this.cells=new LinkedHashMap<>(cells);this.total=total;
            this.active=active;this.footprint=footprint(this.cells.keySet());
        }
        CompoundTag save(){
            var n=new CompoundTag();n.putInt("Id",id);n.putInt("Style",style);n.putInt("Total",total);n.putLong("At",anchor.asLong());n.putBoolean("Active",active);
            n.putLongArray("Footprint",footprint.stream().mapToLong(BlockPos::asLong).toArray());
            var ls=new ListTag();cells.forEach((p,k)->{var c=new CompoundTag();c.putLong("P",p.asLong());if(k<BLOCKS.length)c.putInt("B",k);else c.putString("Block",net.minecraft.core.Registry.BLOCK.getKey(block(k)).toString());if((k>>>16)>0)c.putInt("Shape",k>>>16);ls.add(c);});n.put("Cells",ls);return n;
        }
        static Project load(CompoundTag n){
            var cells=new LinkedHashMap<BlockPos,Integer>();
            for(var tag:n.getList("Cells",Tag.TAG_COMPOUND)){
                var c=(CompoundTag)tag;int k=c.getInt("B");
                if(c.contains("Block",Tag.TAG_STRING)){
                    var key=net.minecraft.resources.ResourceLocation.tryParse(c.getString("Block"));
                    k=key==null?-1:type(net.minecraft.core.Registry.BLOCK.get(key));
                }
                if(k>=0&&c.getInt("Shape")>=1&&c.getInt("Shape")<=8)k|=c.getInt("Shape")<<16;
                if(validType(k)&&cells.size()<CELLS)cells.put(BlockPos.of(c.getLong("P")),k);
            }
            var q=new Project(n.getInt("Id"),n.getInt("Style"),BlockPos.of(n.getLong("At")),cells,Math.max(cells.size(),n.getInt("Total")),!n.contains("Active")||n.getBoolean("Active"));
            if(q.active&&n.contains("Footprint"))q.footprint=footprint(Arrays.stream(n.getLongArray("Footprint")).limit(CELLS).mapToObj(BlockPos::of).toList());
            return q;
        }
    }
    static List<BlockPos> footprint(Collection<BlockPos> cells){
        var columns=new LinkedHashMap<Long,BlockPos>();
        for(var p:cells){
            long key=column(p.getX(),p.getZ());
            columns.merge(key,p,(a,b)->a.getY()<=b.getY()?a:b);
        }
        return List.copyOf(columns.values());
    }
    static long column(int x,int z){return ((long)x<<32)|(z&0xffffffffL);}
    static final int LINE_CAP=48;
    static List<BlockPos> line(BlockPos a,BlockPos b){
        long x=(long)b.getX()-a.getX(), y=(long)b.getY()-a.getY(), z=(long)b.getZ()-a.getZ();
        if((x==0?0:1)+(y==0?0:1)+(z==0?0:1)>1)return null;
        long len=Math.abs(x)+Math.abs(y)+Math.abs(z)+1;
        if(len>LINE_CAP)return null;
        var cells=new ArrayList<BlockPos>((int)len);
        for(int i=0;i<len;i++)cells.add(a.offset(Long.signum(x)*i,Long.signum(y)*i,Long.signum(z)*i).immutable());
        return List.copyOf(cells);
    }
    static String draft(ServerLevel l,SettlementData d,SettlementData.Village v,BlockPos at,int kind){
        return draftLine(l,d,v,at,at,kind);
    }
    static String draftLine(ServerLevel l,SettlementData d,SettlementData.Village v,BlockPos a,BlockPos b,int kind){
        if(!validType(kind)||bedHead(kind))return "bad_plan";
        var line=line(a,b);if(line==null)return "bad_line";
        var added=new LinkedHashMap<BlockPos,Integer>();
        if(block(kind) instanceof BedBlock)kind=orientedBed(kind,bedFacing(kind));
        for(var at:line){
            if(added.putIfAbsent(at,kind)!=null)return "overlap";
            var mate=bedMate(at,kind);
            if(mate!=null&&added.putIfAbsent(mate,bedMateKind(kind))!=null)return "overlap";
        }
        Project current=v.projects.values().stream().filter(q->!q.active).findFirst().orElse(null);
        if(current==null&&v.projects.size()>=CAP||current!=null&&current.cells.size()+added.size()>CELLS)return "plan_cap";
        var claimed=new HashSet<BlockPos>();
        for(var site:d.villages.values())for(var project:site.projects.values())claimed.addAll(project.cells.keySet());
        for(var at:added.keySet()){
            if(!valid(l,v,at))return "bounds";
            if(!empty(l,at))return "occupied";
            if(claimed.contains(at))return "overlap";
        }
        if(current==null){
            int id=++v.buildSerial;current=new Project(id,99,a.immutable(),added,added.size(),false);v.projects.put(id,current);
        }else{
            current.cells.putAll(added);current.total=current.cells.size();current.footprint=footprint(current.cells.keySet());
        }
        d.setDirty();return null;
    }
    static String activate(ServerLevel l,SettlementData d,SettlementData.Village v,int id){
        var q=v.projects.get(id);
        if(q==null||q.active||q.cells.isEmpty())return "bad_plan";
        for(var at:q.cells.keySet()){
            if(!paired(q,at,q.cells.get(at)))return "bad_plan";
            if(!valid(l,v,at))return "bounds";
            if(!empty(l,at))return "occupied";
        }
        q.active=true;d.setDirty();return null;
    }
    static boolean erase(SettlementData d,SettlementData.Village v,int id,BlockPos at){
        var q=v.projects.get(id);
        if(q==null||q.active||!removeUnit(q,at))return false;
        q.total=q.cells.size();q.footprint=footprint(q.cells.keySet());
        if(q.total==0)v.projects.remove(id);
        d.setDirty();return true;
    }
    static boolean eraseLine(ServerLevel l,SettlementData d,SettlementData.Village v,BlockPos a,BlockPos b){
        var points=line(a,b);if(points==null||points.stream().anyMatch(at->!valid(l,v,at)))return false;
        var q=v.projects.values().stream().filter(p->!p.active).findFirst().orElse(null);
        if(q==null)return false;
        boolean changed=false;for(var at:points)changed|=removeUnit(q,at);
        if(!changed)return false;
        q.total=q.cells.size();q.footprint=footprint(q.cells.keySet());
        if(q.total==0)v.projects.remove(q.id);
        d.setDirty();return true;
    }
    private static boolean removeUnit(Project q,BlockPos at){
        Integer kind=q.cells.remove(at);if(kind==null)return false;
        var mate=bedMate(at,kind);if(mate!=null)q.cells.remove(mate,bedMateKind(kind));
        return true;
    }
    static boolean free(ServerLevel l,UUID owner,Project p){
        return p.active&&SettlementMod.debugEnabled(l,owner);
    }
    private static boolean valid(ServerLevel l,SettlementData.Village v,BlockPos p){
        return !l.isOutsideBuildHeight(p)&&v.contains(p)&&l.getWorldBorder().isWithinBounds(p)&&l.hasChunkAt(p);
    }
    static int count(Container stock,Item it){
        if(stock==null)return 0;
        int count=0;for(int i=0;i<stock.getContainerSize();i++){var s=stock.getItem(i);if(s.is(it))count+=s.getCount();}return count;
    }
    private static Map<CompoundTag,Integer> batches(Container c,Item item){
        var result=new LinkedHashMap<CompoundTag,Integer>();if(c==null)return result;
        for(int i=0;i<c.getContainerSize();i++){
            var stack=c.getItem(i);if(stack.is(item))result.merge(stack.getTag(),stack.getCount(),Integer::sum);
        }
        return result;
    }
    static int largestBatch(Container c,Item item){return batches(c,item).values().stream().mapToInt(Integer::intValue).max().orElse(0);}
    static ItemStack take(Container stock,Item it){return take(stock,it,1);}
    static ItemStack take(Container stock,Item it,int count){
        if(stock==null||count<=0)return ItemStack.EMPTY;
        var best=batches(stock,it).entrySet().stream().max(Map.Entry.comparingByValue()).orElse(null);
        if(best==null)return ItemStack.EMPTY;
        ItemStack batch=ItemStack.EMPTY;
        for(int i=0;i<stock.getContainerSize()&&count>0;i++){
            var stack=stock.getItem(i);
            if(!stack.is(it)||!Objects.equals(best.getKey(),stack.getTag())||!batch.isEmpty()&&!ItemStack.isSameItemSameTags(batch,stack))continue;
            int amount=Math.min(count,stack.getMaxStackSize()-batch.getCount());
            if(amount<=0)break;
            var part=stock.removeItem(i,amount);
            if(part.isEmpty())continue;
            if(batch.isEmpty())batch=part;else batch.grow(part.getCount());
            count-=part.getCount();
        }
        if(!batch.isEmpty())stock.setChanged();
        return batch;
    }
    static void done(SettlementData data,SettlementData.Village v,Project project,BlockPos p){
        var kind=project.cells.get(p);
        if(kind!=null&&bedMate(p,kind)!=null)v.buildBlocked.remove(bedMate(p,kind).asLong());
        removeUnit(project,p);
        v.buildBlocked.remove(p.asLong());
        if(project.cells.isEmpty()){
            v.projects.remove(project.id);v.completedProjects.addLast(project.id);
            while(v.completedProjects.size()>12)v.completedProjects.removeFirst();
        }
        data.setDirty();
    }
    static boolean clearable(net.minecraft.world.level.block.state.BlockState state){
        var material=state.getMaterial();
        return state.getFluidState().isEmpty()&&material.isReplaceable()
            &&!state.hasBlockEntity()&&!state.is(net.minecraft.tags.BlockTags.CROPS)&&!state.is(net.minecraft.tags.BlockTags.SAPLINGS)
            &&(material==net.minecraft.world.level.material.Material.REPLACEABLE_PLANT
                ||material==net.minecraft.world.level.material.Material.REPLACEABLE_FIREPROOF_PLANT
                ||state.is(net.minecraft.tags.BlockTags.REPLACEABLE_PLANTS));
    }
    static boolean empty(ServerLevel l,BlockPos p){
        if(!l.hasChunkAt(p))return false;
        var state=l.getBlockState(p);
        return (state.isAir()||clearable(state))&&l.getFluidState(p).isEmpty();
    }
    static boolean place(ServerLevel l,Worker w,BlockPos at,net.minecraft.world.level.block.state.BlockState replacement){
        if(!empty(l,at))return false;
        var original=l.getBlockState(at);
        boolean vegetation=clearable(original);
        if(vegetation&&net.minecraftforge.common.ForgeHooks.onBlockBreakEvent(l,net.minecraft.world.level.GameType.SURVIVAL,
                    net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(l),at)==-1)return false;
        var snapshot=net.minecraftforge.common.util.BlockSnapshot.create(l.dimension(),l,at);
        if(net.minecraftforge.event.ForgeEventFactory.onBlockPlace(w,snapshot,net.minecraft.core.Direction.UP)
            ||!l.getBlockState(at).equals(original))return false;
        var drops=vegetation?Block.getDrops(original,l,at,null,w,ItemStack.EMPTY):List.<ItemStack>of();
        // Replacing once avoids leaving a real hole if either permission check is denied.
        if(!l.setBlockAndUpdate(at,replacement))return false;
        for(var item:drops)Block.popResource(l,at,item);
        return true;
    }
    static boolean prepare(ServerLevel l,SettlementData.Village v,Project q,BlockPos at,int kind){
        if(bedHead(kind)||!valid(l,v,at)||!empty(l,at))return false;
        var mate=bedMate(at,kind);
        if(mate==null)return state(kind).canSurvive(l,at)&&(!q.cells.containsKey(at.below())||!l.getBlockState(at.below()).isAir());
        return paired(q,at,kind)&&valid(l,v,mate)&&empty(l,mate)&&bedFloor(l,at)&&bedFloor(l,mate);
    }
    private static boolean bedFloor(ServerLevel l,BlockPos at){
        return !l.isOutsideBuildHeight(at.below())&&l.getBlockState(at.below()).isFaceSturdy(l,at.below(),Direction.UP);
    }
    static boolean freeOfEntities(ServerLevel l,BlockPos p,int type){
        var mate=bedMate(p,type);
        return unobstructed(l,p,state(type))&&(mate==null||unobstructed(l,mate,state(bedMateKind(type))));
    }
    private static boolean unobstructed(ServerLevel l,BlockPos at,BlockState state){
        return l.isUnobstructed(null,state.getCollisionShape(l,at).move(at.getX(),at.getY(),at.getZ()));
    }
    static boolean place(ServerLevel l,Worker w,BlockPos foot,int kind){
        var head=bedMate(foot,kind);if(head==null)return place(l,w,foot,state(kind));
        if(bedHead(kind)||!empty(l,foot)||!empty(l,head)||!bedFloor(l,foot)||!bedFloor(l,head)||!freeOfEntities(l,foot,kind))return false;
        var oldFoot=l.getBlockState(foot);var oldHead=l.getBlockState(head);
        for(var at:List.of(foot,head))if(clearable(l.getBlockState(at))&&net.minecraftforge.common.ForgeHooks.onBlockBreakEvent(l,net.minecraft.world.level.GameType.SURVIVAL,
            net.minecraftforge.common.util.FakePlayerFactory.getMinecraft(l),at)==-1)return false;
        var dim=l.dimension();var snapshots=List.of(net.minecraftforge.common.util.BlockSnapshot.create(dim,l,foot),net.minecraftforge.common.util.BlockSnapshot.create(dim,l,head));
        if(net.minecraftforge.event.ForgeEventFactory.onMultiBlockPlace(w,snapshots,Direction.UP)||!l.getBlockState(foot).equals(oldFoot)||!l.getBlockState(head).equals(oldHead))return false;
        if(!l.setBlock(foot,state(kind),18))return false;
        if(!l.setBlock(head,state(bedMateKind(kind)),18)){l.setBlock(foot,oldFoot,18);return false;}
        var block=block(kind);l.updateNeighborsAt(foot,block);l.updateNeighborsAt(head,block);
        if(clearable(oldFoot))for(var drop:Block.getDrops(oldFoot,l,foot,null,w,ItemStack.EMPTY))Block.popResource(l,foot,drop);
        if(clearable(oldHead))for(var drop:Block.getDrops(oldHead,l,head,null,w,ItemStack.EMPTY))Block.popResource(l,head,drop);
        return true;
    }
    record Cell(BlockPos at,int type,int flag){}
    record Deficit(int type,int count){}
    record View(int id,int style,int total,BlockPos anchor,List<Cell> cells,List<Deficit> shortages,int reason,boolean active,List<BlockPos> footprint){}
    // Flags: 0 ready, 1 no stock, 2 obstruction, 3 path blocked, 4 worker en route.
    static List<View> views(ServerLevel l,SettlementData d,SettlementData.Village v){
        if(v==null)return List.of();
        Map<Item,Integer> amount=new HashMap<>();
        for(var project:v.projects.values())for(int type:project.cells.values())
            amount.putIfAbsent(block(type).asItem(),0);
        // Count each loaded chest once, not once for every different requested block type.
        if(!amount.isEmpty())for(var at:Stocks.available(l,v)){
            var chest=Stocks.at(l,v,at);if(chest==null)continue;
            for(int i=0;i<chest.getContainerSize();i++){
                var stack=chest.getItem(i);
                if(!stack.isEmpty())amount.computeIfPresent(stack.getItem(),(item,old)->old+stack.getCount());
            }
        }
        var result=new ArrayList<View>();
        UUID owner=d.villages.entrySet().stream().filter(e->e.getValue()==v).map(Map.Entry::getKey).findFirst().orElse(null);
        for(var q:v.projects.values()){
            var cells=new ArrayList<Cell>();var shortage=new java.util.TreeMap<Integer,Integer>();int reason=0;
            var supplies=q.active?amount:new HashMap<>(amount);
            boolean free=free(l,owner,q);
            var inTransit=new HashMap<Item,Integer>();
            if(q.active&&!free)for(var cell:q.cells.entrySet()){
                var claimant=d.buildClaims.get(cell.getKey().asLong());
                if(claimant!=null&&l.getEntity(claimant) instanceof Worker w){
                    var it=block(cell.getValue()).asItem();int count=w.buildMaterialCount(it);
                    if(count>1)inTransit.merge(it,count-1,Integer::sum);
                }
            }
            for(var item:q.cells.entrySet()){
                var at=item.getKey();int type=item.getValue(),flag=0;
                Item material=block(type).asItem();var mate=bedMate(at,type);
                if(!empty(l,at)||mate!=null&&!empty(l,mate)){flag=2;}
                else if(bedHead(type)){if(d.buildClaims.containsKey(mate.asLong()))flag=4;}
                else if(free){if(d.buildClaims.containsKey(at.asLong()))flag=4;}
                else if(d.buildClaims.containsKey(at.asLong())){
                    flag=4;var entity=l.getEntity(d.buildClaims.get(at.asLong()));
                    if(!(entity instanceof Worker w && w.hasBuildItem()) && supplies.get(material)>0)supplies.computeIfPresent(material,(k,n)->n-1);
                }
                else if(inTransit.getOrDefault(block(type).asItem(),0)>0){
                    inTransit.computeIfPresent(block(type).asItem(),(k,n)->n-1);
                    if(v.buildBlocked.getOrDefault(at.asLong(),0L)>l.getGameTime())flag=3;
                }
                else if(supplies.get(material)<=0){flag=1;shortage.merge(type,1,Integer::sum);}
                else {
                    supplies.computeIfPresent(material,(k,n)->n-1);
                    if(v.buildBlocked.getOrDefault(at.asLong(),0L)>l.getGameTime())flag=3;
                }
                if(flag<4)reason=Math.max(reason,flag);
                cells.add(new Cell(at,type,flag));
            }
            var deficits=new ArrayList<Deficit>();
            shortage.forEach((type,count)->deficits.add(new Deficit(type,count)));
            result.add(new View(q.id,q.style,q.total,q.anchor,List.copyOf(cells),List.copyOf(deficits),reason,q.active,q.footprint));
        }
        return List.copyOf(result);
    }
}
