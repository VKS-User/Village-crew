package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.*;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.registries.ForgeRegistries;

final class Crafting {
    static final int CAP=12, REQ=256, BATCH_OPERATIONS=8, BATCH_OUTPUT=64;
    static final int WAIT=0, MATERIAL=1, TABLE=2, WORK=3, BLOCKED=4, FULL=5, STOCK=6, FUEL=7, STATION_PATH=8;
    enum Station {
        TABLE, FURNACE, ANVIL, SMOKER, BLAST, STONECUTTER;
        static Station at(Level l,BlockPos p){
            if(p==null||!l.hasChunkAt(p))return null;
            var b=l.getBlockState(p);
            if(b.is(Blocks.CRAFTING_TABLE))return TABLE;
            if(b.is(net.minecraft.tags.BlockTags.ANVIL))return ANVIL;
            if(b.is(Blocks.FURNACE))return FURNACE;
            if(b.is(Blocks.SMOKER))return SMOKER;
            if(b.is(Blocks.BLAST_FURNACE))return BLAST;
            if(b.is(Blocks.STONECUTTER))return STONECUTTER;
            return null;
        }
        boolean cooks(){return cookingType()!=null;}
        RecipeType<?> cookingType(){return switch(this){
            case FURNACE -> RecipeType.SMELTING;
            case SMOKER -> RecipeType.SMOKING;
            case BLAST -> RecipeType.BLASTING;
            default -> null;
        };}
        String workState(){return this==TABLE?"craft_make":"craft_make_"+name().toLowerCase(Locale.ROOT);}
    }
    static final class Order {
        final int id; final Item item; final BlockPos station; final Station kind; int left, status; long retryAt;
        Order(int id,Item item,int left,BlockPos station,Station kind){
            this.id=id;this.item=item;this.left=left;this.station=station==null?null:station.immutable();this.kind=kind;
        }
        WorkPriorities.Kind discipline(){return WorkRecipeCategory.of(kind,item);}
        BlockPos at(SettlementData.Village v){return station==null?v.table:station;}
        CompoundTag save(){
            var tag=new CompoundTag();tag.putInt("Id",id);tag.putInt("Left",left);
            tag.putString("Item",ForgeRegistries.ITEMS.getKey(item).toString());tag.putString("StationKind",kind.name());
            if(station!=null)tag.putLong("StationAt",station.asLong());return tag;
        }
        static Order read(CompoundTag t){
            var k=ResourceLocation.tryParse(t.getString("Item"));var it=k==null?Items.AIR:ForgeRegistries.ITEMS.getValue(k);
            int n=t.getInt("Left"),id=t.getInt("Id");
            if(it==null||it==Items.AIR||n<=0||n>REQ||id<=0)return null;
            var pos=t.contains("StationAt")?BlockPos.of(t.getLong("StationAt")):null;
            try{return new Order(id,it,n,pos,pos==null?Station.TABLE:Station.valueOf(t.getString("StationKind")));}
            catch(IllegalArgumentException ex){return null;}
        }
    }
    record View(int id,Item item,int left,int status,BlockPos station){}
    record Plan(Recipe<?> recipe,CraftingContainer grid,int[] slots){
        List<ItemStack> inputs(){
            var out=new ArrayList<ItemStack>();
            for(int i=0;i<9;i++)if(slots[i]>=0)out.add(grid.getItem(i).copy());
            return out;
        }
        ItemStack result(){return recipe instanceof CraftingRecipe r?r.assemble(grid):recipe.getResultItem().copy();}
        List<ItemStack> extras(){
            if(recipe instanceof CraftingRecipe r)return r.getRemainingItems(grid).stream().filter(s->!s.isEmpty()).map(ItemStack::copy).toList();
            var remainder=grid.getItem(1).getCraftingRemainingItem();
            return slots[1]>=0&&!remainder.isEmpty()?List.of(remainder):List.of();
        }
        int duration(){return recipe instanceof AbstractCookingRecipe r?Math.max(42,r.getCookingTime()):42;}
    }
    static boolean basic(CraftingRecipe r){return (r.getClass()==ShapedRecipe.class||r.getClass()==ShapelessRecipe.class)&&!r.getResultItem().isEmpty();}
    static boolean weapon(Item item){return item instanceof SwordItem||item instanceof BowItem||item instanceof CrossbowItem;}
    static List<? extends Recipe<?>> recipes(Level l,Station kind){
        var m=l.getRecipeManager();
        if(kind==Station.STONECUTTER)return m.getAllRecipesFor(RecipeType.STONECUTTING);
        if(kind.cooks())return switch(kind){
            case FURNACE -> m.getAllRecipesFor(RecipeType.SMELTING);
            case SMOKER -> m.getAllRecipesFor(RecipeType.SMOKING);
            case BLAST -> m.getAllRecipesFor(RecipeType.BLASTING);
            default -> List.of();
        };
        return m.getAllRecipesFor(RecipeType.CRAFTING).stream().filter(r->basic(r)&&(weapon(r.getResultItem().getItem())==(kind==Station.ANVIL))).toList();
    }
    static List<Item> catalog(Level l,Station kind){
        return recipes(l,kind).stream().map(Recipe::getResultItem).filter(s->!s.isEmpty()).map(ItemStack::getItem).distinct().toList();
    }
    static String add(ServerLevel l,SettlementData d,SettlementData.Village v,Item item,int count,boolean supply){
        return add(l,d,v,item,count,supply,null,Station.TABLE);
    }
    static String add(ServerLevel l,SettlementData d,SettlementData.Village v,Item item,int count,boolean supply,BlockPos at,Station kind){
        if(item==Items.AIR||count<=0||count>REQ||kind==null||recipes(l,kind).stream().noneMatch(r->r.getResultItem().is(item)))return "craft_invalid";
        var prev=v.crafts.values().stream().filter(o->o.item==item&&o.kind==kind&&Objects.equals(o.at(v),at==null?v.table:at)).findFirst().orElse(null);
        if(prev!=null){
            if(!supply&&prev.left+count>REQ)return "craft_cap";
            prev.left=supply?Math.max(prev.left,count):prev.left+count;prev.retryAt=0;
        }else{
            if(v.crafts.size()>=CAP)return "craft_cap";
            var o=new Order(++v.craftSerial,item,count,at,kind);v.crafts.put(o.id,o);
        }
        d.setDirty();return null;
    }
    static boolean station(ServerLevel l,SettlementData.Village v,Order o){
        BlockPos p=o.at(v);
        return p!=null&&v.contains(p)&&l.getWorldBorder().isWithinBounds(p)&&Station.at(l,p)==o.kind;
    }
    static List<View> view(SettlementData.Village v){return v==null?List.of():v.crafts.values().stream().map(o->new View(o.id,o.item,o.left,o.status,o.at(v))).toList();}
    static Plan find(ServerLevel l,Container stock,Item item){return find(l,stock,item,Station.TABLE);}
    static Plan find(ServerLevel l,Container stock,Item item,Station kind){
        return find(l,stock,item,kind,true);
    }
    static int missing(ServerLevel l,Container stock,Order order){
        return order.kind.cooks()&&find(l,stock,order.item,order.kind,false)!=null?FUEL:MATERIAL;
    }
    private static Plan find(ServerLevel l,Container stock,Item item,Station kind,boolean requireFuel){
        for(var recipe:recipes(l,kind).stream().filter(r->r.getResultItem().is(item)).sorted(Comparator.comparing(r->r.getId().toString())).toList()){
            var grid=new CraftingContainer(new net.minecraft.world.inventory.AbstractContainerMenu(null,0){
                @Override public boolean stillValid(net.minecraft.world.entity.player.Player p){return false;}
                @Override public ItemStack quickMoveStack(net.minecraft.world.entity.player.Player p,int s){return ItemStack.EMPTY;}
            },3,3);
            List<Ingredient> ingredients=recipe.getIngredients();
            if(ingredients.isEmpty()||ingredients.size()>9)continue;
            int[] left=new int[stock.getContainerSize()],slots=new int[9], budget={4096};
            Arrays.fill(slots,-1);for(int i=0;i<left.length;i++)left[i]=stock.getItem(i).getCount();
            var tests=new ArrayList<java.util.function.Predicate<ItemStack>>();
            for(var ingredient:ingredients)tests.add(ingredient.isEmpty()?null:ingredient::test);
            if(kind.cooks()){
                if(ingredients.size()!=1||!(recipe instanceof AbstractCookingRecipe cooking))continue;
                if(requireFuel){
                    // Burning capacity sufficient for this entire operation; never use the player's furnace slots.
                    tests.add(fuel->net.minecraftforge.common.ForgeHooks.getBurnTime(fuel,kind.cookingType())>=Math.max(1,cooking.getCookingTime()));
                }
            }
            int row=recipe instanceof ShapedRecipe shaped?shaped.getWidth():3;
            if(!fill(tests,0,row,stock,grid,left,slots,budget,kind.cooks()&&requireFuel))continue;
            if(recipe instanceof CraftingRecipe r&&!r.matches(grid,l))continue;
            var p=new Plan(recipe,grid,slots);if(p.result().is(item))return p;
        }
        return null;
    }
    private static boolean fill(List<java.util.function.Predicate<ItemStack>> in,int at,int row,Container stock,CraftingContainer grid,int[] left,int[] slots,int[] budget,boolean cooking){
        if(at==in.size())return true;
        if(--budget[0]<0)return false;
        var ingredient=in.get(at);
        if(ingredient==null)return fill(in,at+1,row,stock,grid,left,slots,budget,cooking);
        int g=at/row*3+at%row;
        boolean fuelSlot=cooking&&g==1;
        for(int pass=0;pass<(fuelSlot?2:1);pass++)for(int i=0;i<left.length&&budget[0]>=0;i++)if(left[i]>0&&ingredient.test(stock.getItem(i))){
            // Prefer dedicated coal/charcoal, rather than burning ingredients or building stock.
            if(fuelSlot&&(stock.getItem(i).is(Items.COAL)||stock.getItem(i).is(Items.CHARCOAL))!=(pass==0))continue;
            left[i]--;slots[g]=i;var s=stock.getItem(i).copy();s.setCount(1);grid.setItem(g,s);
            if(fill(in,at+1,row,stock,grid,left,slots,budget,cooking))return true;
            left[i]++;slots[g]=-1;grid.setItem(g,ItemStack.EMPTY);
        }
        return false;
    }
    static SimpleContainer copy(Container c){
        var t=new SimpleContainer(c.getContainerSize());for(int i=0;i<c.getContainerSize();i++)t.setItem(i,c.getItem(i).copy());return t;
    }
    private static boolean withdraw(Container shadow,Plan plan){
        for(int i=0;i<9;i++){
            int slot=plan.slots[i];if(slot<0)continue;
            var have=shadow.getItem(slot);
            if(have.isEmpty()||!ItemStack.isSameItemSameTags(have,plan.grid.getItem(i)))return false;
            shadow.removeItem(slot,1);
        }
        return true;
    }
    static int estimateBatch(ServerLevel l,Container c,Order o){
        var shadow=copy(c);int made=0;
        for(int runs=0;runs<BATCH_OPERATIONS&&made<o.left&&made<BATCH_OUTPUT;runs++){
            var p=find(l,shadow,o.item,o.kind);if(p==null)break;
            int count=p.result().getCount();if(count<=0||made>0&&made+count>BATCH_OUTPUT||!withdraw(shadow,p))break;
            made+=count;
        }
        return made;
    }
    static List<Plan> takeBatch(ServerLevel l,SettlementData.Village v,BlockPos from,Container stock,Order o){
        return takeBatch(l,v,from,stock,o,CargoLimit.MAX);
    }
    static boolean peakFits(List<Plan> plans,int room){
        int count=0;
        for(var plan:plans)count+=CargoLimit.count(plan.inputs());
        if(count>room)return false;
        for(var plan:plans){
            count-=CargoLimit.count(plan.inputs());
            count+=plan.result().getCount()+CargoLimit.count(plan.extras());
            if(count>room)return false;
        }
        return true;
    }
    static List<Plan> takeBatch(ServerLevel l,SettlementData.Village v,BlockPos from,Container stock,Order o,int room){
        if(room<=0)return List.of();
        var shadow=copy(stock);
        var accepted=new ArrayList<Plan>();
        var deliveries=new ArrayList<ItemStack>();
        var destinations=new ArrayList<>(Stocks.available(l,v));
        destinations.remove(from);destinations.add(0,from);
        int made=0;
        while(accepted.size()<BATCH_OPERATIONS&&made<o.left){
            var p=find(l,shadow,o.item,o.kind);
            if(p==null)break;
            var result=p.result();
            if(result.isEmpty()||made>0&&made+result.getCount()>BATCH_OUTPUT)break;
            var after=copy(shadow);
            if(!withdraw(after,p))break;
            var proposed=new ArrayList<>(deliveries);
            proposed.add(result);proposed.addAll(p.extras());
            accepted.add(p);
            if(!peakFits(accepted,room)||!canStore(l,v,from,after,destinations,proposed)){
                accepted.remove(accepted.size()-1);break;
            }
            deliveries=proposed;made+=result.getCount();shadow=after;
        }
        if(accepted.isEmpty())return List.of();
        // No real inventory is changed until the entire batch has been planned.
        for(int i=0;i<stock.getContainerSize();i++){
            int used=stock.getItem(i).getCount()-shadow.getItem(i).getCount();
            if(used>0)stock.removeItem(i,used);
        }
        stock.setChanged();
        return List.copyOf(accepted);
    }
    private static boolean canStore(ServerLevel l,SettlementData.Village v,BlockPos from,Container after,List<BlockPos> destinations,List<ItemStack> deliveries){
        var shadowDestinations=new HashMap<BlockPos,SimpleContainer>();
        for(var value:deliveries){
            var remainder=value.copy();
            for(var at:destinations){
                if(!Stocks.accepts(l,v,at,remainder))continue;
                var c=at.equals(from)?after:Stocks.at(l,v,at);
                if(c==null)continue;
                var target=shadowDestinations.computeIfAbsent(at,p->copy(c));
                Worker.insert(target,remainder);
                if(remainder.isEmpty())break;
            }
            if(!remainder.isEmpty())return false;
        }
        return true;
    }
    static boolean take(Container stock,Plan plan){
        var shadow=copy(stock);
        if(!withdraw(shadow,plan))return false;
        // Only accept a batch if the chest can take the output and recipe remainders.
        var room=copy(shadow);
        var result=plan.result();Worker.insert(room,result);if(!result.isEmpty())return false;
        for(var e:plan.extras()){Worker.insert(room,e);if(!e.isEmpty())return false;}
        for(int s:plan.slots)if(s>=0)stock.removeItem(s,1);
        stock.setChanged();return true;
    }
}
