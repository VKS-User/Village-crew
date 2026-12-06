package dev.settlement.workers;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Owner-only resident inspection and individual draft orders. */
final class ResidentCards {
    private static final int CARGO_SLOTS=18;
    record Order(int action,List<Integer> numbers){}
    record View(int number,List<ItemStack> cargo,List<Component> effects){}
    static volatile View current;
    static void register(SimpleChannel wire){
        wire.messageBuilder(Order.class,29,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.action());b.writeVarInt(o.numbers().size());for(int n:o.numbers())b.writeVarInt(n);})
            .decoder(b->{int action=b.readUnsignedByte(),n=b.readVarInt();if(n<1||n>16)throw new IllegalArgumentException("Invalid resident selection");
                var ids=new ArrayList<Integer>();while(n-->0)ids.add(b.readVarInt());return new Order(action,List.copyOf(ids));})
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)handle(p,o);c.get().setPacketHandled(true);}).add();
        wire.messageBuilder(View.class,30,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{b.writeVarInt(o.number());for(var i:o.cargo())b.writeItem(i);b.writeVarInt(o.effects().size());for(var e:o.effects())b.writeComponent(e);})
            .decoder(b->{int number=b.readVarInt();var items=new ArrayList<ItemStack>();for(int i=0;i<CARGO_SLOTS;i++)items.add(b.readItem());
                int n=b.readVarInt();if(n<0||n>64)throw new IllegalArgumentException("Invalid effect count");
                var effects=new ArrayList<Component>();while(n-->0)effects.add(b.readComponent());return new View(number,List.copyOf(items),List.copyOf(effects));})
            .consumerMainThread((o,c)->{current=o;c.get().setPacketHandled(true);}).add();
    }
    static void handle(ServerPlayer p,Order o){
        var level=p.getLevel();var d=SettlementData.get(level);var v=SettlementMod.ownedVillage(p,d);if(v==null||o.action()>2)return;
        var residents=new ArrayList<Worker>();
        for(int number:new LinkedHashSet<>(o.numbers())){
            var id=SettlementMod.residentId(v,number);
            if(id==null||!(level.getEntity(id) instanceof Worker w)||!w.isAlive()||!p.getUUID().equals(w.getOwner())||!SettlementMod.near(p,w.blockPosition()))return;
            residents.add(w);
        }
        if(o.action()==0){
            if(residents.size()!=1)return;
            var w=residents.get(0);
            var effects=w.getActiveEffects().stream().limit(64).<Component>map(e->Component.translatable(e.getDescriptionId())).toList();
            SettlementMod.WIRE.send(PacketDistributor.PLAYER.with(()->p),new View(o.numbers().get(0),w.residentCargoSnapshot(),effects));
        }else{
            for(var w:residents)w.setDrafted(o.action()==1);
            SettlementMod.workView(p,v);
        }
    }
}
