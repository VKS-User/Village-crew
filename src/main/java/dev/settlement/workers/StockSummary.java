package dev.settlement.workers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.registries.ForgeRegistries;

/** The owned settlement's communal inventory, sampled only as the board requests it. */
final class StockSummary {
    private static final int MAX_ROWS=240, MAX_ID=192, MAX_CHESTS=1024;
    private static final long MAX_COUNT=1_000_000_000L;
    private record Request() {}
    record Row(Warehouse.Category category,ResourceLocation item,long count) {}
    record View(List<Row> rows,boolean truncated) {
        View { rows=List.copyOf(rows); }
    }

    private static final Map<ServerPlayer,Long> NEXT=new WeakHashMap<>();
    private static volatile View latest;
    private static long lastRequest=Long.MIN_VALUE;

    static View latest(){return latest;}
    static void request(){
        long now=System.nanoTime();
        if(lastRequest!=Long.MIN_VALUE&&now-lastRequest<1_000_000_000L)return;
        lastRequest=now;
        SettlementMod.WIRE.sendToServer(new Request());
    }
    static void clearClient(){latest=null;lastRequest=Long.MIN_VALUE;}

    static void register(SimpleChannel wire,int requestId,int responseId){
        wire.messageBuilder(Request.class,requestId,NetworkDirection.PLAY_TO_SERVER)
            .encoder((r,b)->{}).decoder(b->{if(b.isReadable())throw new IllegalArgumentException("Invalid stock summary request");return new Request();})
            .consumerMainThread((r,c)->{var ctx=c.get();var p=ctx.getSender();if(p!=null)respond(wire,p);ctx.setPacketHandled(true);}).add();
        wire.messageBuilder(View.class,responseId,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(StockSummary::encode).decoder(StockSummary::decode)
            .consumerMainThread((v,c)->{latest=v;c.get().setPacketHandled(true);}).add();
    }

    private static void respond(SimpleChannel wire,ServerPlayer player){
        if(player.isRemoved()||!player.isAlive())return;
        var level=player.getLevel();
        long now=level.getGameTime(), next=NEXT.getOrDefault(player,Long.MIN_VALUE);
        if(now<next&&next-now<=20)return;
        NEXT.put(player,now+20);
        var village=SettlementMod.ownedVillage(player,SettlementData.get(level));
        wire.send(PacketDistributor.PLAYER.with(()->player),village==null?new View(List.of(),false):collect(level,village));
    }

    static View collect(ServerLevel level,SettlementData.Village village){
        // Stocks.available is canonical for a double chest and excludes personal chests.
        Map<ResourceLocation,Row> rows=new HashMap<>();
        boolean truncated=false;
        int visited=0;
        for(var pos:Stocks.available(level,village)){
            if(++visited>MAX_CHESTS){truncated=true;break;}
            var other=SettlementData.otherChest(level,pos);
            // Reading a stock container via getItem can roll unopened loot tables. Read only saved stacks.
            for(var half:pos.equals(other)?List.of(pos):List.of(pos,other)){
                if(!level.hasChunkAt(half)||!(level.getBlockEntity(half) instanceof RandomizableContainerBlockEntity box))continue;
                var items=box.saveWithoutMetadata().getList("Items",Tag.TAG_COMPOUND);
                for(int i=0;i<Math.min(27,items.size());i++){
                    var stack=ItemStack.of(items.getCompound(i));
                    if(stack.isEmpty())continue;
                    var id=ForgeRegistries.ITEMS.getKey(stack.getItem());
                    if(id==null||id.toString().length()>MAX_ID){truncated=true;continue;}
                    var prev=rows.get(id);
                    long count=(long)stack.getCount()+(prev==null?0:prev.count());
                    if(count>MAX_COUNT){truncated=true;count=MAX_COUNT;}
                    rows.put(id,new Row(prev==null?Warehouse.category(stack):prev.category(),id,count));
                }
            }
        }
        var sorted=new ArrayList<>(rows.values());
        sorted.sort(Comparator.comparing(Row::category).thenComparing(row->row.item().toString()));
        if(sorted.size()>MAX_ROWS){truncated=true;sorted.subList(MAX_ROWS,sorted.size()).clear();}
        return new View(sorted,truncated);
    }

    static void encode(View view,FriendlyByteBuf b){
        if(view.rows().size()>MAX_ROWS)throw new IllegalArgumentException("Too many stock summary rows");
        b.writeBoolean(view.truncated());b.writeVarInt(view.rows().size());
        for(var row:view.rows()){
            b.writeByte(row.category().ordinal());b.writeUtf(row.item().toString(),MAX_ID);b.writeVarLong(row.count());
        }
    }

    static View decode(FriendlyByteBuf b){
        boolean truncated=b.readBoolean();int n=b.readVarInt();
        if(n<0||n>MAX_ROWS)throw new IllegalArgumentException("Invalid stock summary size");
        var categories=Warehouse.Category.values();var rows=new ArrayList<Row>(n);
        for(int i=0;i<n;i++){
            int category=b.readUnsignedByte();
            var id=ResourceLocation.tryParse(b.readUtf(MAX_ID));long count=b.readVarLong();
            if(category>=categories.length||id==null||count<1||count>MAX_COUNT)throw new IllegalArgumentException("Invalid stock summary row");
            rows.add(new Row(categories[category],id,count));
        }
        if(b.isReadable())throw new IllegalArgumentException("Invalid stock summary");
        return new View(rows,truncated);
    }
}
