package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.block.*;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.registries.*;

@Mod(SettlementMod.ID)
public final class SettlementMod {
    public static final String ID = "settlementworkers";
    static final DeferredRegister<EntityType<?>> TYPES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ID);
    static final DeferredRegister<net.minecraft.world.item.Item> ITEMS=DeferredRegister.create(ForgeRegistries.ITEMS,ID);
    static final RegistryObject<net.minecraft.world.item.Item> DEBUG_WAND=ITEMS.register("debug_wand",SettlementDebug::new);
    static final RegistryObject<EntityType<Worker>> WORKER = TYPES.register("worker",
        () -> EntityType.Builder.of(Worker::new, MobCategory.MISC).sized(.6f, 1.95f).clientTrackingRange(8).build(ID+":worker"));
    static final RegistryObject<EntityType<SettlementRaider>> RAIDER=TYPES.register("settlement_raider",
        ()->EntityType.Builder.of(SettlementRaider::new,MobCategory.MONSTER).sized(.6f,1.95f).clientTrackingRange(8).build(ID+":settlement_raider"));
    static final RegistryObject<EntityType<RescueGuard>> GUARD=TYPES.register("rescue_guard",
        ()->EntityType.Builder.of(RescueGuard::new,MobCategory.MONSTER).sized(.6f,1.95f).clientTrackingRange(8).build(ID+":rescue_guard"));
    static final SimpleChannel WIRE = NetworkRegistry.newSimpleChannel(new ResourceLocation(ID,"orders"), () -> "18", "18"::equals, "18"::equals);
    static final int BELL=0, STOCK=1, FOREST=2, ADD=3, STATUS=4;

    public SettlementMod() {
        IEventBus bus=FMLJavaModLoadingContext.get().getModEventBus();
        TYPES.register(bus);ITEMS.register(bus);
        net.minecraftforge.fml.ModLoadingContext.get().registerConfig(net.minecraftforge.fml.config.ModConfig.Type.SERVER,SettlementOptions.SPEC);
        bus.addListener((EntityAttributeCreationEvent e)->{
            e.put(WORKER.get(),Worker.createAttributes().build());
            e.put(RAIDER.get(),SettlementRaider.attributes().build());
            e.put(GUARD.get(),net.minecraft.world.entity.monster.Pillager.createAttributes().build());
        });
        MinecraftForge.EVENT_BUS.register(SettlementRaids.class);
        WIRE.messageBuilder(Order.class,0,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.op);b.writeBlockPos(o.a);b.writeBlockPos(o.b);})
            .decoder(b->new Order(b.readUnsignedByte(),b.readBlockPos(),b.readBlockPos()))
            .consumerMainThread((o,c)->{var p=c.get().getSender(); if(p!=null) handle(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(Notice.class,1,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{b.writeBoolean(o.summary);b.writeComponent(o.text);}).decoder(b->{boolean summary=b.readBoolean();return new Notice(b.readComponent(),summary);})
            .consumerMainThread((o,c)->{if(o.summary)ClientMessage.summary=o.text;else ClientMessage.text=o.text;c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(Layout.class,2,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{put(b,o.bell);put(b,o.stock);put(b,o.low);put(b,o.high);b.writeByte(o.chunks());})
            .decoder(b->new Layout(read(b),read(b),read(b),read(b),b.readUnsignedByte()))
            .consumerMainThread((o,c)->{ClientMessage.layout=o;c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(BuildOrder.class,3,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.action);b.writeBlockPos(o.at);b.writeVarInt(o.kind);b.writeByte(o.rotation);})
            .decoder(b->new BuildOrder(b.readUnsignedByte(),b.readBlockPos(),b.readVarInt(),b.readUnsignedByte()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)buildOrder(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(BuildView.class,4,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{
                b.writeVarInt(o.projects.size());
                for(var v:o.projects){
                    b.writeVarInt(v.id());b.writeVarInt(v.style());b.writeVarInt(v.total());b.writeBlockPos(v.anchor());b.writeByte(v.reason());b.writeBoolean(v.active());
                    b.writeVarInt(v.footprint().size());for(var pos:v.footprint())b.writeBlockPos(pos);
                    b.writeVarInt(v.cells().size());
                    for(var t:v.cells()){b.writeBlockPos(t.at());b.writeVarInt(t.type());b.writeByte(t.flag());}
                    b.writeVarInt(v.shortages().size());
                    for(var t:v.shortages()){b.writeVarInt(t.type());b.writeVarInt(t.count());}
                }
            }).decoder(b->{
                var views=new java.util.ArrayList<Blueprints.View>();int n=b.readVarInt();if(n<0||n>Blueprints.CAP)throw new IllegalArgumentException("plans");
                for(int i=0;i<n;i++){
                    int id=b.readVarInt(),style=b.readVarInt(),total=b.readVarInt();var at=b.readBlockPos();int reason=b.readUnsignedByte();boolean active=b.readBoolean();
                    int points=b.readVarInt();if(points<0||points>Blueprints.CELLS)throw new IllegalArgumentException("footprint");
                    var footprint=new java.util.ArrayList<BlockPos>();for(int j=0;j<points;j++)footprint.add(b.readBlockPos());
                    var cells=new java.util.ArrayList<Blueprints.Cell>();int k=b.readVarInt();if(k<0||k>Blueprints.CELLS)throw new IllegalArgumentException("cells");
                    for(int j=0;j<k;j++)cells.add(new Blueprints.Cell(b.readBlockPos(),b.readVarInt(),b.readUnsignedByte()));
                    var missing=new java.util.ArrayList<Blueprints.Deficit>();k=b.readVarInt();if(k<0||k>Blueprints.CELLS)throw new IllegalArgumentException("supply");
                    for(int j=0;j<k;j++)missing.add(new Blueprints.Deficit(b.readVarInt(),b.readVarInt()));
                    views.add(new Blueprints.View(id,style,total,at,java.util.List.copyOf(cells),java.util.List.copyOf(missing),reason,active,java.util.List.copyOf(footprint)));
                }
                return new BuildView(java.util.List.copyOf(views));
            }).consumerMainThread((o,c)->{ClientMessage.projects=o.projects;c.get().setPacketHandled(true);}).add();

        WIRE.messageBuilder(CraftOrder.class,5,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.op);b.writeBlockPos(o.at);b.writeVarInt(o.key);b.writeVarInt(o.count);})
            .decoder(b->new CraftOrder(b.readUnsignedByte(),b.readBlockPos(),b.readVarInt(),b.readVarInt()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)craftOrder(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(CraftView.class,6,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{put(b,o.table);b.writeVarInt(o.orders.size());for(var q:o.orders){
                b.writeVarInt(q.id());b.writeVarInt(net.minecraft.core.Registry.ITEM.getId(q.item()));b.writeVarInt(q.left());b.writeByte(q.status());put(b,q.station());}})
            .decoder(b->{var table=read(b);int n=b.readVarInt();if(n<0||n>Crafting.CAP)throw new IllegalArgumentException("craft orders");
                var list=new java.util.ArrayList<Crafting.View>();
                for(int i=0;i<n;i++)list.add(new Crafting.View(b.readVarInt(),net.minecraft.core.Registry.ITEM.byId(b.readVarInt()),b.readVarInt(),b.readUnsignedByte(),read(b)));
                return new CraftView(table,java.util.List.copyOf(list));
            }).consumerMainThread((o,c)->{ClientMessage.craft=o;c.get().setPacketHandled(true);}).add();

        WIRE.messageBuilder(StockOrder.class,7,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeBoolean(o.remove);b.writeVarInt(o.positions.size());for(var p:o.positions)b.writeBlockPos(p);})
            .decoder(b->{boolean remove=b.readBoolean();int n=b.readVarInt();if(n<1||n>Stocks.CAP*2)throw new IllegalArgumentException("stocks");
                var ps=new java.util.ArrayList<BlockPos>();for(int i=0;i<n;i++)ps.add(b.readBlockPos());return new StockOrder(remove,ps);})
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)stockOrder(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(ColonyView.class,8,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{b.writeVarInt(o.stocks.size());for(var p:o.stocks)b.writeBlockPos(p);
                b.writeVarInt(o.people.size());o.people.forEach((id,status)->{b.writeVarInt(id);b.writeUtf(status,48);});})
            .decoder(b->{int n=b.readVarInt();if(n<0||n>Stocks.CAP*2)throw new IllegalArgumentException("stocks");
                var ps=new java.util.ArrayList<BlockPos>();for(int i=0;i<n;i++)ps.add(b.readBlockPos());
                n=b.readVarInt();if(n<0||n>16)throw new IllegalArgumentException("workers");
                var people=new java.util.LinkedHashMap<Integer,String>();for(int i=0;i<n;i++)people.put(b.readVarInt(),b.readUtf(48));return new ColonyView(ps,people);})
            .consumerMainThread((o,c)->{ClientMessage.colony=o;c.get().setPacketHandled(true);}).add();

        WIRE.messageBuilder(WorkOrder.class,9,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.action());b.writeByte(o.kind());b.writeByte(o.value());b.writeBlockPos(o.a());b.writeBlockPos(o.b());})
            .decoder(b->new WorkOrder(b.readUnsignedByte(),b.readUnsignedByte(),b.readUnsignedByte(),b.readBlockPos(),b.readBlockPos()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)workOrder(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(WorkView.class,10,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{for(int i:o.levels())b.writeByte(i);var f=o.field();b.writeBoolean(f!=null);
                if(f!=null){b.writeBlockPos(f.low());b.writeBlockPos(f.high());b.writeByte(f.crop().ordinal());}
                var m=o.mine();b.writeBoolean(m!=null);if(m!=null){b.writeBlockPos(m.low());b.writeBlockPos(m.high());}
                b.writeBoolean(o.routine());b.writeVarInt(o.residents().size());
                for(var row:o.residents()){b.writeVarInt(row.number());for(int rank:row.levels())b.writeByte(rank);for(int level:row.skills())b.writeByte(level);b.writeByte(row.role()+1);put(b,row.personal());b.writeBytes(row.schedule());b.writeByte(row.satiety()+1);b.writeByte(row.combat());b.writeVarInt(row.entity()+1);for(String v:row.choices())b.writeUtf(v,255);}
                var pen=o.paddock();b.writeBoolean(pen!=null);if(pen!=null){b.writeBlockPos(pen.low());b.writeBlockPos(pen.high());for(var k:Husbandry.Species.values())b.writeByte(pen.keep(k));}
                b.writeByte(o.mineDepth());b.writeBoolean(o.debug());b.writeBoolean(o.wartime());for(byte slot:o.schedule())b.writeByte(slot);b.writeByte(o.minePattern());})
            .decoder(b->{int[] levels=new int[WorkPriorities.KINDS.length];for(int i=0;i<levels.length;i++)levels[i]=b.readUnsignedByte();
                Fields.Plot f=null;if(b.readBoolean()){
                    var a=b.readBlockPos();var z=b.readBlockPos();int k=b.readUnsignedByte();
                    if(k>=Fields.CROPS.length)throw new IllegalArgumentException("crop");
                    f=Fields.of(a,z,Fields.CROPS[k]);
                }
                var m=b.readBoolean()?MineJob.Area.of(b.readBlockPos(),b.readBlockPos()):null;
                boolean routine=b.readBoolean();int count=b.readVarInt();
                if(count<0||count>16)throw new IllegalArgumentException("priority rows");
                var rows=new java.util.ArrayList<PriorityRow>();
                for(int i=0;i<count;i++){int number=b.readVarInt();int[] ranks=new int[WorkPriorities.KINDS.length];
                    for(int j=0;j<ranks.length;j++)ranks[j]=b.readUnsignedByte();
                    var skills=new int[ranks.length]; for(int j=0;j<skills.length;j++)skills[j]=b.readUnsignedByte();
                    int role=b.readUnsignedByte()-1;var personal=read(b);byte[] per=new byte[24];b.readBytes(per);
                    int satiety=b.readUnsignedByte()-1,combat=b.readUnsignedByte(),entity=b.readVarInt()-1;String[] choices=new String[7];
                    for(int j=0;j<choices.length;j++)choices[j]=b.readUtf(255);
                    rows.add(new PriorityRow(number,ranks,skills,role,personal,per,satiety,combat,entity,choices));}
                Husbandry.Paddock pen=null;
                if(b.readBoolean()){
                    pen=Husbandry.Paddock.of(b.readBlockPos(),b.readBlockPos());
                    for(var k:Husbandry.Species.values()){int limit=b.readUnsignedByte();if(pen!=null)pen=pen.withKeep(k,limit);}
                }
                int depth=b.readUnsignedByte();boolean debug=b.readBoolean(),war=b.readBoolean();byte[] schedule=new byte[24];b.readBytes(schedule);
                return new WorkView(levels,f,m,routine,java.util.List.copyOf(rows),pen,depth,debug,war,schedule,b.readUnsignedByte());
            }).consumerMainThread((o,c)->{ClientMessage.work=o;c.get().setPacketHandled(true);}).add();

        WIRE.messageBuilder(BuildLine.class,11,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeBlockPos(o.a());b.writeBlockPos(o.b());b.writeVarInt(o.kind());})
            .decoder(b->new BuildLine(b.readBlockPos(),b.readBlockPos(),b.readVarInt()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)buildLine(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(DemolitionOrder.class,12,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.op());b.writeBlockPos(o.a());b.writeBlockPos(o.b());})
            .decoder(b->new DemolitionOrder(b.readUnsignedByte(),b.readBlockPos(),b.readBlockPos()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)demolition(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(Demolition.View.class,13,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{b.writeBoolean(o.active());b.writeVarInt(o.cells().size());for(var p:o.cells())b.writeBlockPos(p);})
            .decoder(b->{boolean active=b.readBoolean();int n=b.readVarInt();if(n<0||n>Demolition.CAP)throw new IllegalArgumentException("demolition cells");
                var cells=new java.util.ArrayList<BlockPos>();for(int i=0;i<n;i++)cells.add(b.readBlockPos());
                return new Demolition.View(active,java.util.List.copyOf(cells));})
            .consumerMainThread((o,c)->{ClientMessage.demolition=o;c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(WarehouseOrder.class,14,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.op());b.writeVarInt(o.id());b.writeVarInt(o.key());b.writeByte(o.value());b.writeBlockPos(o.a());b.writeBlockPos(o.b());})
            .decoder(b->new WarehouseOrder(b.readUnsignedByte(),b.readVarInt(),b.readVarInt(),b.readUnsignedByte(),b.readBlockPos(),b.readBlockPos()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)warehouses(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(WarehouseView.class,15,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{b.writeVarInt(o.zones().size());for(var z:o.zones())b.writeNbt(z.save());})
            .decoder(b->{int n=b.readVarInt();if(n<0||n>Warehouse.CAP)throw new IllegalArgumentException("warehouses");
                var list=new java.util.ArrayList<Warehouse.Zone>();for(int i=0;i<n;i++){var nbt=b.readNbt();var z=nbt==null?null:Warehouse.Zone.load(nbt);if(z==null)throw new IllegalArgumentException("warehouse");list.add(z);}
                return new WarehouseView(java.util.List.copyOf(list));})
            .consumerMainThread((o,c)->{ClientMessage.warehouses=o.zones();c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(ChestOpen.class,16,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->b.writeBlockPos(o.at()))
            .decoder(b->new ChestOpen(b.readBlockPos()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)openChest(p,o.at());c.get().setPacketHandled(true);}).add();

        WIRE.messageBuilder(BuildEraseLine.class,17,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeBlockPos(o.a());b.writeBlockPos(o.b());})
            .decoder(b->new BuildEraseLine(b.readBlockPos(),b.readBlockPos()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)buildEraseLine(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(ZoneSettings.class,18,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.op());b.writeVarInt(o.value());})
            .decoder(b->new ZoneSettings(b.readUnsignedByte(),b.readVarInt()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)zoneSettings(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(DefenseOrder.class,19,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.op());b.writeVarInt(o.value());b.writeBlockPos(o.at());b.writeVarInt(o.entities().size());for(int id:o.entities())b.writeVarInt(id);})
            .decoder(b->{int op=b.readUnsignedByte(),value=b.readVarInt();var at=b.readBlockPos();int count=b.readVarInt();
                if(count<1||count>16)throw new IllegalArgumentException("squad size");
                var ids=new java.util.ArrayList<Integer>();for(int i=0;i<count;i++)ids.add(b.readVarInt());
                return new DefenseOrder(op,value,at,java.util.List.copyOf(ids));})
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)defenseOrder(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(SettlementRaids.View.class,20,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{b.writeBoolean(o.enabled());b.writeByte(o.phase());b.writeByte(o.wave());b.writeByte(o.max());b.writeVarInt(o.seconds());b.writeByte(o.enemies());})
            .decoder(b->new SettlementRaids.View(b.readBoolean(),b.readUnsignedByte(),b.readUnsignedByte(),b.readUnsignedByte(),b.readVarInt(),b.readUnsignedByte()))
            .consumerMainThread((o,c)->{ClientMessage.raid=o;c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(SettlementDebug.Menu.class,21,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->b.writeBoolean(o.bell())).decoder(b->new SettlementDebug.Menu(b.readBoolean()))
            .consumerMainThread((o,c)->{ClientMessage.debugMenu=o;c.get().setPacketHandled(true);}).add();
        SettlementFactions.register(WIRE,22,23);
        StockSummary.register(WIRE,25,26);
        WIRE.messageBuilder(AreaOrder.class,27,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeByte(o.action());b.writeVarInt(o.id());b.writeByte(o.kind());b.writeBlockPos(o.a());b.writeBlockPos(o.b());b.writeVarInt(o.option());b.writeVarLong(o.settings());})
            .decoder(b->new AreaOrder(b.readUnsignedByte(),b.readVarInt(),b.readUnsignedByte(),b.readBlockPos(),b.readBlockPos(),b.readVarInt(),b.readVarLong()))
            .consumerMainThread((o,c)->{var p=c.get().getSender();if(p!=null)areaOrder(p,o);c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(AreaView.class,28,NetworkDirection.PLAY_TO_CLIENT)
            .encoder((o,b)->{b.writeVarInt(o.zones().size());for(var z:o.zones()){
                b.writeVarInt(z.id());b.writeEnum(z.kind());b.writeBlockPos(z.low());b.writeBlockPos(z.high());
                b.writeBlockPos(z.origin());b.writeVarInt(z.option());b.writeVarLong(z.settings());b.writeVarInt(z.threshold());
            }})
            .decoder(b->{int count=b.readVarInt();if(count<0||count>WorkZones.CAP)throw new IllegalArgumentException("Invalid area count");
                var list=new java.util.ArrayList<WorkZones.Area>();for(int i=0;i<count;i++){
                    int id=b.readVarInt();var k=b.readEnum(WorkZones.Kind.class);var a=b.readBlockPos();var z=b.readBlockPos();var origin=b.readBlockPos();
                    int opt=b.readVarInt();long config=b.readVarLong();int threshold=b.readVarInt();
                    var area=WorkZones.shape(id,k,a,z,opt,config);
                    if(area==null||threshold<0||threshold>WorkZones.MAX_THRESHOLD||(threshold>0&&!WorkZones.supportsThreshold(k))||!area.containsXZ(origin)||origin.getY()!=a.getY())throw new IllegalArgumentException("Invalid area");
                    list.add(new WorkZones.Area(id,k,a,z,origin,opt,config,threshold));
                }
                return new AreaView(java.util.List.copyOf(list));
            }).consumerMainThread((o,c)->{ClientMessage.areas=o.zones();c.get().setPacketHandled(true);}).add();
        WIRE.messageBuilder(ChoiceOrder.class,24,NetworkDirection.PLAY_TO_SERVER)
            .encoder((o,b)->{b.writeVarInt(o.number());b.writeByte(o.field());b.writeUtf(o.id(),255);})
            .decoder(b->new ChoiceOrder(b.readVarInt(),b.readUnsignedByte(),b.readUtf(255)))
            .consumerMainThread((o,c)->{var player=c.get().getSender();if(player!=null)choiceOrder(player,o);c.get().setPacketHandled(true);}).add();
        ResidentCards.register(WIRE);
    }
    record AreaOrder(int action,int id,int kind,BlockPos a,BlockPos b,int option,long settings){}
    record AreaView(java.util.List<WorkZones.Area> zones){}
    static void sendAreas(ServerPlayer p,SettlementData.Village v){
        WIRE.send(PacketDistributor.PLAYER.with(()->p),new AreaView(v==null?java.util.List.of():v.workZones.all()));
    }
    static void areaOrder(ServerPlayer p,AreaOrder o){
        var l=p.getLevel();var d=SettlementData.get(l);var v=ownedVillage(p,d);if(v==null)return;
        if(o.action()==0){
            if(o.kind()>=WorkZones.Kind.values().length||!validWorkPos(p,v,o.a())||!validWorkPos(p,v,o.b()))return;
            var kind=WorkZones.Kind.values()[o.kind()];var from=o.a();var to=onPlane(from,o.b());
            if(!l.hasChunkAt(to)||!l.getWorldBorder().isWithinBounds(to))return;
            int option=switch(kind){case FIELD,TREE_FARM,MINE->o.option();default->0;};
            long settings=kind==WorkZones.Kind.MINE?o.settings():0;
            var preview=WorkZones.shape(1,kind,from,to,option,settings);
            if(preview==null||kind==WorkZones.Kind.MINE&&!mineFits(l,preview.mine().area(),option,preview.mine().mode(),from)
                ||kind==WorkZones.Kind.FIELD&&(!Fields.fieldGround(l,from)||!Fields.fieldGround(l,to))
                ||conflicts(d,v,preview)||v.workZones.add(kind,from,to,option,settings)==null){say(p,"sw48_zone_invalid");return;}
            say(p,"sw48_zone_marked");
        }else{
            var old=v.workZones.get(o.id());if(old==null||!validWorkPos(p,v,old.low())||!validWorkPos(p,v,old.high()))return;
            if(o.action()==1){v.workZones.remove(old.id());say(p,"sw48_zone_removed");}
            else if(o.action()==2){
                int option=old.option();long settings=old.settings();
                switch(old.kind()){
                    case TREE_FARM,FIELD,FORAGE -> option=o.option();
                    case MINE -> {option=o.option();if(!mineFits(l,old.mine().area(),option,old.mine().mode(),old.origin()))return;}
                    case PADDOCK -> {
                        if(o.kind()>=Husbandry.Species.values().length||o.option()<0||o.option()>24)return;
                        int bits=5*o.kind();settings=(settings&~(31L<<bits))|((long)o.option()<<bits);
                    }
                    default -> {return;}
                }
                if(!v.workZones.configure(old.id(),option,settings)){say(p,"sw48_zone_edit_denied");return;}
            } else if(o.action()==3){
                if(!v.workZones.setThreshold(old.id(),o.option()))return;
            } else return;
        }
        d.setDirty();sendAreas(p,v);
    }
    private static boolean conflicts(SettlementData d,SettlementData.Village v,WorkZones.Area z){
        for(var other:d.villages.values()){
            if(other!=v&&other.workZones.all().stream().anyMatch(a->WorkZones.exclusive(a.kind(),z.kind())&&a.overlaps(z)))return true;
            if((z.kind()==WorkZones.Kind.WILD_FOREST||z.kind()==WorkZones.Kind.TREE_FARM)&&other.low!=null&&cross(z,other.low,other.high))return true;
            if(z.kind()==WorkZones.Kind.FIELD&&other.field!=null&&cross(z,other.field.low(),other.field.high()))return true;
            if(z.kind()==WorkZones.Kind.PADDOCK&&other.paddock!=null&&cross(z,other.paddock.low(),other.paddock.high()))return true;
            if(z.kind()==WorkZones.Kind.MINE&&other.mine!=null&&cross(z,other.mine.low(),other.mine.high()))return true;
        }
        return false;
    }
    private static boolean cross(WorkZones.Area z,BlockPos a,BlockPos b){
        return z.low().getX()<=b.getX()&&a.getX()<=z.high().getX()&&z.low().getZ()<=b.getZ()&&a.getZ()<=z.high().getZ();
    }
    record ChoiceOrder(int number,int field,String id){}
    static void choiceOrder(ServerPlayer p,ChoiceOrder o){
        var l=p.getLevel();var d=SettlementData.get(l);var v=ownedVillage(p,d);
        if(v==null||!near(p,v.bell))return;
        if(o.field()==8){v.name=SettlementFactions.clean(o.id());d.setDirty();return;}
        var key=residentId(v,o.number());
        if(key==null||!(l.getEntity(key) instanceof Worker w)||!p.getUUID().equals(w.getOwner()))return;
        if(o.field()==7){if(!w.inMilitary(v)||!o.id().equals("0")&&!o.id().equals("1"))return;w.combatRoleOrder(Integer.parseInt(o.id()));}
        else if(o.field()==9){
            try{
                var from=residentId(v,Integer.parseInt(o.id()));
                if(from==null||!(l.getEntity(from) instanceof Worker source)||!p.getUUID().equals(source.getOwner()))return;
                for(int i=0;i<7;i++)ResidentChoices.set(w,i,ResidentChoices.value(source,i));
            }catch(NumberFormatException ex){return;}
        }
        else if(o.field()>=7||!ResidentChoices.set(w,o.field(),o.id()))return;
        workView(p,v);
    }
    static java.util.UUID residentId(SettlementData.Village v,int number){
        return v.workerNumbers.entrySet().stream().filter(e->e.getValue()==number).map(java.util.Map.Entry::getKey).findFirst().orElse(null);
    }
    record DefenseOrder(int op,int value,BlockPos at,java.util.List<Integer> entities){}
    static void defenseOrder(ServerPlayer p,DefenseOrder o){
        var l=p.getLevel();var d=SettlementData.get(l);var v=ownedVillage(p,d);
        if(v==null){say(p,"war_only");return;}
        var crew=new java.util.ArrayList<Worker>();
        for(int id:new java.util.LinkedHashSet<>(o.entities())){
            if(!(l.getEntity(id) instanceof Worker w)||!w.isAlive()||!p.getUUID().equals(w.getOwner())
                ||!v.workerNumbers.containsKey(w.getUUID())||!near(p,w.blockPosition()))return;
            if(w.inMilitary(v))crew.add(w);
        }
        if(crew.isEmpty())return;
        if(o.op()==0&&crew.size()==1&&o.value()>=0&&o.value()<=1){
            crew.get(0).combatRoleOrder(o.value());say(p,o.value()==1?"war_ranged_set":"war_melee_set");return;
        }
        if(o.op()==2){
            for(var w:crew)w.combatAttack(null);
            say(p,"war_attack_free");return;
        }
        if(o.op()==3){
            var e=l.getEntity(o.value());
            if(!(e instanceof net.minecraft.world.entity.Mob enemy)||!Defense.validTarget(l,v,enemy)||!near(p,enemy.blockPosition())
                ||crew.stream().anyMatch(w->w.distanceToSqr(enemy)>2500)){say(p,"war_target_invalid");return;}
            for(var w:crew)w.combatAttack(enemy);
            say(p,"war_attack_marked",enemy.getDisplayName());return;
        }
        if(o.op()==4){for(var w:crew)w.combatFollow(p);say(p,"war_follow_set");return;}
        if(o.op()==5){int n=0;for(var w:crew)if(w.combatReturn())n++;say(p,n>0?"war_return_set":"war_no_previous");return;}
        if(o.op()==6){
            var post=o.value()==1&&v.stock!=null?v.stock:v.bell;
            var places=Defense.formation(l,v,crew,post,0);
            if(places.size()!=crew.size()){say(p,"war_move_invalid");return;}
            for(int i=0;i<crew.size();i++)crew.get(i).combatMove(places.get(i),false);
            say(p,"war_guard_set");return;
        }
        if(o.op()!=1||o.value()<0||o.value()>6||(o.value()&3)>2||!validWorkPos(p,v,o.at()))return;
        crew.sort(java.util.Comparator.comparingInt(w->v.workerNumbers.getOrDefault(w.getUUID(),0)));
        var places=Defense.formation(l,v,crew,o.at().above(),o.value()&3);
        if(places.size()!=crew.size()){say(p,"war_move_invalid");return;}
        for(int i=0;i<crew.size();i++)crew.get(i).combatMove(places.get(i),(o.value()&4)!=0);
        say(p,"war_move",crew.size());
    }
    record BuildEraseLine(BlockPos a,BlockPos b){}
    record ZoneSettings(int op,int value){}
    static boolean debugEnabled(ServerLevel l,java.util.UUID owner){
        if(owner==null)return false;
        var v=SettlementData.get(l).get(owner);var p=l.getPlayerByUUID(owner);
        return v!=null&&v.testMode&&p!=null&&p.isAlive()&&p.isCreative();
    }
    static BlockPos onPlane(BlockPos a,BlockPos b){return new BlockPos(b.getX(),a.getY(),b.getZ());}
    static boolean inFootprint(BlockPos p,BlockPos a,BlockPos b){
        return p.getX()>=a.getX()&&p.getX()<=b.getX()&&p.getZ()>=a.getZ()&&p.getZ()<=b.getZ();
    }
    static void zoneSettings(ServerPlayer p,ZoneSettings o){
        if(o.op()>=20){SettlementDebug.action(p,o.op(),o.value());return;}
        var l=p.getLevel();var d=SettlementData.get(l);var v=ownedVillage(p,d);if(v==null)return;
        if(o.op()==0){
            if(!p.isCreative()){say(p,"creative");return;}
            v.testMode=!v.testMode;say(p,v.testMode?"debug_on":"debug_off");
            views(p,d,v);
        }else if(o.op()==1&&o.value()>=1&&o.value()<=24){
            if(v.mine!=null&&(!validWorkPos(p,v,v.mine.low())||!validWorkPos(p,v,v.mine.high())))return;
            var mark=v.mine;
            if(mark!=null){
                var plane=MineJob.Area.of(mark.low(),onPlane(mark.low(),mark.high()));
                if(!mineFits(l,plane,o.value(),v.minePattern,v.mineOrigin)){say(p,"mine_invalid");return;}
                v.mine=plane;v.mineVolume=true;
            }
            v.mineDepth=o.value();say(p,"mine_depth",o.value());
        }else if(o.op()==2){
            if(!near(p,v.bell))return;
            if(v.raid.forcesWar()){say(p,"raid_war_locked");return;}
            v.wartime=!v.wartime;say(p,v.wartime?"war_on":"war_off");
        }else if(o.op()==3){
            RescueCamps.hint(p);
        }else if(o.op()==4){
            if(!near(p,v.bell))return;
            SettlementRaids.enable(l,d,v,!v.raid.enabled);
            say(p,v.raid.enabled?"raids_on":"raids_off");
            SettlementRaids.send(p,v);workView(p,v);
        }else if(o.op()==5){
            if(!near(p,v.bell)||!p.isCreative())return;
            if(l.getDifficulty()==net.minecraft.world.Difficulty.PEACEFUL){
                say(p,"raid_test_unavailable");return;
            }
            boolean defenders=l.getEntitiesOfClass(Worker.class,v.box().inflate(0,88,0),w->p.getUUID().equals(w.getOwner())&&w.isAlive()).size()>0;
            if(!v.contains(p.blockPosition())||!defenders||!SettlementRaids.warn(l,d,v,true,(k,args)->say(p,k,args))){
                say(p,"raid_test_unavailable");return;
            }
            SettlementRaids.send(p,v);
        }else if(o.op()==6){
            var projects=Blueprints.views(l,d,v);
            if(projects.isEmpty()&&v.completedProjects.isEmpty()){say(p,"project_history_empty");return;}
            for(var project:projects)say(p,!project.active()?"project_history_draft":project.reason()!=0?
                "project_history_paused":"project_history_active",project.id(),project.cells().size());
            if(!v.completedProjects.isEmpty())say(p,"project_history_complete",v.completedProjects.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(", ")));
            return;
        }else return;
        d.setDirty();workView(p,v);
    }
    static void buildEraseLine(ServerPlayer p,BuildEraseLine o){
        var l=p.getLevel();var d=SettlementData.get(l);var v=ownedVillage(p,d);
        if(v==null||!validWorkPos(p,v,o.a())||!validWorkPos(p,v,o.b()))return;
        if(Blueprints.eraseLine(l,d,v,o.a(),o.b()))views(p,d,v);
    }
    record WorkOrder(int action,int kind,int value,BlockPos a,BlockPos b){}
    record PriorityRow(int number,int[] levels,int[] skills,int role,BlockPos personal,byte[] schedule,int satiety,int combat,int entity,String[] choices){}
    record WorkView(int[] levels,Fields.Plot field,MineJob.Area mine,boolean routine,java.util.List<PriorityRow> residents,Husbandry.Paddock paddock,int mineDepth,boolean debug,boolean wartime,byte[] schedule,int minePattern){}
    static WorkView noWork(){return new WorkView(new WorkPriorities().snapshot(),null,null,false,java.util.List.of(),null,6,false,false,new Routine.Schedule().hours,0);}
    static void workView(ServerPlayer p,SettlementData.Village v){
        sendAreas(p,v);
        WIRE.send(PacketDistributor.PLAYER.with(()->p),v==null?noWork():new WorkView(v.priorities.snapshot(),v.field,v.mine,v.routine,
            v.workerNumbers.entrySet().stream().sorted(java.util.Map.Entry.comparingByValue()).limit(16)
                .map(e->residentRow(p,v,e.getKey(),e.getValue())).toList(),v.paddock,v.mineDepth==0?6:v.mineDepth,p.isCreative()&&v.testMode,v.wartime,v.schedule.hours.clone(),v.minePattern.ordinal()));
    }
    static PriorityRow residentRow(ServerPlayer p,SettlementData.Village v,java.util.UUID id,int number){
        int[] levels=new int[WorkPriorities.KINDS.length];int role=-1,satiety=-1,combat=0,entity=-1;String[] choices=new String[7];java.util.Arrays.fill(choices,"");
        if(p.getLevel().getEntity(id) instanceof Worker w){
            satiety=w.needsPercent();combat=w.combatRole();entity=w.getId();for(int i=0;i<choices.length;i++)choices[i]=ResidentChoices.value(w,i);
            for(var k:WorkPriorities.KINDS)levels[k.ordinal()]=w.professions.level(k);
            if(w.professions.specialty()!=null)role=w.professions.specialty().ordinal();
        }
        return new PriorityRow(number,v.prioritiesFor(id).snapshot(),levels,role,v.personalChests.get(id),v.personalSchedule.snapshot(id,v.schedule),satiety,combat,entity,choices);
    }
    static void workOrder(ServerPlayer p,WorkOrder o){
        if(p.isSpectator()||!p.isAlive())return;
        var l=p.getLevel();var d=SettlementData.get(l);var v=d.get(p.getUUID());
        if(v==null||!l.hasChunkAt(v.bell)||!l.getBlockState(v.bell).is(Blocks.BELL)){say(p,"no_bell");return;}
        switch(o.action()){
            case 0 -> {
                if(v.wartime){say(p,"war_priority");return;}
                if(o.kind()>=WorkPriorities.KINDS.length||o.value()>WorkPriorities.LOWEST)return;
                var resident=v.workerNumbers.entrySet().stream().filter(e->e.getValue()==o.a().getX()).findFirst().orElse(null);
                if(resident==null)return;
                if(l.getEntity(resident.getKey()) instanceof Worker w&&w.inMilitary(v)){say(p,"war_priority");return;}
                v.priority(resident.getKey(),o.kind(),o.value());d.setDirty();
            }
            case 1 -> {
                var a=o.a();var b=onPlane(a,o.b());
                if(o.kind()>=Fields.CROPS.length)return;
                var plot=Fields.of(a,b,Fields.CROPS[o.kind()]);
                if(plot==null||!near(p,a)||!near(p,b)||!l.hasChunkAt(a)||!l.hasChunkAt(b)
                    ||l.isOutsideBuildHeight(a.above())||l.isOutsideBuildHeight(a)||!l.getWorldBorder().isWithinBounds(a)
                    ||!l.getWorldBorder().isWithinBounds(b)||!Fields.fieldGround(l,a)||!Fields.fieldGround(l,b)||!d.setField(p.getUUID(),plot)){
                    say(p,"field_invalid");return;
                }
                say(p,"field_set",plot.high().getX()-plot.low().getX()+1,plot.high().getZ()-plot.low().getZ()+1);
            }
            case 2 -> {
                if(v.field==null||!v.field.contains(o.a())||!validWorkPos(p,v,o.a()))return;
                d.setField(p.getUUID(),null);say(p,"field_removed");
            }
            case 3 -> {
                var a=o.a();var b=onPlane(a,o.b());
                var mine=MineJob.Area.of(a,b);
                if(mine==null||!validWorkPos(p,v,a)||!validWorkPos(p,v,b)){say(p,"mine_invalid");return;}
                int depth=v.mineDepth==0?6:v.mineDepth;
                if(!mineFits(l,mine,depth,v.minePattern,a)){say(p,"mine_invalid");return;}
                if(!d.setMine(p.getUUID(),mine)){say(p,"mine_invalid");return;}
                v.mineOrigin=a.immutable();v.mineDepth=depth;v.mineVolume=true;d.setDirty();
                say(p,"mine_set");
            }
            case 4 -> {
                if(v.mine==null||!inFootprint(o.a(),v.mine.low(),v.mine.high())||!validWorkPos(p,v,o.a()))return;
                d.setMine(p.getUUID(),null);say(p,"mine_removed");
            }
            case 5,6 -> { return; } // Retired manual hauling routes.
            case 7 -> {v.routine=o.value()==1;d.setDirty();say(p,v.routine?"routine_on":"routine_off");}
            case 8 -> {
                if(v.field==null||o.kind()>=Fields.CROPS.length||!validWorkPos(p,v,o.a())||!v.field.contains(o.a()))return;
                d.setField(p.getUUID(),Fields.of(v.field.low(),v.field.high(),Fields.CROPS[o.kind()]));
                say(p,"crop_changed");
            }
            case 9 -> {
                if(v.low==null||!v.forest(o.a())||!validWorkPos(p,v,o.a()))return;
                v.low=v.high=null;d.setDirty();say(p,"forest_removed");layout(p,v);
            }
            case 10 -> {
                var a=o.a();var b=onPlane(a,o.b());var pen=Husbandry.Paddock.of(a,b);
                if(pen==null||!validWorkPos(p,v,a)||!validWorkPos(p,v,b)||!d.setPaddock(p.getUUID(),pen)){say(p,"paddock_invalid");return;}
                say(p,"paddock_set");
            }
            case 11 -> {
                if(v.paddock==null||!v.paddock.contains(o.a())||!validWorkPos(p,v,o.a()))return;
                d.setPaddock(p.getUUID(),null);say(p,"paddock_removed");
            }
            case 12 -> {
                if(o.kind()>=24||o.value()>Routine.ANY||!near(p,v.bell))return;
                v.schedule.set(o.kind(),o.value());v.routine=true;d.setDirty();
            }
            case 13,14 -> {
                if(v.wartime||!near(p,v.bell))return;
                var entry=v.workerNumbers.entrySet().stream().filter(e->e.getValue()==o.a().getX()).findFirst().orElse(null);
                if(entry==null||!(l.getEntity(entry.getKey()) instanceof Worker w)||!p.getUUID().equals(w.getOwner()))return;
                if(o.action()==13){
                    var job=o.kind()<WorkPriorities.KINDS.length?WorkPriorities.KINDS[o.kind()]:null;
                    if(o.kind()!=255&&job==null||!w.professions.choose(job))return;
                    if(job==null){PersonalStorage.assign(l,d,p.getUUID(),w,null);}
                    else if(v.prioritiesFor(w.getUUID()).get(job)>WorkPriorities.HIGHEST)
                        v.priority(w.getUUID(),job.ordinal(),WorkPriorities.HIGHEST);
                    say(p,job==null?"role_clear":"role_set");
                }else{
                    boolean remove=o.value()==1;
                    if(!remove&&!validWorkPos(p,v,o.b())||!PersonalStorage.assign(l,d,p.getUUID(),w,remove?null:o.b())){
                        say(p,"personal_chest_invalid");return;
                    }
                    say(p,remove?"personal_chest_removed":"personal_chest_set");
                }
            }
            case 15 -> {
                if(v.paddock==null||o.kind()>=Husbandry.Species.values().length||o.value()>24||
                   !v.paddock.contains(o.a())||!validWorkPos(p,v,o.a()))return;
                v.paddock=v.paddock.withKeep(Husbandry.Species.values()[o.kind()],o.value());d.setDirty();
            }
            case 16 -> {
                if(o.kind()>=MinePatterns.Mode.values().length||v.mine!=null||!near(p,v.bell))return;
                v.minePattern=MinePatterns.Mode.of(o.kind());d.setDirty();say(p,"mine_pattern_set");
            }
            case 17,18 -> {
                if(!near(p,v.bell))return;
                var resident=residentId(v,o.a().getX());if(resident==null)return;
                boolean changed;
                if(o.action()==17){
                    int a=o.kind(),b=o.b().getX();if(a>=24||b<0||b>=24||o.value()>Routine.SPECIALTY)return;
                    changed=false;
                    for(int i=Math.min(a,b);i<=Math.max(a,b);i++){
                        int slot=(i+18)%24;
                        changed|=v.personalSchedule.paint(resident,v.schedule,slot,slot,o.value());
                    }
                }
                else {var source=residentId(v,o.b().getX());changed=source!=null&&v.personalSchedule.copy(source,resident,v.schedule);}
                if(changed){v.routine=true;d.setDirty();}
            }
            default -> {return;}
        }
        workView(p,v);
    }
    static boolean mineFits(ServerLevel l,MineJob.Area a,int depth,MinePatterns.Mode mode,BlockPos origin){
        var plan=MinePatterns.of(mode,a,depth,origin);
        return plan!=null&&!l.isOutsideBuildHeight(a.low().atY(plan.bottom()-1));
    }
    static boolean validWorkPos(ServerPlayer p,SettlementData.Village v,BlockPos at){
        var l=p.getLevel();return near(p,at)&&v.contains(at)&&l.hasChunkAt(at)&&!l.isOutsideBuildHeight(at)&&l.getWorldBorder().isWithinBounds(at);
    }
    record StockOrder(boolean remove,java.util.List<BlockPos> positions){}
    record ColonyView(java.util.List<BlockPos> stocks,java.util.Map<Integer,String> people){}
    static void colonyView(ServerPlayer p,SettlementData.Village v){
        var l=p.getLevel();var ps=new java.util.LinkedHashSet<BlockPos>();
        var people=new java.util.LinkedHashMap<Integer,String>();
        if(v!=null){
            for(var at:Stocks.positions(l,v)){
                if(ps.size()+2>Stocks.CAP*2)break;ps.add(at);ps.add(SettlementData.otherChest(l,at));
            }
            for(var w:l.getEntitiesOfClass(Worker.class,v.box().inflate(24,384,24),w->p.getUUID().equals(w.getOwner())))
                if(people.size()<16)people.put(w.getId(),w.status());
        }
        WIRE.send(PacketDistributor.PLAYER.with(()->p),new ColonyView(java.util.List.copyOf(ps),people));
    }
    static void stockOrder(ServerPlayer p,StockOrder o){
        if(p.isSpectator()||!p.isAlive())return;
        var l=p.getLevel();var d=SettlementData.get(l);var v=d.get(p.getUUID());
        if(v==null||!l.hasChunkAt(v.bell)||!l.getBlockState(v.bell).is(Blocks.BELL)){say(p,"no_bell");return;}
        if(o.positions.stream().anyMatch(at->!near(p,at)||!v.contains(at)||!l.hasChunkAt(at)||!l.getWorldBorder().isWithinBounds(at))){
            say(p,"bounds");return;
        }
        if(!Stocks.admit(l,d,p.getUUID(),v,o.positions,o.remove)){say(p,"group_rejected");return;}
        layout(p,v);colonyView(p,v);views(p,d,v);say(p,"group_stock",Stocks.positions(v).size());
    }
    record CraftOrder(int op,BlockPos at,int key,int count){}
    record CraftView(BlockPos table,java.util.List<Crafting.View> orders){}
    static void craftView(ServerPlayer p,SettlementData.Village v){
        WIRE.send(PacketDistributor.PLAYER.with(()->p),new CraftView(v==null?null:v.table,Crafting.view(v)));
    }
    static void craftOrder(ServerPlayer p,CraftOrder o){
        if(p.isSpectator()||!p.isAlive())return;
        var l=p.getLevel();var d=SettlementData.get(l);var v=d.get(p.getUUID());
        if(v==null||!l.hasChunkAt(v.bell)||!l.getBlockState(v.bell).is(Blocks.BELL)){say(p,"no_bell");return;}
        if(o.op==0){
            if(!near(p,o.at)||!v.contains(o.at)||!l.hasChunkAt(o.at)||!l.getWorldBorder().isWithinBounds(o.at)
                ||!l.getBlockState(o.at).is(Blocks.CRAFTING_TABLE)){say(p,"choose_table");return;}
            v.table=o.at.immutable();v.crafts.values().forEach(order->order.retryAt=0);d.setDirty();say(p,"table_set");
        }else if(o.op==1){
            var item=net.minecraft.core.Registry.ITEM.byId(o.key);
            var kind=Crafting.Station.at(l,o.at);
            if(kind==null||!near(p,o.at)||!v.contains(o.at)||!l.getWorldBorder().isWithinBounds(o.at)){say(p,"station_invalid");return;}
            var result=Crafting.add(l,d,v,item,o.count,false,o.at,kind);say(p,result==null?"craft_added":result);
        }else if(o.op==2){
            var q=v.projects.get(o.key);
            if(q==null||!q.active||q.cells.isEmpty()||!near(p,o.at)||!q.cells.containsKey(o.at))return;
            var view=Blueprints.views(l,d,v).stream().filter(t->t.id()==q.id).findFirst().orElse(null);
            int added=0;
            if(view!=null)for(var missing:view.shortages())
                if(Crafting.add(l,d,v,Blueprints.block(missing.type()).asItem(),missing.count(),true)==null)added++;
            say(p,added>0?"craft_supply":"craft_no_supply");
        }else if(o.op==3){
            var target=v.crafts.get(o.key);
            if(target!=null&&java.util.Objects.equals(target.at(v),o.at)&&near(p,o.at)&&v.contains(o.at)){
                v.crafts.remove(o.key);d.setDirty();say(p,"craft_cancelled");
            }
        }else return;
        craftView(p,v);
    }
    record BuildOrder(int action,BlockPos at,int kind,int rotation){}
    record BuildView(java.util.List<Blueprints.View> projects){}
    record BuildLine(BlockPos a,BlockPos b,int kind){}
    record DemolitionOrder(int op,BlockPos a,BlockPos b){}
    record WarehouseOrder(int op,int id,int key,int value,BlockPos a,BlockPos b){}
    record WarehouseView(java.util.List<Warehouse.Zone> zones){}
    record ChestOpen(BlockPos at){}

    static boolean inside(BlockPos p,BlockPos a,BlockPos b){
        return p.getX()>=a.getX()&&p.getX()<=b.getX()&&p.getY()>=a.getY()&&p.getY()<=b.getY()&&p.getZ()>=a.getZ()&&p.getZ()<=b.getZ();
    }
    static SettlementData.Village ownedVillage(ServerPlayer p,SettlementData d){
        if(p.isSpectator()||!p.isAlive())return null;
        var v=d.get(p.getUUID());var l=p.getLevel();
        return v!=null&&l.hasChunkAt(v.bell)&&l.getBlockState(v.bell).is(Blocks.BELL)?v:null;
    }
    static void buildLine(ServerPlayer p,BuildLine o){
        var l=p.getLevel();var d=SettlementData.get(l);var v=ownedVillage(p,d);
        if(v==null||!validWorkPos(p,v,o.a())||!validWorkPos(p,v,o.b())){say(p,"out");return;}
        var err=Blueprints.draftLine(l,d,v,o.a(),o.b(),o.kind());if(err!=null)say(p,err);views(p,d,v);
    }
    static void sendDemolition(ServerPlayer p,SettlementData.Village v){
        WIRE.send(PacketDistributor.PLAYER.with(()->p),v==null?new Demolition.View(false,java.util.List.of()):Demolition.view(v));
    }
    static void demolition(ServerPlayer p,DemolitionOrder o){
        var l=p.getLevel();var d=SettlementData.get(l);var v=ownedVillage(p,d);
        if(v==null){say(p,"no_bell");return;}
        if(v.wartime){say(p,"war_priority");return;}
        String error=null;
        switch(o.op()){
            case 0 -> {if(!validWorkPos(p,v,o.a())||!validWorkPos(p,v,o.b())){say(p,"out");return;}error=Demolition.mark(l,d,v,o.a(),o.b());}
            case 1 -> {if(Demolition.view(v).cells().stream().anyMatch(at->!validWorkPos(p,v,at))){say(p,"out");return;}error=Demolition.activate(l,d,v);}
            case 2 -> Demolition.cancel(d,v);
            case 3 -> {if(!validWorkPos(p,v,o.a())||!Demolition.erase(l,d,v,o.a()))return;}
            default -> {return;}
        }
        if(error!=null)say(p,error);
        sendDemolition(p,v);
    }
    static void sendWarehouses(ServerPlayer p,SettlementData.Village v){
        WIRE.send(PacketDistributor.PLAYER.with(()->p),new WarehouseView(v==null?java.util.List.of():java.util.List.copyOf(v.warehouses.values())));
    }
    static void warehouses(ServerPlayer p,WarehouseOrder o){
        var l=p.getLevel();var d=SettlementData.get(l);var v=ownedVillage(p,d);
        if(v==null)return;
        var owner=p.getUUID();var zone=v.warehouses.get(o.id());
        if(o.op()!=0&&(zone==null||!near(p,zone.low())||!near(p,zone.high())))return;
        boolean ok=switch(o.op()){
            case 0 -> validWorkPos(p,v,o.a())&&validWorkPos(p,v,onPlane(o.a(),o.b()))&&Warehouse.create(l,d,owner,o.a(),onPlane(o.a(),o.b()))!=null;
            case 1 -> Warehouse.remove(d,owner,o.id());
            case 2 -> Warehouse.setPriority(d,owner,o.id(),o.value());
            case 3 -> o.value()<=1&&Warehouse.setDefault(d,owner,o.id(),o.value()==1);
            case 4 -> Warehouse.setCategory(d,owner,o.id(),o.key(),o.value());
            case 5 -> o.key()>=0&&o.key()<net.minecraft.core.Registry.ITEM.size()&&Warehouse.setItem(d,owner,o.id(),net.minecraft.core.Registry.ITEM.byId(o.key()),o.value());
            default -> false;
        };
        if(!ok)say(p,"warehouse_invalid");
        sendWarehouses(p,v);colonyView(p,v);
    }
    static void openChest(ServerPlayer p,BlockPos at){
        var l=p.getLevel();var d=SettlementData.get(l);var v=ownedVillage(p,d);
        if(v==null||!validWorkPos(p,v,at)||!l.mayInteract(p,at)){say(p,"out");return;}
        var s=l.getBlockState(at);
        if(!Stocks.isStorage(s))return;var block=s.getBlock();
        var mate=SettlementData.otherChest(l,at);
        if(!validWorkPos(p,v,mate)||!l.mayInteract(p,mate)||d.stockIsTaken(l,at,p.getUUID()))return;
        for(var part:java.util.Set.copyOf(java.util.List.of(at,mate))){
            var hit=new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(part),net.minecraft.core.Direction.UP,part,false);
            var e=net.minecraftforge.common.ForgeHooks.onRightClickBlock(p,net.minecraft.world.InteractionHand.MAIN_HAND,part,hit);
            if(e.isCanceled()||e.getUseBlock()==net.minecraftforge.eventbus.api.Event.Result.DENY)return;
            if(!(l.getBlockEntity(part) instanceof net.minecraft.world.level.block.entity.BaseContainerBlockEntity box)||!box.canOpen(p))return;
        }
        var storage=Stocks.at(l,v,at);
        if(storage==null)return;
        var caption=s.getMenuProvider(l,at);if(caption==null)return;
        // Use the ordinary inventory menu, keeping it valid for a managed-map click but never for changed/unloaded blocks.
        int rows=storage.getContainerSize()==54?6:3;
        var menuType=rows==6?net.minecraft.world.inventory.MenuType.GENERIC_9x6:net.minecraft.world.inventory.MenuType.GENERIC_9x3;
        var entity=l.getBlockEntity(at);var other=l.getBlockEntity(mate);
        p.openMenu(new net.minecraft.world.SimpleMenuProvider((id,inv,user)->new net.minecraft.world.inventory.ChestMenu(menuType,id,inv,storage,rows){
            @Override public boolean stillValid(net.minecraft.world.entity.player.Player who){
                return who==p&&p.getLevel()==l&&p.isAlive()&&!p.isSpectator()&&d.get(p.getUUID())==v&&validWorkPos(p,v,at)
                    &&validWorkPos(p,v,mate)&&l.getBlockEntity(at)==entity&&l.getBlockEntity(mate)==other
                    &&l.getBlockState(at).getBlock()==block&&SettlementData.otherChest(l,at).equals(mate);
            }
        },caption.getDisplayName()));
    }

    static void views(ServerPlayer p,SettlementData data,SettlementData.Village v){
        WIRE.send(PacketDistributor.PLAYER.with(()->p),new BuildView(Blueprints.views(p.getLevel(),data,v)));
    }
    static void buildOrder(ServerPlayer p,BuildOrder o){
        if(p.isSpectator()||!p.isAlive())return;
        var l=p.getLevel();var data=SettlementData.get(l);var v=data.get(p.getUUID());
        if(v==null || !l.hasChunkAt(v.bell)||!l.getBlockState(v.bell).is(Blocks.BELL)){say(p,"no_bell");return;}
        if(o.action==1){
            var old=v.projects.get(o.kind);
            if(old==null||!old.active||!old.cells.containsKey(o.at)||!validWorkPos(p,v,o.at))return;
            v.projects.remove(o.kind);old.cells.keySet().forEach(at->data.buildClaims.remove(at.asLong()));
            data.setDirty();say(p,"plan_cancelled",old.id);
        } else if(o.action==0){
            if(!near(p,o.at)){say(p,"out");return;}
            var error=Blueprints.draft(l,data,v,o.at,o.kind);
            if(error!=null)say(p,error);
        }else if(o.action==2){
            var project=v.projects.get(o.kind);
            if(project==null||project.cells.keySet().stream().anyMatch(at->!near(p,at)))return;
            var error=Blueprints.activate(l,data,v,o.kind);
            say(p,error==null?debugEnabled(l,p.getUUID())?"plan_started_test":"plan_started":error,o.kind);
        }else if(o.action==3){
            if(!near(p,o.at)||!Blueprints.erase(data,v,o.kind,o.at))return;
        }else return;
        views(p,data,v);
    }
    static void put(FriendlyByteBuf b,BlockPos p){b.writeBoolean(p!=null);if(p!=null)b.writeBlockPos(p);}
    static BlockPos read(FriendlyByteBuf b){return b.readBoolean()?b.readBlockPos():null;}
    record Layout(BlockPos bell,BlockPos stock,BlockPos low,BlockPos high,int chunks){}
    static void layout(ServerPlayer p, SettlementData.Village s){
        WIRE.send(PacketDistributor.PLAYER.with(()->p),s==null?new Layout(null,null,null,null,8):new Layout(s.bell,s.stock,s.low,s.high,s.chunks));
    }
    record Order(int op, BlockPos a, BlockPos b){}
    record Notice(Component text,boolean summary){}
    static class ClientMessage { static volatile java.util.List<WorkZones.Area> areas=java.util.List.of(); static volatile SettlementDebug.Menu debugMenu; static volatile SettlementRaids.View raid=SettlementRaids.OFF; static volatile WorkView work=noWork(); static volatile Component text=Component.empty(),summary=Component.empty(); static volatile java.util.List<Blueprints.View> projects=java.util.List.of(); static volatile ColonyView colony=new ColonyView(java.util.List.of(),java.util.Map.of()); static volatile CraftView craft=new CraftView(null,java.util.List.of()); static volatile Layout layout=new Layout(null,null,null,null,8); static volatile Demolition.View demolition=new Demolition.View(false,java.util.List.of()); static volatile java.util.List<Warehouse.Zone> warehouses=java.util.List.of(); }
    static final String PREFIX="settlementworkers.msg.";
    private static final java.util.Set<String> ROUTINE_NOTICES=java.util.Set.of(
        "sw48_zone_marked","sw48_zone_removed","craft_added","craft_supply","craft_cancelled",
        "field_set","field_removed","mine_set","mine_removed","forest","forest_removed","crop_changed",
        "paddock_set","paddock_removed","group_stock","table_set","personal_chest_set","personal_chest_removed",
        "plan_cancelled","plan_started","plan_started_test","warehouse_marked","warehouse_removed",
        "demo_marked","demo_added","demo_started","demo_cancelled","demo_unmarked","routine_on","routine_off",
        "mine_depth","mine_pattern_set","role_clear","role_set","debug_on","debug_off","war_ranged_set","war_melee_set",
        "war_attack_free","war_attack_marked","war_follow_set","war_return_set","war_guard_set","war_move");
    static void say(ServerPlayer p,String code,Object... args){
        if(ROUTINE_NOTICES.contains(code))return;
        var message=Component.translatable(PREFIX+code,args);
        if(!code.equals("status"))p.displayClientMessage(message,false);
        WIRE.send(PacketDistributor.PLAYER.with(()->p),new Notice(message,code.equals("status")));
    }
    private static final java.util.Map<ServerPlayer,Long> STATUS_LAST=new java.util.WeakHashMap<>();
    static void handle(ServerPlayer p,Order o){
        var level=p.getLevel();
        if(p.isSpectator() || !p.isAlive()) return;
        var data=SettlementData.get(level);
        var s=data.get(p.getUUID());
        if (o.op==STATUS) {
            long now=p.server.overworld().getGameTime();
            Long last=STATUS_LAST.get(p);
            if(last!=null&&now>=last&&now-last<4)return;
            STATUS_LAST.put(p,now);
            layout(p,s);views(p,data,s);craftView(p,s);colonyView(p,s);workView(p,s);sendWarehouses(p,s);sendDemolition(p,s);SettlementRaids.send(p,s);
            if(s==null){WIRE.send(PacketDistributor.PLAYER.with(()->p),new Notice(Component.translatable(PREFIX+"no_bell"),true));return;}
            var workers=level.getEntitiesOfClass(Worker.class,s.box().inflate(24,384,24),w->p.getUUID().equals(w.getOwner()));
            var text=Component.empty();
            for(var w:workers){if(!text.getSiblings().isEmpty())text.append("  ·  ");text.append(w.getName()).append(": ").append(Component.translatable(PREFIX+w.status()));}
            say(p,"status",s.bell.toShortString(),s.stock==null?"–":s.stock.toShortString(),s.low==null?"–":s.low.getX()+","+s.low.getZ()+" → "+s.high.getX()+","+s.high.getZ(), text);
            return;
        }
        var a=o.a;var b=onPlane(a,o.b);
        if(o.op < BELL || o.op > ADD || !near(p,a) || !level.hasChunkAt(a) || !level.getWorldBorder().isWithinBounds(a)
            || level.isOutsideBuildHeight(a)) {say(p,"out");return;}
        if(o.op==BELL){
            if (!level.getBlockState(a).is(Blocks.BELL)){say(p,"choose_bell");return;}
            if(s!=null && s.bell.equals(a)&&!s.bellPacked){layout(p,data.get(p.getUUID()));say(p,"bell",a.toShortString());return;}
            if(data.bellIsTaken(a,p.getUUID())){say(p,"taken");return;}
            if(s==null){data.create(p.getUUID(),a);data.get(p.getUUID()).routine=true;}
            else if(s.raid.phase!=SettlementRaids.IDLE){say(p,"raid_bell_busy");return;}
            else if(!(s.bellPacked?BellMove.unpack(p,data,s,a):data.relocate(p.getUUID(),a))){say(p,"bell_move_jobs");return;}
            var moved=data.get(p.getUUID());
            layout(p,moved);views(p,data,moved);craftView(p,moved);colonyView(p,moved);workView(p,moved);sendWarehouses(p,moved);sendDemolition(p,moved);SettlementRaids.send(p,moved);
            say(p,"bell",a.toShortString());return;
        }
        if(s==null || !level.hasChunkAt(s.bell) || !level.getBlockState(s.bell).is(Blocks.BELL)) {say(p,"no_bell");return;}
        if(!s.contains(a)){say(p,"bounds");return;}
        switch(o.op){
            case STOCK -> {
                if(!level.getBlockState(a).is(Blocks.CHEST) && !level.getBlockState(a).is(Blocks.TRAPPED_CHEST)){say(p,"choose_stock");return;}
                if(data.stockIsTaken(level,a,p.getUUID())){say(p,"taken");return;}
                stockOrder(p,new StockOrder(false,java.util.List.of(a)));
            }
            case FOREST -> {
                if(!near(p,b)||!level.hasChunkAt(b)||!s.contains(b)||!level.getWorldBorder().isWithinBounds(b)
                    || level.isOutsideBuildHeight(b)){say(p,"bounds");return;}
                if(!data.setForest(p.getUUID(),a,b)){say(p,"forest_taken");return;}
                layout(p,s);say(p,"forest",s.high.getX()-s.low.getX()+1,s.high.getZ()-s.low.getZ()+1);
            }
            case ADD -> {
                if(!p.isCreative()){say(p,"creative");return;}
                if(RescueCamps.workers(level,p.getUUID())>=SettlementOptions.residents()){say(p,"limit");return;}
                var spawn=a.above();
                if(!level.getBlockState(a).isFaceSturdy(level,a,net.minecraft.core.Direction.UP)
                    ||!level.getBlockState(spawn).isAir()||!level.getBlockState(spawn.above()).isAir()){say(p,"spawn_space");return;}
                Worker w=WORKER.get().create(level);
                if(w==null){say(p,"spawn_space");return;}
                w.setOwner(p.getUUID());
                w.moveTo(spawn.getX()+.5,spawn.getY(),spawn.getZ()+.5,0,0);
                if(!level.noCollision(w)||!level.addFreshEntity(w)){say(p,"spawn_space");return;}
                data.add(p.getUUID(),w.getUUID());
                say(p,"added");
            }
            default -> {}
        }
    }
    static boolean near(ServerPlayer p,BlockPos a){
        return Math.abs((long)a.getX()-p.getBlockX())<=144 &&
            Math.abs((long)a.getZ()-p.getBlockZ())<=144 && Math.abs((long)a.getY()-p.getBlockY())<=144;
    }
}
