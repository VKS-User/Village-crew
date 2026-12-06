package dev.settlement.workers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Read-only, dimension-local directory. No positions, UUIDs, or foreign raid data are sent. */
final class SettlementFactions {
    static final int MAX_ROWS=48, MAX_NAME=48;
    enum Threat { NO_SETTLEMENT, DISABLED, CALM, WARNING, RAID, BETWEEN_WAVES }
    record Entry(String name,String owner,boolean online) {}
    record View(List<Entry> settlements,boolean truncated,Threat threat,int enemies) {
        View { settlements=List.copyOf(settlements); }
    }
    private record Request() {}
    private record Candidate(UUID id,SettlementData.Village village) {}
    private static volatile View latest;
    private static long lastRequest=Long.MIN_VALUE;
    private static final Map<ServerPlayer,Long> NEXT=new WeakHashMap<>();

    static View latest(){return latest;}
    static void request(){
        long now=System.nanoTime();
        if(lastRequest!=Long.MIN_VALUE&&now-lastRequest<1_100_000_000L)return;
        lastRequest=now;latest=null;SettlementMod.WIRE.sendToServer(new Request());
    }
    static void clearClient(){latest=null;lastRequest=Long.MIN_VALUE;}

    static void register(SimpleChannel wire,int requestId,int responseId){
        wire.messageBuilder(Request.class,requestId,NetworkDirection.PLAY_TO_SERVER)
            .encoder((r,b)->{}).decoder(b->{if(b.isReadable())throw new IllegalArgumentException("Invalid directory request");return new Request();})
            .consumerMainThread((r,c)->{var ctx=c.get();var p=ctx.getSender();if(p!=null)respond(wire,p);ctx.setPacketHandled(true);}).add();
        wire.messageBuilder(View.class,responseId,NetworkDirection.PLAY_TO_CLIENT)
            .encoder(SettlementFactions::encode).decoder(SettlementFactions::decode)
            .consumerMainThread((v,c)->{latest=v;c.get().setPacketHandled(true);}).add();
    }

    private static void respond(SimpleChannel wire,ServerPlayer player){
        if(player.isRemoved()||!player.isAlive())return;
        var level=player.getLevel();
        long now=level.getGameTime(), next=NEXT.getOrDefault(player,Long.MIN_VALUE);
        if(now<next&&next-now<=20)return;
        NEXT.put(player,now+20);
        wire.send(PacketDistributor.PLAYER.with(()->player),collect(player));
    }

    private static View collect(ServerPlayer player){
        var level=player.getLevel();
        var data=SettlementData.get(level);
        var owner=player.getUUID();
        var server=level.getServer();
        return collect(data,owner,level.getDifficulty(),id->{
            var online=server.getPlayerList().getPlayer(id);
            if(online!=null)return new Owner(clean(online.getGameProfile().getName()),true);
            String ownerName=server.getProfileCache()==null?"":server.getProfileCache().get(id).map(p->clean(p.getName())).orElse("");
            return new Owner(ownerName,false);
        });
    }

    record Owner(String name,boolean online) {}
    static View collect(SettlementData data,UUID owner,Difficulty difficulty,java.util.function.Function<UUID,Owner> profile){
        var candidates=new ArrayList<Candidate>(MAX_ROWS);
        boolean truncated=false;
        // Limit profile lookups and allocations even with very large historical saves.
        for(var e:data.villages.entrySet()){
            if(e.getKey().equals(owner))continue;
            if(candidates.size()>=MAX_ROWS){truncated=true;break;}
            candidates.add(new Candidate(e.getKey(),e.getValue()));
        }
        var entries=new ArrayList<Entry>(candidates.size());
        for(var c:candidates){
            var info=profile.apply(c.id());
            entries.add(new Entry(clean(c.village().name),clean(info.name()),info.online()));
        }
        entries.sort(Comparator.comparing(Entry::name,String.CASE_INSENSITIVE_ORDER).thenComparing(Entry::owner,String.CASE_INSENSITIVE_ORDER));
        var own=data.get(owner);
        Threat threat;
        if(own==null)threat=Threat.NO_SETTLEMENT;
        else if(!own.raid.enabled||difficulty==Difficulty.PEACEFUL)threat=Threat.DISABLED;
        else threat=switch(own.raid.phase){
            case SettlementRaids.WARNING -> Threat.WARNING;
            case SettlementRaids.WAVE -> Threat.RAID;
            case SettlementRaids.BREAK -> Threat.BETWEEN_WAVES;
            default -> Threat.CALM;
        };
        return new View(entries,truncated,threat,threat==Threat.RAID?Math.min(14,own.raid.members.size()):0);
    }

    static String clean(String input){
        if(input==null)return "";
        StringBuilder out=new StringBuilder(MAX_NAME);
        for(int i=0;i<input.length();){
            int cp=input.codePointAt(i);i+=Character.charCount(cp);
            if(cp=='§'||Character.isISOControl(cp)||Character.getType(cp)==Character.FORMAT||
                Character.getType(cp)==Character.SURROGATE||Character.getType(cp)==Character.LINE_SEPARATOR||Character.getType(cp)==Character.PARAGRAPH_SEPARATOR)continue;
            if(out.length()+Character.charCount(cp)>MAX_NAME)break;
            out.appendCodePoint(cp);
        }
        return out.toString().strip();
    }

    static void encode(View v,FriendlyByteBuf b){
        if(v.settlements().size()>MAX_ROWS)throw new IllegalArgumentException("Too many settlements");
        b.writeEnum(v.threat());b.writeByte(v.enemies());b.writeBoolean(v.truncated());b.writeVarInt(v.settlements().size());
        for(var row:v.settlements()){
            b.writeUtf(clean(row.name()),MAX_NAME);b.writeUtf(clean(row.owner()),MAX_NAME);b.writeBoolean(row.online());
        }
    }

    static View decode(FriendlyByteBuf b){
        Threat t=b.readEnum(Threat.class);int enemies=b.readUnsignedByte();boolean truncated=b.readBoolean();int n=b.readVarInt();
        if(n<0||n>MAX_ROWS||enemies>14)throw new IllegalArgumentException("Invalid faction directory");
        var rows=new ArrayList<Entry>(n);
        for(int i=0;i<n;i++)rows.add(new Entry(clean(b.readUtf(MAX_NAME)),clean(b.readUtf(MAX_NAME)),b.readBoolean()));
        if(b.isReadable())throw new IllegalArgumentException("Invalid directory response");
        return new View(rows,truncated,t,enemies);
    }
}
