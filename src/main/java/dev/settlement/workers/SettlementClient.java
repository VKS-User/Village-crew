package dev.settlement.workers;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.*;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Matrix4f;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.item.*;
import net.minecraft.world.level.levelgen.Heightmap;
import com.mojang.math.Vector4f;
import net.minecraft.client.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.core.Registry;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid=SettlementMod.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class SettlementClient {
    static final KeyMapping OPEN=new KeyMapping("settlementworkers.key.camera",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_F8,"settlementworkers.key.category");
    @SubscribeEvent public static void registerKeys(RegisterKeyMappingsEvent e){e.register(OPEN);}
    @SubscribeEvent public static void registerRenderers(EntityRenderersEvent.RegisterRenderers e){
        e.registerEntityRenderer(SettlementMod.WORKER.get(),WorkerRenderer::new);
        e.registerEntityRenderer(SettlementMod.GUARD.get(),net.minecraft.client.renderer.entity.PillagerRenderer::new);
        e.registerEntityRenderer(SettlementMod.RAIDER.get(),net.minecraft.client.renderer.entity.VindicatorRenderer::new);
    }
    static Component tr(String s,Object... args){return Component.translatable("settlementworkers.ui."+s,args);}
    @Mod.EventBusSubscriber(modid=SettlementMod.ID,value=Dist.CLIENT)
    public static class Events {
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
            if(e.phase!=TickEvent.Phase.END)return;
            var m=Minecraft.getInstance();
            ChestCamera.tick(m);
            if(m.level==null){StockSummary.clearClient();SettlementFactions.clearClient();}
            var menu=SettlementMod.ClientMessage.debugMenu;
            if(menu!=null){SettlementMod.ClientMessage.debugMenu=null;if(m.player!=null&&m.player.isCreative())m.setScreen(new DebugWandScreen(menu.bell()));}
            while(OPEN.consumeClick()){
                if(m.screen==null&&m.player!=null&&m.level!=null&&!m.player.isSpectator()&&m.player.isAlive()&&m.player.getVehicle()==null)
                    m.setScreen(new Board(m));
            }
        }
        @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST) public static void screenOpening(ScreenEvent.Opening e){ChestCamera.opening(e);}
        @SubscribeEvent public static void renderCamera(TickEvent.RenderTickEvent e){
            if(e.phase==TickEvent.Phase.START&&Minecraft.getInstance().screen instanceof Board b&&b.mc.getCameraEntity()==b.eye)b.positionCamera();
        }
        @SubscribeEvent public static void hands(RenderHandEvent e){if(SliceState.camera)e.setCanceled(true);}
        @SubscribeEvent public static void hud(RenderGuiEvent.Pre e){if(SliceState.camera)e.setCanceled(true);}
        @SubscribeEvent public static void outline(RenderHighlightEvent.Block e){if(SliceState.camera)e.setCanceled(true);}
        @SubscribeEvent public static void angle(ViewportEvent.ComputeCameraAngles e){if(SliceState.camera)e.setRoll(0);}
        @SubscribeEvent public static void field(ViewportEvent.ComputeFov e){if(SliceState.camera)e.setFOV(63);}
        @SubscribeEvent public static void overlay(RenderLevelStageEvent ev){
            if(ev.getStage()==RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS && Minecraft.getInstance().screen instanceof Board b && ev.getCamera().getEntity()==b.eye)b.renderWorld(ev);
        }
    }
    static class Board extends Screen {
        final Minecraft mc; final ArmorStand eye; final CameraType original;
        Vec3 pivot; float yaw=35,pitch=55; double zoom=32;
        static final int BUILD=6, CRAFT=7, TABLE=8, WORK=9, FIELD=10, MINE=11, SETUP=13, ZONES=14, FIELD_EDIT=15, DEMO=17, WARE_MARK=18, PADDOCK=19, ZONE_EDIT=20, ITEM_RULE=21, SCHEDULE=22, CHOICES=23, RESEARCH=24, FACTIONS=25, ZONE_MARK=26;
        WorkZones.Kind markKind;
        int markDepth=6,markPattern,markCrop,markSpecies;
        static final int[] TABS={WORK,SCHEDULE,CHOICES,RESEARCH,FACTIONS};
        static final String[] TAB_NAMES={"sw_tab_works","sw_schedule","sw_tab_choices","sw_tab_research","sw_tab_factions"};
        int rowOffset,factionOffset,brush=Routine.WORK,strokeRow=-1,strokeFirst,strokeEnd;
        int scheduleCopy=-1,choicesCopy=-1,choicePerson=-1,choiceField=-1,choiceOffset;
        boolean renameFaction;
        List<Item> choiceOptions=List.of();
        record Rect(int x,int y,int w,int h){
            boolean has(double px,double py){return px>=x&&px<x+w&&py>=y&&py<y+h;}
        }
        record Control(Rect box,boolean enabled,Runnable run){}
        final ArrayList<Control> hud=new ArrayList<>();
        BlockPos pick,first,buildPick,paintStart,paintEnd,eraseStart,eraseEnd,demoStart,demoEnd,pressedChest;
        boolean markingDemo, zoneConfirm;
        int zoneX,zoneY;
        ZoneRef zoneCard,pressedZone,hoverZone;
        List<ZoneRef> zoneChoices=List.of();
        record ZoneRef(int kind,int id,BlockPos low,BlockPos high){ boolean contains(BlockPos p){return p!=null&&p.getX()>=low.getX()&&p.getX()<=high.getX()&&p.getZ()>=low.getZ()&&p.getZ()<=high.getZ()&&p.getY()>=Math.min(low.getY(),high.getY())&&p.getY()<=Math.max(low.getY(),high.getY());} }
        Blueprints.Cell mouseCell;
        Blueprints.View mousePlan;
        int fieldCrop,personalResident=-1; boolean fieldRemove,mineRemove;
        int mode=-1, style=-1, editHeight=0;
        static final class SearchBox extends EditBox {
            SearchBox(net.minecraft.client.gui.Font font,int x,int y,int w,int h,Component label){super(font,x,y,w,h,label);}
            @Override public void setFocused(boolean value){super.setFocused(value);}
        }
        SearchBox search;
        List<Item> catalog=List.of(), filtered=List.of();
        int offset, queueScroll, amount=1;
        Item selectedItem=Items.AIR;
        record Target(BlockPos pos,int entity,double x,double y,double distance){}
        final ArrayList<Target> targets=new ArrayList<>();
        final LinkedHashSet<BlockPos> selectedChests=new LinkedHashSet<>();
        final LinkedHashSet<Integer> selectedPeople=new LinkedHashSet<>();
        boolean selecting,rotating,confirmCancel;
        int formation=0;
        boolean fastFormation;
        BlockPos formationAt;
        long formationFlashUntil;
        double dragX,dragY,mouseX,mouseY;
        int projectX,projectY,peopleX,peopleY;
        net.minecraft.world.entity.Mob combatTarget;
        double combatMouseX,combatMouseY;
        int menuPlan=-1,pressedPlan=-1;
        BlockPos menuCell,pressedCell,pressedStation,orderStation,contextBlock;
        Crafting.Station stationKind;
        int contextX,contextY;
        List<Crafting.View> stationOrders(){return SettlementMod.ClientMessage.craft.orders().stream()
            .filter(o->java.util.Objects.equals(o.station(),orderStation)).toList();}
        void closeMenu(){menuPlan=-1;menuCell=null;confirmCancel=false;}
        void clearSelection(){selectedChests.clear();selectedPeople.clear();closeMenu();}
        boolean selectMode(){return mode==-1||mode==ZONES||mode==SettlementMod.STOCK||mode==BUILD&&style<0;}
        double guiX(){return mc.mouseHandler.xpos()*width/mc.getWindow().getScreenWidth();}
        double guiY(){return mc.mouseHandler.ypos()*height/mc.getWindow().getScreenHeight();}
        Target single(double x,double y){
            Target choice=null;double score=100;
            for(var a:targets){
                double d=Math.pow(x-a.x,2)+Math.pow(y-a.y,2);
                if(d<score||d==score&&choice!=null&&a.distance<choice.distance){choice=a;score=d;}
            }
            return choice;
        }
        void anchorPeople(double x,double y){peopleX=(int)x;peopleY=(int)y;}
        void choose(Target a){
            if(a.pos!=null){if(selectedChests.size()<Stocks.CAP*2)selectedChests.add(Stocks.canonical(mc.level,a.pos));}
            else selectedPeople.add(a.entity);
        }
        void boxSelect(double x,double y){
            double x0=Math.min(x,dragX),x1=Math.max(x,dragX),y0=Math.min(y,dragY),y1=Math.max(y,dragY);
            if(!hasShiftDown())clearSelection();
            if(Math.hypot(x-dragX,y-dragY)<4){
                var a=single(x,y);
                if(a!=null)choose(a);
                else if(pick!=null&&Stocks.isStorage(mc.level.getBlockState(pick)))choose(new Target(pick,-1,x,y,0));
            }else for(var a:targets)if(a.x>=x0&&a.x<=x1&&a.y>=y0&&a.y<=y1)choose(a);
            if(!selectedPeople.isEmpty())anchorPeople(x,y);
        }
        void inspect(double x,double y){
            var a=single(x,y);
            if(a==null&&pick!=null&&Stocks.isStorage(mc.level.getBlockState(pick)))
                a=new Target(pick,-1,x,y,0);
            if(a==null){clearSelection();return;}
            boolean same=a.pos!=null?selectedChests.contains(Stocks.canonical(mc.level,a.pos)):selectedPeople.contains(a.entity);
            if(!same){clearSelection();choose(a);}
            if(!selectedPeople.isEmpty())anchorPeople(x,y);
        }
        Blueprints.View inspectedPlan(){
            for(var p:SettlementMod.ClientMessage.projects)if(p.id()==menuPlan)return p;
            return null;
        }
        boolean inspection(){
            return !selecting&&selectMode()&&mode!=SettlementMod.STOCK&&(inspectedPlan()!=null||!selectedPeople.isEmpty());
        }
        void activateDraft(){
            var plan=inspectedPlan();
            if(plan==null||menuCell==null)return;
            if(plan.active()){
                if(!confirmCancel){confirmCancel=true;return;}
                order(1,menuCell,menuPlan);
            }else order(2,menuCell,menuPlan);
            closeMenu();
        }
        boolean slice; Component notice=Component.empty(); long noticeUntil;
        Vec3 renderPivot;
        float renderYaw,renderPitch;double renderZoom,renderY;
        long cameraFrame;
        final ArrayList<Ghost> ghosts=new ArrayList<>();
        record Ghost(BlockPos at,int kind,boolean invalid){}
        String tip="choose";
        long lastStatus;
        Board(Minecraft m){
            super(tr("title"));mc=m;original=m.options.getCameraType();
            pivot=m.player.position().add(0,.15,0);
            eye=new ArmorStand(m.level,pivot.x,pivot.y,pivot.z);
            eye.setInvisible(true);eye.setNoGravity(true);
            SettlementMod.ClientMessage.layout=new SettlementMod.Layout(null,null,null,null,8);
            SettlementMod.ClientMessage.text=Component.empty();
            SettlementMod.ClientMessage.summary=Component.empty();
            SettlementMod.ClientMessage.projects=List.of();
            SettlementMod.ClientMessage.craft=new SettlementMod.CraftView(null,List.of());
            SettlementMod.ClientMessage.colony=new SettlementMod.ColonyView(List.of(),java.util.Map.of());
            SettlementMod.ClientMessage.work=SettlementMod.noWork();
            SettlementMod.ClientMessage.raid=SettlementRaids.OFF;
            SettlementMod.ClientMessage.warehouses=List.of();
            SettlementMod.ClientMessage.areas=List.of();
            SettlementMod.ClientMessage.demolition=new Demolition.View(false,List.of());
            positionCamera();
            snapshotEye();
            SliceState.camera=true;
            MapVisuals.enter(m);
            m.gameRenderer.setRenderHand(false);
            m.options.setCameraType(CameraType.FIRST_PERSON);
            m.setCameraEntity(eye);
            send(SettlementMod.STATUS,BlockPos.ZERO,BlockPos.ZERO);
        }
        @Override protected void init(){
            String term=search==null?"":search.getValue();
            search=new SearchBox(font,cx()+8,cy()+17,cw()-16,16,tr("craft_search"));
            search.setMaxLength(48);search.setValue(term);search.setResponder(t->filter());addRenderableWidget(search);
            arrangeSearch();search.setFocused(false);
        }
        boolean searching(){return mode==CRAFT||mode==ITEM_RULE||mode==FACTIONS&&renameFaction;}
        void arrangeSearch(){
            if(search==null)return;
            search.setX(renameFaction&&mode==FACTIONS?wx()+6:cx()+8);
            search.y=renameFaction&&mode==FACTIONS?wy()+19:cy()+17;
            search.setWidth(renameFaction&&mode==FACTIONS?ww()-52:cw()-16);search.setVisible(searching());
        }
        void openBlocks(){BuildQuickMenu.open(this,kind->{setMode(BUILD,"choose");style=kind;},this::openAllBlocks);}
        void openAllBlocks(){
            if(!CreativeBlueprintPicker.open(this,kind->{setMode(BUILD,"choose");style=kind;})){
                notice=tr("sw_picker_unavailable");noticeUntil=mc.level.getGameTime()+70;
            }
        }
        void catalog(){
            catalog=Crafting.catalog(mc.level,stationKind).stream()
                .sorted(java.util.Comparator.comparing(i->i.getDescription().getString(),String.CASE_INSENSITIVE_ORDER)).toList();
            filter();
        }
        void filter(){
            offset=0;String q=search.getValue().trim().toLowerCase(java.util.Locale.ROOT).replace('ё','е');
            filtered=catalog.stream().filter(i->i.getDescription().getString().toLowerCase(java.util.Locale.ROOT).replace('ё','е').contains(q)
                ||Registry.ITEM.getKey(i).toString().contains(q)).toList();
        }
        int cw(){return Math.min(208,width-12);}
        int cx(){return width-cw()-7;}
        int cy(){return dockY(163);}
        int columns(){return Math.max(1,(cw()-16)/20);}
        int countShown(){return 2*columns();}
        boolean craftPanel(double x,double y){return x>=cx()&&x<cx()+cw()&&y>=cy()&&y<cy()+163;}
        void craft(int op,BlockPos at,int key,int count){
            if(mc.getConnection()!=null)SettlementMod.WIRE.sendToServer(new SettlementMod.CraftOrder(op,at,key,count));
        }
        @Override public boolean isPauseScreen(){return false;}
        @Override public void removed(){
            if(BuildQuickMenu.isTransitionFrom(this)||CreativeBlueprintPicker.isTransitionFrom(this)||ChestCamera.holds(this))return;
            SliceState.camera=false;
            MapVisuals.exit(mc);
            clearSlice();
            mc.gameRenderer.setRenderHand(true);
            if(mc.getCameraEntity()==eye)mc.setCameraEntity(mc.player);
            mc.options.setCameraType(original);
        }
        void snapshotEye(){eye.setOldPosAndRot();eye.yHeadRotO=eye.getYHeadRot();eye.yBodyRotO=eye.getYRot();}
        static Vec3 forward(float yaw,float pitch){return Vec3.directionFromRotation(pitch,yaw);}
        void positionCamera(){
            long now=System.nanoTime();double dt=Math.min(.05,Math.max(0,(now-cameraFrame)*1e-9));
            float alpha=(float)(1-Math.exp(-20*dt));
            boolean firstFrame=renderPivot==null;
            cameraFrame=now;
            if(firstFrame){renderPivot=pivot;renderYaw=yaw;renderPitch=pitch;renderZoom=zoom;}
            else {
                renderPivot=renderPivot.lerp(pivot,alpha);
                renderYaw+=Mth.wrapDegrees(yaw-renderYaw)*alpha;
                renderPitch=Mth.lerp(alpha,renderPitch,pitch);
                renderZoom=Mth.lerp(alpha,renderZoom,zoom);
            }
            Vec3 focus=renderPivot.add(0,.45,0);
            Vec3 at=focus.subtract(forward(renderYaw,renderPitch).scale(renderZoom));
            double y=at.y;
            if(mc.level!=null&&mc.level.hasChunkAt(new BlockPos(at))){
                int surface=mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,Mth.floor(at.x),Mth.floor(at.z));
                y=Math.max(y,surface+1.4);
            }
            renderY=firstFrame?y:Mth.lerp(alpha,renderY,y);
            eye.setPos(at.x,renderY-eye.getEyeHeight(),at.z);
            eye.setYRot(renderYaw);eye.setYHeadRot(renderYaw);eye.setYBodyRot(renderYaw);eye.setXRot(renderPitch);
            // The camera is already smoothed at frame rate; don't interpolate the pose again on the game tick clock.
            snapshotEye();
        }
        boolean held(int key){return !(searching()&&search!=null&&search.isFocused()) && InputConstants.isKeyDown(mc.getWindow().getWindow(),key);}
        @Override public void tick(){
            var p=mc.player;
            if(p==null||mc.level!=eye.level||!p.isAlive()||mc.getCameraEntity()!=eye){onClose();return;}
            if(searching())search.tick();
            if(held(GLFW.GLFW_KEY_Q))yaw-=3.75f;
            if(held(GLFW.GLFW_KEY_E))yaw+=3.75f;
            if(held(GLFW.GLFW_KEY_UP))pitch=Mth.clamp(pitch+.9f,38,76);
            if(held(GLFW.GLFW_KEY_DOWN))pitch=Mth.clamp(pitch-.9f,38,76);
            double x=(held(GLFW.GLFW_KEY_D)?1:0)-(held(GLFW.GLFW_KEY_A)?1:0);
            double z=(held(GLFW.GLFW_KEY_W)?1:0)-(held(GLFW.GLFW_KEY_S)?1:0);
            float a=(float)Math.toRadians(yaw);
            Vec3 delta=new Vec3(-Math.cos(a)*x-Math.sin(a)*z,0,-Math.sin(a)*x+Math.cos(a)*z);
            double mx=guiX(),my=guiY();
            if(!selecting&&!rotating&&!withinUI(mx,my)&&mx>=0&&my>=0&&mx<width&&my<height){
                double edgeX=mx<9?-1:mx>=width-9?1:0, edgeY=my<9?1:my>=height-9?-1:0;
                delta=delta.add(-Math.cos(a)*edgeX-Math.sin(a)*edgeY,0,-Math.sin(a)*edgeX+Math.cos(a)*edgeY);
            }
            if(delta.lengthSqr()>1)delta=delta.normalize();
            float meters=(float)Math.max(.35,zoom*.027);
            var wanted=pivot.add(delta.scale(meters)).add(0,(held(GLFW.GLFW_KEY_R)? .65:0)-(held(GLFW.GLFW_KEY_F)? .65:0),0);
            int pan=SettlementMod.ClientMessage.layout.chunks()*8+16;
            pivot=new Vec3(Mth.clamp(wanted.x,p.getX()-pan,p.getX()+pan),
                Mth.clamp(wanted.y,p.getY()-32,p.getY()+28),Mth.clamp(wanted.z,p.getZ()-pan,p.getZ()+pan));
            if(slice && SettlementMod.ClientMessage.layout.bell()!=null&&SliceState.view==null)refreshSlice();
            var latest=SettlementMod.ClientMessage.text;
            if(latest!=notice){notice=latest;noticeUntil=mc.level.getGameTime()+85;}
            MapVisuals.sync(mc);
            if(stockVisible()&&mc.level.getGameTime()>lastStockPoll+100){StockSummary.request();lastStockPoll=mc.level.getGameTime();}
            if(residentCardOpen()&&railSelected.size()==1&&mc.level.getGameTime()>=lastCardPoll+35)requestResidentCard();
            if(lastStatus+((dataTab()||mode==BUILD||mode==CRAFT||mode==WORK||mode==ZONES||mode==ZONE_EDIT||mode==ITEM_RULE||mode==DEMO||inspection()||mousePlan!=null)?35:120)<mc.level.getGameTime())send(SettlementMod.STATUS,BlockPos.ZERO,BlockPos.ZERO);
        }
        @Override public boolean mouseScrolled(double x,double y,double d){
            if(railVisible()&&residentRailBox().has(x,y)){
                railOffset=Mth.clamp(railOffset+(d<0?1:-1),0,Math.max(0,SettlementMod.ClientMessage.work.residents().size()-railRows()));return true;
            }
            if(residentCardOpen()&&residentCardBox().has(x,y))return true;
            if(stockVisible()&&stockBox().has(x,y)){stockScroll=Math.min(stockWindow().maxScroll(),Math.max(0,stockScroll+(d<0?1:-1)));return true;}
            if(dataTab()&&workPanel(x,y)){
                int step=d<0?1:-1;
                if(mode==FACTIONS)factionOffset=Math.max(0,factionOffset+step);
                else if(mode==CHOICES&&choiceField>=0)choiceOffset=Mth.clamp(choiceOffset+step*Math.max(1,(ww()-10)/20),0,Math.max(0,choiceOptions.size()-1));
                else rowOffset=Mth.clamp(rowOffset+step,0,Math.max(0,SettlementMod.ClientMessage.work.residents().size()-rowsShown()));
                return true;
            }
            if(mode==ITEM_RULE&&craftPanel(x,y)){offset=Mth.clamp(offset+(d<0?columns():-columns()),0,Math.max(0,((filtered.size()+columns()-1)/columns()-4)*columns()));return true;}
            if(mode==CRAFT&&craftPanel(x,y)){if(y>=cy()+103){queueScroll=Mth.clamp(queueScroll+(d<0?1:-1),0,Math.max(0,stationOrders().size()-4));return true;}offset=Mth.clamp(offset+(d<0?columns():-columns()),0,Math.max(0,((filtered.size()+columns()-1)/columns()-2)*columns()));return true;}
            if(inspection()&&inspectBox().has(x,y))return true;
            if(!withinUI(x,y))zoom=Mth.clamp(zoom-d*3.0,12,51);
            return true;
        }
        @Override public boolean keyPressed(int k,int s,int mods){
            if(OPEN.matches(k,s)){onClose();return true;}
            if(k==GLFW.GLFW_KEY_ESCAPE&&residentCardOpen()){railSelected.clear();return true;}
            if(k==GLFW.GLFW_KEY_ESCAPE&&(mode>=0||inspection()||contextBlock!=null)){
                back();return true;
            }
            if(searching()&&search.isFocused())return super.keyPressed(k,s,mods);
            if(k==GLFW.GLFW_KEY_ESCAPE&&personalResident>=0){personalResident=-1;return true;}
            if(k==GLFW.GLFW_KEY_V&&paintStart==null&&eraseStart==null&&isBedBrush()){rotateBed();return true;}
            return super.keyPressed(k,s,mods);
        }
        void back(){
            if(mode==BUILD&&style>=0){style=-1;paintStart=paintEnd=eraseStart=eraseEnd=null;return;}
            if(mode==ITEM_RULE){openZoneCard(zoneCard,zoneX,zoneY);return;}
            if(mode==ZONE_MARK||mode==FIELD||mode==MINE||mode==WARE_MARK||mode==PADDOCK||mode==ZONE_EDIT||mode==SettlementMod.FOREST){setMode(ZONES,"choose");return;}
            if(contextBlock!=null){contextBlock=null;return;}
            if(mode==SettlementMod.BELL||mode==SettlementMod.ADD||mode==SettlementMod.STOCK){setMode(SETUP,"choose");return;}
            if(inspection()&&mode==-1){clearSelection();return;}
            setMode(-1,"choose");
        }
        boolean dataTab(){return mode==WORK||mode==SCHEDULE||mode==CHOICES||mode==RESEARCH||mode==FACTIONS;}
        int ww(){return Math.min(mode==SCHEDULE?290:mode==WORK?303:mode==CHOICES?310:225,width-12);}
        int wx(){return (width-ww())/2;}
        int wy(){return width>=250?27:42;}
        int tableHead(){return mode==WORK?32:mode==SCHEDULE?36:36;}
        int rowsShown(){return Math.max(1,Math.min(6,(height-wy()-tableHead()-29)/15));}
        int workHeight(){return Math.min(Math.max(53,height-wy()-29),
            mode==RESEARCH?45:mode==FACTIONS?107:mode==CHOICES&&choiceField>=0?115:
            Math.max(54,tableHead()+6+15*Math.max(1,Math.min(rowsShown(),SettlementMod.ClientMessage.work.residents().size()))));}
        int rowStart(int count){return Mth.clamp(rowOffset,0,Math.max(0,count-rowsShown()));}
        int clockStart(){return wx()+Math.min(52,ww()/5);}
        int clockCell(){return Math.max(1,(wx()+ww()-34-clockStart())/24);}
        void tab(int next){
            if(mode==next){back();return;}
            rowOffset=factionOffset=0;strokeRow=choiceField=-1;renameFaction=false;
            setMode(next,"choose");
            if(next==FACTIONS)SettlementFactions.request();
            send(SettlementMod.STATUS,BlockPos.ZERO,BlockPos.ZERO);
        }
        boolean zoneMarking(){return mode==ZONE_MARK||mode==FIELD||mode==MINE||mode==WARE_MARK||mode==PADDOCK||mode==SettlementMod.FOREST;}
        boolean markMode(){return zoneMarking();}
        boolean worldTool(){return mode>=0&&mode<=3||markMode()||mode==TABLE;}
        boolean workPanel(double x,double y){return new Rect(wx(),wy(),ww(),workHeight()).has(x,y);}
        void sendWork(int op,int kind,int value,BlockPos a,BlockPos b){
            if(mc.getConnection()!=null)SettlementMod.WIRE.sendToServer(new SettlementMod.WorkOrder(op,kind,value,a,b));
        }
        void openGuide(){
            var parent=this;boolean sliced=parent.slice;int layer=parent.editHeight;
            var guide=new net.minecraft.client.gui.screens.inventory.BookViewScreen(
                new net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess(){
                    @Override public int getPageCount(){return 14;}
                    @Override public net.minecraft.network.chat.FormattedText getPageRaw(int page){return tr("guide_page"+page);}
                }){
                @Override public boolean isPauseScreen(){return false;}
                @Override protected void closeScreen(){onClose();}
                @Override protected void createMenuControls(){
                    addRenderableWidget(new net.minecraft.client.gui.components.Button(width/2-100,196,200,20,
                        Component.translatable("gui.done"),button->onClose()));
                }
                @Override public void onClose(){
                    if(mc.level==null||mc.player==null||!mc.player.isAlive()){mc.setScreen(null);return;}
                    var board=new Board(mc);board.pivot=parent.pivot;board.yaw=parent.yaw;board.pitch=parent.pitch;board.zoom=parent.zoom;
                    board.renderPivot=null;board.positionCamera();board.snapshotEye();
                    if(sliced){board.slice=true;board.editHeight=layer;}
                    mc.setScreen(board);
                }
            };
            mc.setScreen(guide);
        }
        void openCraft(BlockPos at){
            var kind=Crafting.Station.at(mc.level,at);if(kind==null)return;
            setMode(CRAFT,"craft_short");orderStation=at;stationKind=kind;
            selectedItem=Items.AIR;amount=1;queueScroll=0;search.setValue("");catalog();
            send(SettlementMod.STATUS,BlockPos.ZERO,BlockPos.ZERO);
        }
        private void setMode(int m,String t){if(mode!=m){strokeRow=choiceField=-1;renameFaction=false;}clearSelection();contextBlock=null;selecting=false;paintStart=paintEnd=eraseStart=eraseEnd=demoStart=demoEnd=null;markingDemo=false;mode=m;tip=t;first=null;style=-1;if(search!=null){search.setFocused(false);arrangeSearch();}}
        void send(int opcode,BlockPos a,BlockPos b){
            if(mc.getConnection()==null)return;
            if(opcode==SettlementMod.STATUS)lastStatus=mc.level!=null?mc.level.getGameTime():0;
            SettlementMod.WIRE.sendToServer(new SettlementMod.Order(opcode,a,b));
        }
        private void order(int action,BlockPos p,int kind){
            if(mc.getConnection()!=null)SettlementMod.WIRE.sendToServer(new SettlementMod.BuildOrder(action,p,kind,0));
        }
        int dockY(int panel){return Math.max(27,Math.min(33,height-panel-34));}
        Rect setupBox(){int w=Math.min(128,width-12),h=mc.player.isCreative()?112:62;return new Rect(width-w-6,dockY(h),w,h);}
        static final WorkZones.Kind[] DOCK_ZONES={WorkZones.Kind.WILD_FOREST,WorkZones.Kind.TREE_FARM,WorkZones.Kind.HUNT,
            WorkZones.Kind.FORAGE,WorkZones.Kind.FISH,WorkZones.Kind.MINE,WorkZones.Kind.FIELD,WorkZones.Kind.PADDOCK};
        int dockStep(){return Math.max(12,Math.min(18,(width-17)/10));}
        int dockLeft(){return width-6-5*dockStep();}
        int dockBase(){return width>=300?height-24:height-27-dockStep();}
        Rect dockCell(int i){return new Rect(dockLeft()+(i%5)*dockStep(),dockBase()-(i<5?dockStep():0),dockStep()-1,dockStep()-1);}
        Rect zonesBox(){return new Rect(dockLeft()-2,dockBase()-dockStep()-2,5*dockStep()+4,2*dockStep()+4);}
        boolean combatControls(){
            return !selectedPeople.isEmpty()&&(SettlementMod.ClientMessage.work.wartime()||selectedPeople.stream()
                .anyMatch(id->mc.level.getEntity(id) instanceof Worker w&&w.drafted()));
        }
        Rect inspectBox(){
            if(inspectedPlan()!=null)return new Rect(Mth.clamp(projectX,5,Math.max(5,width-87)),Mth.clamp(projectY,29,Math.max(29,height-29)),82,23);
            boolean lone=selectedPeople.size()==1;
            int w=Math.min(lone?134:143,width-10),h=(lone?29:19)+(combatControls()?(lone?67:51):0);
            int x=peopleX+8,y=peopleY+8;
            if(x+w>width-5)x=peopleX-w-8;
            if(y+h>height-28)y=peopleY-h-8;
            return new Rect(Mth.clamp(x,5,Math.max(5,width-w-5)),Mth.clamp(y,25,Math.max(25,height-h-26)),w,h);
        }
        Rect buildButton(){return new Rect(6,height-24,18,18);}
        Rect demoButton(){return dockCell(9);}
        Rect bedRotateButton(){return new Rect(27,height-24,18,18);}
        Rect demoPanel(){
            int w=Math.min(167,width-12),h=42;
            return new Rect(width-w-6,Math.max(1,zonesBox().y-4-h),w,h);
        }
        void toggleDemolition(){
            setMode(mode==DEMO?-1:DEMO,"choose");
            if(mode==DEMO)send(SettlementMod.STATUS,BlockPos.ZERO,BlockPos.ZERO);
        }
        Rect toolBanner(){return new Rect(7,34,Math.min(width-14,Math.max(110,font.width(tr(tip))+27)),18);}
        boolean panelAt(double x,double y){
            return residentCardOpen()&&residentCardBox().has(x,y)||railVisible()&&residentRailBox().has(x,y)||stockVisible()&&stockBox().has(x,y)||mode==CRAFT&&craftPanel(x,y)||dataTab()&&workPanel(x,y)
                ||mode==SETUP&&setupBox().has(x,y)||zonesBox().has(x,y)||mode==ZONE_EDIT&&zoneCardBox().has(x,y)||mode==ITEM_RULE&&craftPanel(x,y)||inspection()&&inspectBox().has(x,y)
                ||mode==DEMO&&demoPanel().has(x,y)||mode==ZONE_MARK&&markPanel().has(x,y)||worldTool()&&toolBanner().has(x,y);
        }
        boolean withinUI(double x,double y){
            return panelAt(x,y)||buildButton().has(x,y)||demoButton().has(x,y)
                ||hud.stream().anyMatch(c->c.box.has(x,y));
        }
        @Override public boolean mouseClicked(double x,double y,int button){
            if(button==2){if(!withinUI(x,y))rotating=true;return true;}
            if(button==1){
                if(mode==WORK&&changePriority(x,y,false))return true;
                if(withinUI(x,y))return true;
                if(mode==BUILD){
                    if(mousePlan!=null&&!mousePlan.active()&&mouseCell!=null)eraseStart=eraseEnd=mouseCell.at();
                    return true;
                }
                if(mode==DEMO){
                    if(!markingDemo&&pick!=null&&!SettlementMod.ClientMessage.demolition.active())demolition(3,pick,pick);
                    demoStart=demoEnd=null;markingDemo=false;return true;
                }
                if(combatControls()&&selectMode()&&combatTarget!=null&&combatTarget.isAlive()
                    &&Math.hypot(x-combatMouseX,y-combatMouseY)<=3){
                    defense(3,combatTarget.getId(),combatTarget.blockPosition(),List.copyOf(selectedPeople));
                    return true;
                }
                if(pick!=null&&Stocks.isStorage(mc.level.getBlockState(pick)))return true;
                if(combatControls()&&selectMode()){
                    if(pick==null)return true;
                    var at=markedSoil(pick);
                    var bell=SettlementMod.ClientMessage.layout.bell();
                    if(bell!=null&&new SettlementData.Village(bell,SettlementMod.ClientMessage.layout.chunks()).contains(at)){
                        defense(1,formation|(fastFormation?4:0),at,List.copyOf(selectedPeople));
                        formationAt=at;formationFlashUntil=mc.level.getGameTime()+28;
                    }
                    return true;
                }
                if(selectMode()){
                    if(pick!=null&&(mc.level.getBlockState(pick).is(net.minecraft.world.level.block.Blocks.BELL)||Crafting.Station.at(mc.level,pick)==Crafting.Station.TABLE)){
                        clearSelection();contextBlock=pick.immutable();
                        contextX=Mth.clamp((int)x+5,3,Math.max(3,width-149));
                        contextY=Mth.clamp((int)y+5,26,Math.max(26,height-28));
                    }else{contextBlock=null;inspect(x,y);}
                    return true;
                }
                back();return true;
            }
            if(button!=0)return true;
            if(mode==FACTIONS&&renameFaction&&workPanel(x,y)&&y>=wy()+19&&y<wy()+35&&x<wx()+ww()-45){
                super.mouseClicked(x,y,button);return true;
            }
            // Pinned tool buttons must keep priority over floating context panels.
            if(demoButton().has(x,y)){toggleDemolition();return true;}
            if(zoneDockClick(x,y))return true;
            if(mode==WORK&&changePriority(x,y,true))return true;
            for(int i=hud.size()-1;i>=0;i--){var control=hud.get(i);if(control.box.has(x,y)){if(control.enabled)control.run.run();return true;}}
            if(mode==ITEM_RULE&&craftPanel(x,y)){
                if(y>=cy()+17&&y<cy()+34){super.mouseClicked(x,y,button);return true;}
                search.setFocused(false);return true;
            }
            if(mode==CRAFT&&craftPanel(x,y)){
                if(y>=cy()+17&&y<cy()+34){super.mouseClicked(x,y,button);return true;}
                search.setFocused(false);
                int dx=(int)x-cx(),dy=(int)y-cy();
                if(dy>=38&&dy<78&&dx>=8&&dx<8+columns()*20){
                    int i=offset+((dy-38)/20)*columns()+(dx-8)/20;
                    if(i<filtered.size())selectedItem=filtered.get(i);
                }else if(dy>=114&&dy<158&&dx>cw()-23){
                    var rows=stationOrders();
                    int i=(dy-114)/11+Math.min(queueScroll,Math.max(0,rows.size()-4));
                    if(i<rows.size())craft(3,orderStation,rows.get(i).id(),0);
                }
                return true;
            }
            if(withinUI(x,y))return true;
            if(mode==BUILD&&style>=0){
                if(buildPick!=null&&validPlacement(buildPick)){paintStart=paintEnd=buildPick;}
                return true;
            }
            if(mode==DEMO){
                if(pick!=null&&SettlementMod.ClientMessage.layout.bell()!=null&&!SettlementMod.ClientMessage.demolition.active()){
                    demoStart=demoEnd=pick;markingDemo=true;
                }
                return true;
            }
            if(personalResident>=0){
                int worker=personalResident;personalResident=-1;
                if(pick!=null&&Stocks.isStorage(mc.level.getBlockState(pick)))
                    sendWork(14,0,0,new BlockPos(worker,0,0),pick);
                return true;
            }
            if(mode==SETUP||mode==WORK||mode==CRAFT||mode==FIELD_EDIT||mode==ZONE_EDIT)setMode(-1,"choose");
            if(selectMode()){
                pressedPlan=mode!=SettlementMod.STOCK&&mousePlan!=null&&mouseCell!=null?mousePlan.id():-1;
                pressedCell=pressedPlan>=0?mouseCell.at():null;
                pressedChest=pick!=null&&Stocks.isStorage(mc.level.getBlockState(pick))?pick.immutable():null;
                pressedStation=mode!=SettlementMod.STOCK&&Crafting.Station.at(mc.level,pick)!=null?pick.immutable():null;
                if((mode==ZONES||mode==-1)&&single(x,y)==null){
                    zoneChoices=zoneHits(pick);
                    if(zoneChoices.isEmpty()&&hoverZone!=null)zoneChoices=List.of(hoverZone);
                    pressedZone=zoneChoices.isEmpty()?null:zoneChoices.get(0);
                }else if(pick!=null&&single(x,y)==null){
                    zoneChoices=zoneHits(pick).stream().filter(z->z.kind==2).toList();
                    pressedZone=zoneChoices.isEmpty()?null:zoneChoices.get(0);
                }else pressedZone=null;
                contextBlock=null;
                selecting=true;dragX=mouseX=x;dragY=mouseY=y;return true;
            }
            if(mode==ZONE_MARK){
                if(pick!=null&&markKind!=null){
                    var at=markKind==WorkZones.Kind.MINE?pick:markedSoil(pick);
                    if(first==null){first=at.immutable();tip="sw48_mark_second";}
                    else{
                        int setting=switch(markKind){case TREE_FARM->markSpecies;case FIELD->markCrop;case MINE->markDepth;default->0;};
                        sendArea(0,0,markKind.ordinal(),first,atY(at,first.getY()),setting,markKind==WorkZones.Kind.MINE?markPattern:0);
                        setMode(ZONES,"choose");
                    }
                }
                return true;
            }
            if(mode==WARE_MARK||mode==PADDOCK){
                if(pick!=null){BlockPos at=markedSoil(pick);
                    if(first==null){first=at;tip="second";}
                    else{at=atY(at,first.getY());if(mode==WARE_MARK)warehouse(0,0,0,0,first,at);else sendWork(10,0,0,first,at);setMode(ZONES,"choose");}
                }
                return true;
            }
            if(mode==FIELD){
                if(pick!=null){
                    var soil=markedSoil(pick);
                    if(first==null){first=soil;tip="field_second";}
                    else{sendWork(1,fieldCrop,0,first,atY(soil,first.getY()));setMode(ZONES,"choose");}
                }
                return true;
            }
            if(mode==MINE){
                if(pick!=null){
                    if(first==null){first=pick;tip="mine_second";}
                    else{sendWork(3,0,0,first,atY(pick,first.getY()));setMode(ZONES,"choose");}
                }
                return true;
            }

            if(mode<0||mode>3||pick==null)return true;
            if(mode==SettlementMod.FOREST && first==null){first=pick;tip="second";return true;}
            send(mode,mode==SettlementMod.FOREST?first:pick,mode==SettlementMod.FOREST?atY(pick,first.getY()):pick);
            if(mode==SettlementMod.FOREST)setMode(ZONES,"choose");else if(mode==SettlementMod.BELL)setMode(SETUP,"choose");
            return true;
        }
        @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
            if(button==0&&strokeRow>=0&&mode==SCHEDULE){
                strokeEnd=Mth.clamp(((int)x-clockStart())/clockCell(),0,23);return true;
            }
            if(button==2&&rotating){yaw+=(float)dx*.75f;pitch=Mth.clamp(pitch+(float)dy*.6f,38,76);return true;}
            if(button==0&&selecting){mouseX=x;mouseY=y;return true;}
            return super.mouseDragged(x,y,button,dx,dy);
        }
        @Override public boolean mouseReleased(double x,double y,int button){
            if(button==2){rotating=false;return true;}
            if(button==0&&strokeRow>=0){
                sendWork(17,strokeFirst,brush,new BlockPos(strokeRow,0,0),new BlockPos(strokeEnd,0,0));
                strokeRow=-1;return true;
            }
            if(button==1&&eraseStart!=null){
                if(!withinUI(x,y)){
                    updateEraseEnd();
                    var line=paintLine(eraseStart,eraseEnd);
                    if(!line.isEmpty())SettlementMod.WIRE.sendToServer(new SettlementMod.BuildEraseLine(line.get(0),line.get(line.size()-1)));
                }
                eraseStart=eraseEnd=null;return true;
            }
            if(button==0&&paintStart!=null){
                if(!withinUI(x,y)){if(buildPick!=null)paintEnd=buildPick;submitPaint();}
                paintStart=paintEnd=null;return true;
            }
            if(button==0&&markingDemo){
                markingDemo=false;
                if(!withinUI(x,y)&&demoStart!=null&&demoEnd!=null){if(pick!=null)demoEnd=pick;demolition(0,demoStart,demoEnd);}
                demoStart=demoEnd=null;return true;
            }
            if(button==0&&selecting){
                selecting=false;
                if(pressedChest==null&&pressedZone!=null&&(mode==ZONES||pressedPlan<0)&&Math.hypot(x-dragX,y-dragY)<4){
                    var zone=pressedZone;pressedZone=null;openZoneCard(zone,(int)x,(int)y);return true;
                }
                pressedZone=null;
                if(pressedChest!=null&&Math.hypot(x-dragX,y-dragY)<4){
                    var at=pressedChest;pressedChest=null;openChest(at);return true;
                }
                pressedChest=null;
                if(pressedStation!=null&&Math.hypot(x-dragX,y-dragY)<4){
                    var at=pressedStation;pressedStation=null;pressedPlan=-1;pressedCell=null;openCraft(at);return true;
                }
                pressedStation=null;
                if(pressedPlan>=0&&Math.hypot(x-dragX,y-dragY)<4){
                    clearSelection();menuPlan=pressedPlan;menuCell=pressedCell;projectX=(int)x+8;projectY=(int)y+7;
                }else boxSelect(x,y);
                pressedPlan=-1;pressedCell=null;
                if(mode==SettlementMod.STOCK&&(!selectedChests.isEmpty()||!selectedPeople.isEmpty())){
                    mode=-1;tip="choose";
                }
                return true;
            }
            return super.mouseReleased(x,y,button);
        }
        static List<BlockPos> paintLine(BlockPos from,BlockPos to){
            if(from==null||to==null)return List.of();
            int dx=to.getX()-from.getX(), dy=to.getY()-from.getY(), dz=to.getZ()-from.getZ();
            Direction.Axis axis=Math.abs(dx)>=Math.abs(dz)?Direction.Axis.X:Direction.Axis.Z;
            if(dx==0&&dz==0)axis=Direction.Axis.Y;
            int delta=axis.choose(dx,dy,dz), step=Integer.signum(delta);
            var positions=new ArrayList<BlockPos>();
            for(int i=0;i<=Math.min(47,Math.abs(delta));i++)positions.add(from.relative(axis,i*step));
            return positions;
        }
        void updateEraseEnd(){
            if(eraseStart==null)return;
            if(mouseCell!=null&&mousePlan!=null&&!mousePlan.active())eraseEnd=mouseCell.at();
            else if(pick!=null)eraseEnd=atY(pick,eraseStart.getY());
        }
        static BlockPos atY(BlockPos at,int y){return new BlockPos(at.getX(),y,at.getZ());}
        void zoneSetting(int op,int value){SettlementMod.WIRE.sendToServer(new SettlementMod.ZoneSettings(op,value));}
        boolean isBedBrush(){return mode==BUILD&&Blueprints.validType(style)&&Blueprints.bedMate(BlockPos.ZERO,style)!=null;}
        void rotateBed(){
            if(!isBedBrush())return;
            var direction=Blueprints.state(style).getValue(net.minecraft.world.level.block.BedBlock.FACING);
            style=Blueprints.orientedBed(style,direction.getClockWise());
        }
        boolean validPaint(List<BlockPos> line,int kind){
            var used=new java.util.HashSet<BlockPos>();
            for(var at:line){
                if(!used.add(at)||SliceState.hides(at)||!validPlacement(at))return false;
                var mate=Blueprints.bedMate(at,kind);
                if(mate!=null&&(!used.add(mate)||SliceState.hides(mate)||!validPlacement(mate)))return false;
            }
            return !line.isEmpty();
        }
        void submitPaint(){
            var line=paintLine(paintStart,paintEnd);
            if(validPaint(line,style))SettlementMod.WIRE.sendToServer(new SettlementMod.BuildLine(line.get(0),line.get(line.size()-1),style));
        }
        void defense(int op,int value,BlockPos at,List<Integer> workers){
            if(!workers.isEmpty())SettlementMod.WIRE.sendToServer(new SettlementMod.DefenseOrder(op,value,at,workers));
        }
        void openChest(BlockPos at){
            ChestCamera.request(this);
            SettlementMod.WIRE.sendToServer(new SettlementMod.ChestOpen(at));
        }
        void demolition(int op,BlockPos a,BlockPos b){SettlementMod.WIRE.sendToServer(new SettlementMod.DemolitionOrder(op,a,b));}
        void warehouse(int op,int id,int key,int value,BlockPos a,BlockPos b){SettlementMod.WIRE.sendToServer(new SettlementMod.WarehouseOrder(op,id,key,value,a,b));}
        void warehouse(int op,int id,int key,int value){warehouse(op,id,key,value,BlockPos.ZERO,BlockPos.ZERO);}
        List<ZoneRef> zoneRefs(){
            var out=new ArrayList<ZoneRef>();
            var lay=SettlementMod.ClientMessage.layout;
            var work=SettlementMod.ClientMessage.work;
            if(lay.low()!=null&&lay.high()!=null)out.add(new ZoneRef(0,0,lay.low(),lay.high()));
            if(work.mine()!=null)out.add(new ZoneRef(1,0,work.mine().low(),work.mine().high()));
            if(work.field()!=null)out.add(new ZoneRef(2,0,work.field().low(),work.field().high()));
            for(var w: SettlementMod.ClientMessage.warehouses)out.add(new ZoneRef(3,w.id(),w.low(),w.high()));
            if(work.paddock()!=null)out.add(new ZoneRef(4,0,work.paddock().low(),work.paddock().high()));
            for(var area:SettlementMod.ClientMessage.areas)out.add(new ZoneRef(uiKind(area.kind()),area.id(),area.low(),area.high()));
            return out;
        }
        static int uiKind(WorkZones.Kind k){return switch(k){
            case WILD_FOREST->0;case MINE->1;case FIELD->2;case PADDOCK->4;case TREE_FARM->5;case HUNT->6;case FISH->7;case FORAGE->8;
        };}
        WorkZones.Area managed(ZoneRef ref){
            if(ref==null||ref.id<=0||ref.kind==3)return null;
            return SettlementMod.ClientMessage.areas.stream().filter(z->z.id()==ref.id&&uiKind(z.kind())==ref.kind).findFirst().orElse(null);
        }
        void sendArea(int op,int id,int kind,BlockPos a,BlockPos b,int opt,long settings){
            if(mc.getConnection()!=null)SettlementMod.WIRE.sendToServer(new SettlementMod.AreaOrder(op,id,kind,a,b,opt,settings));
        }
        void beginMark(WorkZones.Kind kind){setMode(ZONE_MARK,"sw48_mark_first");markKind=kind;}
        Rect markPanel(){int h=markKind==WorkZones.Kind.MINE?39:markKind==WorkZones.Kind.TREE_FARM?37:0;
            return new Rect(width-112,Math.max(28,zonesBox().y-3-h),106,h);}
        void drawMark(PoseStack p,int x,int y,List<Component> h){
            if(markKind!=WorkZones.Kind.MINE&&markKind!=WorkZones.Kind.TREE_FARM)return;
            var z=markPanel();backdrop(p,z);
            if(markKind==WorkZones.Kind.MINE){
                drawMineSetting(p,x,y,h,z.x,z.y+1,z.w,markDepth,n->markDepth=n);
                button(p,x,y,h,z.x+3,z.y+19,z.w-6,16,"sw_mine_pattern_"+markPattern,false,true,()->markPattern=(markPattern+1)%MinePatterns.Mode.values().length);
            }else{
                label(p,tr("sw48_zone_treefarm"),z.x+4,z.y+4,z.w-8,0xffe6edf2);
                drawSpecies(p,x,y,h,z.x+3,z.y+16,markSpecies,i->markSpecies=i);
            }
        }
        void drawSpecies(PoseStack p,int x,int y,List<Component> h,int bx,int by,int selected,java.util.function.IntConsumer action){
            var species=TreeFarmJob.Species.values();
            for(int i=0;i<species.length;i++){
                final int k=i;var item=species[i].sapling();var r=new Rect(bx+i*16,by,16,16);
                control(p,x,y,h,r,null,item,i==selected,true,()->action.accept(k));
                if(r.has(x,y)&&species[i].footprint()>1)h.add(tr("sw48_dark_oak"));
            }
        }
        static int anchorY(ZoneRef z){return z.kind==1?z.high.getY():z.low.getY();}
        List<ZoneRef> zoneHits(BlockPos p){
            if(p==null)return List.of();
            var base=markedSoil(p);
            var zones=zoneRefs();
            var hit=new ArrayList<ZoneRef>();
            for(int i=zones.size()-1;i>=0;i--){
                var z=zones.get(i);
                boolean withinFootprint=p.getX()>=z.low.getX()&&p.getX()<=z.high.getX()&&p.getZ()>=z.low.getZ()&&p.getZ()<=z.high.getZ();
                if(mode==ZONES?withinFootprint:z.contains(base)||z.contains(p))hit.add(z);
            }
            hit.sort(java.util.Comparator.comparingInt(z->Math.abs(base.getY()-anchorY(z))));
            return List.copyOf(hit);
        }
        ZoneRef currentZone(ZoneRef ref){
            if(ref==null)return null;
            return zoneRefs().stream().filter(z->z.kind==ref.kind&&z.id==ref.id).findFirst().orElse(null);
        }
        void openZoneCard(ZoneRef z,int x,int y){
            setMode(ZONE_EDIT,"choose");zoneCard=z;zoneConfirm=false;zoneX=x;zoneY=y;
            send(SettlementMod.STATUS,BlockPos.ZERO,BlockPos.ZERO);
        }
        Rect zoneCardBox(){
            int w=zoneCard!=null&&(zoneCard.kind==3||zoneCard.kind==4)?173:108,h=zoneCard!=null&&zoneCard.kind==3?140:zoneCard!=null&&zoneCard.kind==4?105:zoneCard!=null&&zoneCard.kind==2?72:zoneCard!=null&&zoneCard.kind==1?53:(zoneCard.kind==5||zoneCard.kind==8)?57:36;
            var area=managed(zoneCard);
            if(area!=null&&WorkZones.supportsThreshold(area.kind()))h+=19;
            return new Rect(Mth.clamp(zoneX+8,6,Math.max(6,width-w-6)),Mth.clamp(zoneY+8,28,Math.max(28,height-h-33)),w,h);
        }
        Warehouse.Zone currentWarehouse(){
            if(zoneCard==null||zoneCard.kind!=3)return null;
            return SettlementMod.ClientMessage.warehouses.stream().filter(z->z.id()==zoneCard.id).findFirst().orElse(null);
        }
        void removeZone(){
            var z=currentZone(zoneCard);if(z==null)return;
            var modern=managed(z);
            if(modern!=null){sendArea(1,modern.id(),0,BlockPos.ZERO,BlockPos.ZERO,0,0);setMode(ZONES,"choose");return;}
            switch(z.kind){
                case 0 -> sendWork(9,0,0,z.low,z.low);
                case 1 -> sendWork(4,0,0,z.low,z.low);
                case 2 -> sendWork(2,0,0,z.low,z.low);
                case 3 -> warehouse(1,z.id,0,0);
                case 4 -> sendWork(11,0,0,z.low,z.low);
            }
            setMode(ZONES,"choose");
        }
        Target projectTarget(RenderLevelStageEvent ev,Vec3 at,BlockPos pos,int id){
            var cam=ev.getCamera();var delta=at.subtract(cam.getPosition());var look=cam.getLookVector();var up=cam.getUpVector();var left=cam.getLeftVector();
            double depth=delta.x*look.x()+delta.y*look.y()+delta.z*look.z();
            if(depth<1||depth>125)return null;
            var q=new Vector4f((float)-(delta.x*left.x()+delta.y*left.y()+delta.z*left.z()),(float)(delta.x*up.x()+delta.y*up.y()+delta.z*up.z()),(float)-depth,1);
            q.transform(ev.getProjectionMatrix());if(q.w()<=0)return null;
            double x=(q.x()/q.w()+1)*width*.5,y=(1-q.y()/q.w())*height*.5;
            if(x<0||x>=width||y<0||y>=height)return null;
            return new Target(pos,id,x,y,depth);
        }
        void collect(RenderLevelStageEvent ev){
            targets.clear();if(!selectMode())return;
            var bell=SettlementMod.ClientMessage.layout.bell();if(bell==null)return;
            var v=new SettlementData.Village(bell,SettlementMod.ClientMessage.layout.chunks());
            int firstX=v.minX()>>4,firstZ=v.minZ()>>4,size=v.chunks;
            for(int cx=firstX;cx<firstX+size;cx++)for(int cz=firstZ;cz<firstZ+size;cz++){
                var chunk=mc.level.getChunkSource().getChunkNow(cx,cz);if(chunk==null)continue;
                for(var e:chunk.getBlockEntities().entrySet()){
                    var pos=e.getKey();if(!Stocks.isStorage(chunk.getBlockState(pos))||SliceState.hides(pos))continue;
                    var point=Vec3.atCenterOf(pos).add(0,.12,0);var projected=projectTarget(ev,point,pos,-1);
                    if(projected!=null){var hit=pickRay(ev.getCamera().getPosition(),point.subtract(ev.getCamera().getPosition()).normalize());
                        if(hit.getType()==HitResult.Type.BLOCK&&hit.getBlockPos().equals(pos))targets.add(projected);}
                }
            }
            // Own residents come from the server's colony list. Their screen positions
            // remain selectable even when terrain hides them; this does not apply to chests, or any other entity.
            for(int id:SettlementMod.ClientMessage.colony.people().keySet())if(mc.level.getEntity(id) instanceof Worker w&&w.isAlive()){
                var point=w.getPosition(ev.getPartialTick()).add(0,.9,0);
                var projected=projectTarget(ev,point,null,id);
                if(projected!=null)targets.add(projected);
            }
        }
        net.minecraft.world.entity.Mob hostileOnRay(Vec3 from,Vec3 dir){
            Vec3 end=from.add(dir.scale(140));
            var hit=mc.level.clip(new ClipContext(from,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
            Vec3 limit=hit.getType()==HitResult.Type.BLOCK?hit.getLocation():end;
            var bounds=new AABB(from,limit).inflate(1);
            net.minecraft.world.entity.Mob nearest=null;double distance=from.distanceToSqr(limit);
            for(var mob:mc.level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class,bounds,m->m instanceof net.minecraft.world.entity.monster.Enemy
                &&m.isAlive()&&!m.isInvisible()&&!SliceState.hides(m.blockPosition()))){
                var mask=mob.getBoundingBox().inflate(.05).clip(from,limit);
                if(mask.isEmpty())continue;
                double next=from.distanceToSqr(mask.get());
                if(next<distance){nearest=mob;distance=next;}
            }
            return nearest;
        }
        void toggleSlice(){
            if(slice){clearSlice();return;}
            var at=SettlementMod.ClientMessage.layout.bell();
            if(at==null){notice=Component.translatable(SettlementMod.PREFIX+"no_bell");noticeUntil=mc.level.getGameTime()+70;return;}
            slice=true;editHeight=at.getY()+1;refreshSlice();
        }
        void heightStep(int amount){editHeight=Mth.clamp(editHeight+amount,mc.level.getMinBuildHeight(),mc.level.getMaxBuildHeight()-1);refreshSlice();}
        void refreshSlice(){
            var at=SettlementMod.ClientMessage.layout.bell();
            if(at==null){clearSlice();return;}
            var village=new SettlementData.Village(at,SettlementMod.ClientMessage.layout.chunks());
            var next=new SliceState.Slice(village.minX(),village.minZ(),editHeight,village.size());
            if(!next.equals(SliceState.view)){SliceState.view=next;mc.levelRenderer.allChanged();}
        }
        void clearSlice(){slice=false;if(SliceState.view!=null){SliceState.view=null;if(mc.level!=null)mc.levelRenderer.allChanged();}}
        net.minecraft.world.phys.BlockHitResult pickRay(Vec3 o,Vec3 d){
            Vec3 end=o.add(d.scale(140)),from=o;
            for(int tries=0;tries<140;tries++){
                var hit=mc.level.clip(new ClipContext(from,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,mc.player));
                if(hit.getType()!=HitResult.Type.BLOCK||!SliceState.hides(hit.getBlockPos())&&!MapVisuals.hides(mc.level,hit.getBlockPos()))return hit;
                var pos=hit.getBlockPos();var q=hit.getLocation();double t=Double.POSITIVE_INFINITY;
                if(Math.abs(d.x)>1e-7)t=Math.min(t,((d.x>0?pos.getX()+1:pos.getX())-q.x)/d.x);
                if(Math.abs(d.y)>1e-7)t=Math.min(t,((d.y>0?pos.getY()+1:pos.getY())-q.y)/d.y);
                if(Math.abs(d.z)>1e-7)t=Math.min(t,((d.z>0?pos.getZ()+1:pos.getZ())-q.z)/d.z);
                from=q.add(d.scale(Math.max(0,t)+.002));if(from.subtract(end).dot(d)>=0)break;
            }
            return net.minecraft.world.phys.BlockHitResult.miss(end,Direction.DOWN,new BlockPos(end));
        }
        void renderWorld(RenderLevelStageEvent ev){
            if(mc.player==null||mc.level==null||width<1||height<1)return;
            var cam=ev.getCamera();var o=cam.getPosition();collect(ev);
            float mx=(float)(mc.mouseHandler.xpos()*width/mc.getWindow().getScreenWidth());
            float my=(float)(mc.mouseHandler.ypos()*height/mc.getWindow().getScreenHeight());
            var proj=ev.getProjectionMatrix().copy();
            pick=null;buildPick=null;mouseCell=null;mousePlan=null;hoverZone=null;combatTarget=null;
            if(!withinUI(mx,my)&&proj.invert()){
                var ndc=new Vector4f(2*mx/width-1,1-2*my/height,-1,1);
                ndc.transform(proj);
                var f=cam.getLookVector();var u=cam.getUpVector();var a=cam.getLeftVector();
                var d=new Vec3(f.x()*-ndc.z()+u.x()*ndc.y()-a.x()*ndc.x(),
                    f.y()*-ndc.z()+u.y()*ndc.y()-a.y()*ndc.x(),f.z()*-ndc.z()+u.z()*ndc.y()-a.z()*ndc.x()).normalize();
                if(combatControls()&&selectMode()&&!selecting&&!rotating){
                    combatTarget=hostileOnRay(o,d);
                    combatMouseX=mx;combatMouseY=my;
                }
                var hit=pickRay(o,d);
                if(hit.getType()==HitResult.Type.BLOCK){
                    pick=hit.getBlockPos().immutable();
                    buildPick=mode==BUILD&&Blueprints.clearable(mc.level.getBlockState(pick))?pick:pick.relative(hit.getDirection());
                }
                if(mode==ZONES||mode==-1){
                    var direct=zoneHits(pick);
                    if(!direct.isEmpty())hoverZone=direct.get(0);
                    else{
                        Vec3 end=o.add(d.scale(140));double nearest=hit.getType()==HitResult.Type.BLOCK?hit.getLocation().distanceToSqr(o)+.02:19600;
                        for(var zone:zoneRefs()){
                            var bounds=zoneSurface(zone).inflate(.01,.08,.01);
                            var clipped=bounds.clip(o,end);
                            if(clipped.isEmpty())continue;
                            double distance=clipped.get().distanceToSqr(o);
                            if(distance<nearest){nearest=distance;hoverZone=zone;}
                        }
                    }
                }
                if(mode!=TABLE){
                    Vec3 end=o.add(d.scale(140));
                    double max=hit.getType()==HitResult.Type.BLOCK?hit.getLocation().distanceToSqr(o)+.005:19600;
                    for(var plan:SettlementMod.ClientMessage.projects)for(var cell:plan.cells()){
                        if(SliceState.hides(cell.at()))continue;
                        var ray=AABB.clip(List.of(new AABB(0,0,0,1,1,1)),o,end,cell.at());
                        if(ray==null)continue;
                        double dist=ray.getLocation().distanceToSqr(o);
                        if(dist>max)continue;
                        max=dist;mouseCell=cell;mousePlan=plan;
                        if(mode==BUILD&&style>=0)buildPick=cell.at().relative(ray.getDirection());
                    }
                }
                if(buildPick!=null&&SliceState.hides(buildPick))buildPick=null;
            }
            if(paintStart!=null&&buildPick!=null)paintEnd=buildPick;
            if(eraseStart!=null)updateEraseEnd();
            if(markingDemo&&pick!=null)demoEnd=pick;
            var buffers=mc.renderBuffers().bufferSource();var lines=RenderType.lines();
            var vc=buffers.getBuffer(lines);
            var pose=ev.getPoseStack();
            pose.pushPose();pose.translate(-o.x,-o.y,-o.z);
            var layout=SettlementMod.ClientMessage.layout;
            if(MapVisuals.zones()||mode==ZONES||mode==ZONE_EDIT){
                var highlighted=mode==ZONE_EDIT?currentZone(zoneCard):hoverZone;
                for(var z:zoneRefs()){
                    boolean hover=z.equals(highlighted);
                    int color=switch(z.kind){case 0->0x55d384;case 1->0xd5aea0;case 2->0xc3de65;case 3->0xf7a94d;
                        case 4->0xdfbf79;case 5->0x98f1a3;case 6->0xf8897b;case 7->0x6ab8f9;default->0xd9a3ec;};
                    LevelRenderer.renderLineBox(pose,vc,zoneSurface(z),
                        ((color>>>16)&255)/255f,((color>>>8)&255)/255f,(color&255)/255f,hover?1:.58f);
                }
            }
            if(layout.bell()!=null&&(mode>=0&&mode<=3||markMode())){
                var v=new SettlementData.Village(layout.bell(),layout.chunks());
                LevelRenderer.renderLineBox(pose,vc,v.box(),1,.70f,.26f,.80f);
                LevelRenderer.renderLineBox(pose,vc,new AABB(layout.bell()).inflate(.025),1,.70f,.26f,.96f);
            }
            if(mode>=0&&mode<=3)for(var stock:SettlementMod.ClientMessage.colony.stocks())
                if(!SliceState.hides(stock))LevelRenderer.renderLineBox(pose,vc,new AABB(stock).inflate(.026),.9f,.78f,.43f,.96f);
            for(var chest:selectedChests)if(!SliceState.hides(chest)&&Stocks.isStorage(mc.level.getBlockState(chest)))
                LevelRenderer.renderLineBox(pose,vc,new AABB(chest).minmax(new AABB(SettlementData.otherChest(mc.level,chest))).inflate(.035),.43f,1,.7f,1);
            for(int id:selectedPeople)if(mc.level.getEntity(id) instanceof Worker w&&w.isAlive()&&!SliceState.hides(w.blockPosition()))
                LevelRenderer.renderLineBox(pose,vc,w.getBoundingBox().inflate(.035),.43f,1,.7f,1);
            var work=SettlementMod.ClientMessage.work;
            if(zoneMarking()&&pick!=null){
                BlockPos cursor=mode==ZONE_MARK&&markKind==WorkZones.Kind.MINE?pick:markedSoil(pick), a=first==null?cursor:first;
                LevelRenderer.renderLineBox(pose,vc,zoneFootprint(a,cursor),.51f,.89f,1,1);
            }
            if(pick!=null&&((mode>=0&&mode<=3&&mode!=SettlementMod.FOREST)||mode==TABLE))
                LevelRenderer.renderLineBox(pose,vc,new AABB(pick).inflate(.022),.35f,.8f,1,1);
            ghosts.clear();
            var layoutPlans=SettlementMod.ClientMessage.projects;
            for(var plan:layoutPlans){
                if(mode==BUILD&&!plan.active()||plan==mousePlan||plan.id()==menuPlan){
                    for(var c:plan.cells()){
                        if(SliceState.hides(c.at()))continue;
                        if(!mc.level.isLoaded(c.at())||!mc.level.getBlockState(c.at()).isAir()&&!Blueprints.clearable(mc.level.getBlockState(c.at())))continue;
                        boolean invalid=c.flag()==2;
                        ghosts.add(new Ghost(c.at(),c.type(),invalid));
                    }
                }
                outline(pose,vc,plan,plan==mousePlan||plan.id()==menuPlan);
            }
            if(mode==BUILD&&style>=0){
                var preview=paintStart!=null?paintLine(paintStart,paintEnd):buildPick==null?List.<BlockPos>of():List.of(buildPick);
                boolean allowed=validPaint(preview,style);
                for(var at:preview)if(!SliceState.hides(at)){
                    var mate=Blueprints.bedMate(at,style);
                    if(allowed){
                        ghosts.add(new Ghost(at,style,false));
                        if(mate!=null)ghosts.add(new Ghost(mate,Blueprints.bedMateKind(style),false));
                    }else{
                        LevelRenderer.renderLineBox(pose,vc,new AABB(at).inflate(.018),1,.24f,.20f,.9f);
                        if(mate!=null&&!SliceState.hides(mate))LevelRenderer.renderLineBox(pose,vc,new AABB(mate).inflate(.018),1,.24f,.20f,.9f);
                    }
                }
            }
            if(combatTarget!=null)LevelRenderer.renderLineBox(pose,vc,combatTarget.getBoundingBox().inflate(.05),1,.21f,.28f,.95f);
            if(formationAt!=null&&combatControls()&&mc.level.getGameTime()<formationFlashUntil&&!SliceState.hides(formationAt))
                LevelRenderer.renderLineBox(pose,vc,zoneFootprint(formationAt,formationAt).inflate(.08,.02,.08),.4f,.9f,1,.95f);
            if(eraseStart!=null){
                var plans=SettlementMod.ClientMessage.projects;
                for(var at:paintLine(eraseStart,eraseEnd))
                    if(plans.stream().anyMatch(pl->!pl.active()&&pl.cells().stream().anyMatch(c->c.at().equals(at)))&&!SliceState.hides(at))
                        LevelRenderer.renderLineBox(pose,vc,new AABB(at).inflate(.022),1,.25f,.31f,1);
            }
            if(mode==DEMO){
                for(var at:SettlementMod.ClientMessage.demolition.cells())if(!SliceState.hides(at))
                    LevelRenderer.renderLineBox(pose,vc,new AABB(at).inflate(.018),1,.25f,.31f,.8f);
                if(demoStart!=null&&demoEnd!=null)LevelRenderer.renderLineBox(pose,vc,box(demoStart,demoEnd).inflate(.022),1,.22f,.28f,.95f);
                else if(pick!=null)LevelRenderer.renderLineBox(pose,vc,new AABB(pick).inflate(.024),1,.22f,.28f,.85f);
            }
            buffers.endBatch(lines);
            if(!ghosts.isEmpty())drawGhosts(pose.last().pose(),o);
            pose.popPose();
        }
        boolean validPlacement(BlockPos p){
            var bell=SettlementMod.ClientMessage.layout.bell();
            return bell!=null&&new SettlementData.Village(bell,SettlementMod.ClientMessage.layout.chunks()).contains(p)&&mc.level.hasChunkAt(p)
                &&mc.level.getWorldBorder().isWithinBounds(p)&&!mc.level.isOutsideBuildHeight(p)
                &&(mc.level.getBlockState(p).isAir()||Blueprints.clearable(mc.level.getBlockState(p)))&&mc.level.getFluidState(p).isEmpty()
                &&SettlementMod.ClientMessage.projects.stream().noneMatch(v->v.cells().stream().anyMatch(c->c.at().equals(p)));
        }
        void outline(PoseStack pose,VertexConsumer out,Blueprints.View p,boolean hovered){
            var columns=new java.util.HashMap<Long,BlockPos>();
            for(var at:p.footprint())if(!SliceState.hides(at))columns.put(Blueprints.column(at.getX(),at.getZ()),at);
            for(var at:columns.values()){
                double x=at.getX(),y=at.getY()+.045,z=at.getZ();
                var color=p.active()?new float[]{.99f,.77f,.37f}:new float[]{.40f,.80f,1};
                for(var side:Direction.Plane.HORIZONTAL){
                    var q=at.relative(side);var other=columns.get(Blueprints.column(q.getX(),q.getZ()));
                    if(other!=null&&other.getY()==at.getY())continue;
                    if(side==Direction.NORTH||side==Direction.SOUTH){float zz=(float)(z+(side==Direction.SOUTH?1:0));
                        outlineEdge(pose,out,(float)x,(float)y,zz,(float)(x+1),zz,color,hovered);
                    }else{float xx=(float)(x+(side==Direction.EAST?1:0));
                        outlineEdge(pose,out,xx,(float)y,(float)z,xx,(float)(z+1),color,hovered);}
                }
            }
        }
        void outlineEdge(PoseStack pose,VertexConsumer out,float x,float y,float z,float xx,float zz,float[] c,boolean lit){
            var m=pose.last();float a=lit?.96f:.69f;
            out.vertex(m.pose(),x,y,z).color(c[0],c[1],c[2],a).normal(m.normal(),xx-x,0,zz-z).endVertex();
            out.vertex(m.pose(),xx,y,zz).color(c[0],c[1],c[2],a).normal(m.normal(),xx-x,0,zz-z).endVertex();
        }
        BlockPos markedSoil(BlockPos pick){
            var block=mc.level.getBlockState(pick).getBlock();
            if(block instanceof net.minecraft.world.level.block.CropBlock||block instanceof net.minecraft.world.level.block.StemBlock
                ||block instanceof net.minecraft.world.level.block.AttachedStemBlock||block==net.minecraft.world.level.block.Blocks.PUMPKIN
                ||block==net.minecraft.world.level.block.Blocks.MELON)return pick.below();
            if(block==net.minecraft.world.level.block.Blocks.SUGAR_CANE||block==net.minecraft.world.level.block.Blocks.CACTUS){
                for(int i=1;i<=5;i++){var p=pick.below(i);if(!mc.level.isLoaded(p)||!mc.level.getBlockState(p).is(block))return p;}
            }
            return pick;
        }
        static AABB zoneSurface(ZoneRef z){return zoneFootprint(atY(z.low,anchorY(z)),z.high);}
        static AABB zoneFootprint(BlockPos a,BlockPos b){
            double y=a.getY()+1.035;
            return new AABB(Math.min(a.getX(),b.getX())+.02,y,Math.min(a.getZ(),b.getZ())+.02,
                Math.max(a.getX(),b.getX())+.98,y+.012,Math.max(a.getZ(),b.getZ())+.98);
        }
        static AABB box(BlockPos a,BlockPos b){return new AABB(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY())+.02,Math.min(a.getZ(),b.getZ()),
            Math.max(a.getX(),b.getX())+1,Math.max(a.getY(),b.getY())+1.02,Math.max(a.getZ(),b.getZ())+1);}
        void drawGhosts(Matrix4f matrix,Vec3 origin){
            ghosts.sort(java.util.Comparator.<Ghost>comparingDouble(g->origin.distanceToSqr(Vec3.atCenterOf(g.at))).reversed());
            var all=new java.util.HashMap<BlockPos,Ghost>();for(var g:ghosts)all.put(g.at,g);
            RenderSystem.enableDepthTest();RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();RenderSystem.enableCull();RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionColorTexShader);
            RenderSystem.setShaderTexture(0,net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS);
            var buffer=Tesselator.getInstance().getBuilder();buffer.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR_TEX);
            var models=mc.getBlockRenderer();var random=net.minecraft.util.RandomSource.create(42);
            for(var g:ghosts){
                if(!Blueprints.validType(g.kind))continue;
                var state=Blueprints.state(g.kind);var model=models.getBlockModel(state);
                for(var side:Direction.values()){
                    var other=all.get(g.at.relative(side));
                    if(other!=null&&(other.kind==g.kind||Blueprints.state(other.kind).canOcclude()))continue;
                    random.setSeed(42);for(var quad:model.getQuads(state,side,random))face(buffer,matrix,g,quad);
                }
                random.setSeed(42);for(var quad:model.getQuads(state,null,random))face(buffer,matrix,g,quad);
            }
            var rendered=buffer.endOrDiscardIfEmpty();if(rendered!=null)BufferUploader.drawWithShader(rendered);
            RenderSystem.depthMask(true);RenderSystem.disableBlend();
        }
        void face(BufferBuilder b,Matrix4f m,Ghost g,net.minecraft.client.renderer.block.model.BakedQuad q){
            int[] vertices=q.getVertices();int stride=vertices.length/4;
            float shade=switch(q.getDirection()){case UP->1;case DOWN->.63f;case NORTH,SOUTH->.87f;default->.76f;};
            for(int i=0;i<4;i++){
                int j=i*stride;
                b.vertex(m,g.at.getX()+Float.intBitsToFloat(vertices[j]),g.at.getY()+Float.intBitsToFloat(vertices[j+1]),g.at.getZ()+Float.intBitsToFloat(vertices[j+2]))
                    .color(shade,g.invalid?shade*.35f:shade,g.invalid?shade*.32f:shade,.54f)
                    .uv(Float.intBitsToFloat(vertices[j+4]),Float.intBitsToFloat(vertices[j+5])).endVertex();
            }
        }
        void card(PoseStack p,int x,int y,int w,int h,boolean hi){
            fill(p,x+1,y+1,x+w+1,y+h+1,0x50000000);
            fill(p,x,y,x+w,y+h,hi?0xd33c5366:0xb51b2733);
            fill(p,x,y,x+w,y+1,hi?0xff88bbd9:0x9a6a7c8e);
            fill(p,x,y+h-1,x+w,y+h,hi?0xff536e84:0x68434f5a);
        }
        void icon(PoseStack p,Item item,int x,int y,boolean hi){
            card(p,x,y,25,25,hi);mc.getItemRenderer().renderGuiItem(new ItemStack(item),x+5,y+4);
        }
        Component name(int style){
            return !Blueprints.validType(style)?tr("custom"):Blueprints.block(style).getName();
        }
        void control(PoseStack p,int mx,int my,List<Component> hover,Rect r,Component label,Item item,boolean selected,boolean enabled,Runnable run){
            hud.add(new Control(r,enabled,run));
            boolean over=r.has(mx,my);
            card(p,r.x,r.y,r.w,r.h,selected||over&&enabled);
            int start=r.x+5;
            if(item!=null){
                mc.getItemRenderer().renderGuiItem(new ItemStack(item),r.x+(label==null?(r.w-16)/2:3),r.y+(r.h-16)/2);
                if(label!=null)start+=15;
            }
            if(label!=null){
                String full=label.getString();String text=font.plainSubstrByWidth(full,Math.max(0,r.x+r.w-3-start));
                font.draw(p,text,start,r.y+(r.h-8)/2,enabled?0xffe7d8b8:0xff9a9b91);
                if(over&&!text.equals(full))hover.add(label);
            }else if(over&&item!=null)hover.add(item.getDescription());
        }
        void button(PoseStack p,int x,int y,List<Component> h,int bx,int by,int bw,int bh,String key,boolean hi,boolean enabled,Runnable r){
            control(p,x,y,h,new Rect(bx,by,bw,bh),tr(key),null,hi,enabled,r);
        }
        void centeredScaled(PoseStack p,Component c,Rect r,int color){
            float scale=Math.min(1f,(float)Math.max(1,r.w-4)/Math.max(1,font.width(c)));
            p.pushPose();
            p.translate(r.x+(r.w-font.width(c)*scale)*.5,r.y+(r.h-8*scale)*.5,0);
            p.scale(scale,scale,1);font.draw(p,c,0,0,color);p.popPose();
        }
        void label(PoseStack p,Component c,int x,int y,int w,int color){font.draw(p,font.plainSubstrByWidth(c.getString(),Math.max(0,w)),x,y,color);}
        void backdrop(PoseStack p,Rect r){card(p,r.x,r.y,r.w,r.h,false);}
        void actionIcon(PoseStack p,int x,int y,List<Component> hover,Rect r,String key,Item item,int glyph,boolean active,boolean enabled,Runnable run){
            hud.add(new Control(r,enabled,run));
            card(p,r.x,r.y,r.w,r.h,active||r.has(x,y)&&enabled);
            int cx=r.x+r.w/2,cy=r.y+r.h/2;
            if(item!=null)mc.getItemRenderer().renderGuiItem(new ItemStack(item),cx-8,cy-8);
            int line=enabled?0xffe6edf2:0xff7c858b;
            if(glyph==0){
                for(int d=0;d<6;d++)fill(p,cx-d,cy-7+d,cx+d+1,cy-6+d,line);
                fill(p,cx-5,cy-1,cx+6,cy+6,line);
                fill(p,cx-1,cy+1,cx+2,cy+6,0xff29343e);
            }else if(glyph==1){
                int red=enabled?0xfff36c72:0xff995860;
                for(int a=-6;a<=6;a++)for(int b=-6;b<=6;b++)if(a*a+b*b>=24&&a*a+b*b<=44||Math.abs(a-b)<=1&&a*a+b*b<=34)
                    fill(p,cx+a,cy+b,cx+a+1,cy+b+1,red);
            }else if(glyph==2){
                for(int d=-6;d<6;d+=4){
                    fill(p,cx+d,cy-5,cx+d+3,cy-4,line);fill(p,cx+d,cy+4,cx+d+3,cy+5,line);
                    if(d<5){int v=Math.max(-4,d);fill(p,cx-6,cy+v,cx-5,cy+v+2,line);fill(p,cx+5,cy+v,cx+6,cy+v+2,line);}
                }
            }
            if(r.has(x,y))hover.add(tr(key));
        }
        void dismissIcon(PoseStack p,int x,int y,List<Component> h,Rect r,Runnable action){
            control(p,x,y,h,r,null,null,false,true,action);
            centeredScaled(p,Component.literal("×"),r,0xffd9ebf6);
            if(r.has(x,y))h.add(tr("nav_exit"));
        }
        void fadedPanel(PoseStack p,Rect r,boolean selected){
            fill(p,r.x,r.y,r.x+r.w,r.y+r.h,selected?0x336d9ec0:0x33151e29);
        }
        void layoutHud(PoseStack p,int x,int y,List<Component> h){
            boolean started=SettlementMod.ClientMessage.layout.bell()!=null;
            actionIcon(p,x,y,h,new Rect(5,4,17,17),"nav_colony",null,0,mode==SETUP,true,
                ()->setMode(mode==SETUP?-1:SETUP,"choose"));
            Item[] tabs={Items.IRON_HOE,Items.CLOCK,Items.ARMOR_STAND,Items.BOOK,Items.WHITE_BANNER};
            for(int i=0;i<TABS.length;i++){
                int tab=TABS[i];Rect r=new Rect(24+18*i,4,17,17);
                actionIcon(p,x,y,h,r,TAB_NAMES[i],tabs[i],-1,mode==tab,true,()->tab(tab));
            }
            int vx=width>=250?125:5,vy=width>=250?4:22;
            actionIcon(p,x,y,h,new Rect(vx,vy,17,17),"sw_view_zones",Items.PAPER,-1,MapVisuals.zones(),true,MapVisuals::toggleZones);
            actionIcon(p,x,y,h,new Rect(vx+18,vy,17,17),"sw_view_roofs",Items.OAK_STAIRS,-1,MapVisuals.roofs(),true,()->MapVisuals.toggleRoofs(mc));
            actionIcon(p,x,y,h,new Rect(vx+36,vy,17,17),"sw_view_leaves",Items.OAK_LEAVES,-1,MapVisuals.foliage(),true,()->MapVisuals.toggleFoliage(mc));
            actionIcon(p,x,y,h,new Rect(vx+54,vy,17,17),"sw_stock_summary",Items.CHEST,-1,stockShown,true,()->{
                stockShown=!stockShown;if(stockShown){stockScroll=0;StockSummary.request();lastStockPoll=mc.level.getGameTime();}
            });
            if(railVisible())drawResidentRail(p,x,y,h);
            actionIcon(p,x,y,h,new Rect(width-58,4,17,17),"nav_help",Items.WRITTEN_BOOK,-1,false,true,this::openGuide);
            actionIcon(p,x,y,h,new Rect(width-40,4,17,17),"slice_short",Items.MAP,-1,slice,true,this::toggleSlice);
            dismissIcon(p,x,y,h,new Rect(width-22,4,17,17),this::onClose);
            if(!started&&mode==-1&&!inspection())label(p,tr("setup_hint"),8,44,width-16,0xffe6d4a3);
            actionIcon(p,x,y,h,buildButton(),"nav_build",Items.IRON_PICKAXE,-1,mode==BUILD,true,this::openBlocks);
            if(isBedBrush())actionIcon(p,x,y,h,bedRotateButton(),"sw_bed_rotate",Items.COMPASS,-1,false,paintStart==null&&eraseStart==null,this::rotateBed);
            drawZoneDock(p,x,y,h,started);
            if(slice&&width>=265){
                int left=(width-82)/2;
                backdrop(p,new Rect(left,height-29,82,22));
                button(p,x,y,h,left+3,height-27,18,18,"fewer",false,true,()->heightStep(-1));
                button(p,x,y,h,left+61,height-27,18,18,"more",false,true,()->heightStep(1));
                font.draw(p,"Y "+editHeight,left+25,height-22,0xffe4d8bc);
            }
            if(mode==SETUP){
                Rect b=setupBox();backdrop(p,b);
                label(p,tr(started?"setup_ready":"setup_need"),b.x+5,b.y+5,b.w-10,0xffe6edf2);
                boolean creative=mc.player.isCreative();
                boolean war=SettlementMod.ClientMessage.work.wartime();
                int actionY=b.y+(creative?48:13);
                actionIcon(p,x,y,h,new Rect(b.x+5,actionY,18,17),war?"sw_war_on":"sw_war_off",Items.IRON_SWORD,-1,war,started,()->zoneSetting(2,0));
                actionIcon(p,x,y,h,new Rect(b.x+25,actionY,18,17),"sw_recruit",Items.EMERALD,-1,false,started,()->zoneSetting(3,0));
                actionIcon(p,x,y,h,new Rect(b.x+45,actionY,18,17),"sw_project_history",Items.BOOK,-1,false,started,()->zoneSetting(6,0));
                var raid=SettlementMod.ClientMessage.raid;
                int raidY=b.y+(creative?68:32);
                button(p,x,y,h,b.x+4,raidY,b.w-8,14,raid.enabled()?"sw_raids_on":"sw_raids_off",raid.enabled(),started,()->zoneSetting(4,0));
                var state=switch(raid.phase()){
                    case SettlementRaids.WARNING->tr("sw_raid_warning",raid.seconds());
                    case SettlementRaids.WAVE->tr("sw_raid_wave",raid.wave(),raid.max(),raid.enemies());
                    case SettlementRaids.BREAK->tr("sw_raid_break",raid.seconds());
                    default->tr("sw_raid_idle");
                };
                if(raid.enabled()){
                    label(p,state,b.x+5,raidY+16,b.w-(creative?35:10),0xffe6edf2);
                    if(new Rect(b.x+4,raidY+14,b.w-8,13).has(x,y))h.add(state);
                }
                if(creative)actionIcon(p,x,y,h,new Rect(b.x+b.w-25,raidY+15,20,17),
                    "sw_raid_test",Items.PAPER,-1,false,started&&raid.phase()==SettlementRaids.IDLE,()->zoneSetting(5,0));
                if(creative){
                    button(p,x,y,h,b.x+4,b.y+16,b.w-8,14,"setup_worker",false,started,()->setMode(SettlementMod.ADD,"worker"));
                    boolean debug=SettlementMod.ClientMessage.work.debug();
                    button(p,x,y,h,b.x+4,b.y+32,b.w-8,14,debug?"sw_debug_on":"sw_debug_off",debug,started,()->zoneSetting(0,debug?0:1));
                }
            }
            if(contextBlock!=null){
                var at=contextBlock;
                boolean bell=mc.level.getBlockState(at).is(net.minecraft.world.level.block.Blocks.BELL);
                button(p,x,y,h,contextX,contextY,145,20,bell?"setup_bell":"set_table",false,bell||started,()->{
                    contextBlock=null;if(bell)send(SettlementMod.BELL,at,at);else craft(0,at,0,0);
                });
            }
            if(mode==ZONE_MARK)drawMark(p,x,y,h);
            if(mode==MINE){
                var depthBox=new Rect(width-114,height-45,108,18);
                backdrop(p,depthBox);drawMineDepth(p,x,y,h,depthBox.x,depthBox.y+2,depthBox.w);
            }
            if(mode==ZONE_EDIT)drawZoneCard(p,x,y,h);
            if(mode==DEMO)drawDemoCard(p,x,y,h);
        }
        boolean zoneDockClick(double x,double y){
            if(!zonesBox().has(x,y))return false;
            if(SettlementMod.ClientMessage.layout.bell()==null)return true;
            for(int i=0;i<DOCK_ZONES.length;i++)if(dockCell(i).has(x,y)){
                var kind=DOCK_ZONES[i];
                if(mode==ZONE_MARK&&markKind==kind)back();else beginMark(kind);
                return true;
            }
            if(dockCell(8).has(x,y))setMode(mode==WARE_MARK?ZONES:WARE_MARK,mode==WARE_MARK?"choose":"first");
            return true;
        }
        void drawZoneDock(PoseStack p,int x,int y,List<Component> h,boolean started){
            var box=zonesBox();
            fill(p,box.x,box.y,box.x+box.w,box.y+box.h,0x55202e38);
            Item[] icons={Items.IRON_AXE,Items.OAK_SAPLING,Items.BOW,Items.SWEET_BERRIES,Items.FISHING_ROD,
                Items.IRON_PICKAXE,Items.WHEAT,Items.HAY_BLOCK,Items.CHEST};
            for(int i=0;i<icons.length;i++){
                var r=dockCell(i);boolean active=i==8?mode==WARE_MARK:mode==ZONE_MARK&&markKind==DOCK_ZONES[i];
                card(p,r.x,r.y,r.w,r.h,active||r.has(x,y)&&started);
                compactItem(icons[i],r,13);
                if(r.has(x,y))h.add(tr(i==8?"sw_warehouse":zoneTitles[uiKind(DOCK_ZONES[i])]));
            }
            drawDemolitionToggle(p,x,y,h);
        }
        String[] zoneTitles={"sw48_zone_wild","zone_mine","field_edit","sw_warehouse","sw_paddock","sw48_zone_treefarm","sw48_zone_hunt","sw48_zone_fish","sw48_zone_forage"};
        String[] categories={"building","food","farming","mining","equipment","misc"};
        void drawZoneCard(PoseStack p,int x,int y,List<Component> h){
            if(zoneCard==null){back();return;}
            var current=currentZone(zoneCard);if(current==null){back();return;}
            var modern=managed(current);var z=zoneCardBox();backdrop(p,z);
            label(p,tr(zoneTitles[zoneCard.kind]),z.x+6,z.y+6,z.w-(zoneChoices.size()>1?50:31),0xffe6edf2);
            button(p,x,y,h,z.x+z.w-21,z.y+2,18,14,"nav_exit",false,true,this::back);
            if(zoneChoices.size()>1)button(p,x,y,h,z.x+z.w-42,z.y+2,18,14,"more",false,true,()->{
                int index=zoneChoices.indexOf(zoneCard);
                zoneCard=zoneChoices.get((index+1)%zoneChoices.size());zoneConfirm=false;
            });
            if(zoneCard.kind==2){
                var f=modern==null?SettlementMod.ClientMessage.work.field():modern.field();
                if(f==null){back();return;}
                for(int i=0;i<Fields.CROPS.length;i++){final int k=i;var r=new Rect(z.x+6+(i%4)*24,z.y+17+(i/4)*17,21,16);
                    control(p,x,y,h,r,null,Fields.CROPS[i].seed,f.crop().ordinal()==i,true,()->{if(modern==null)sendWork(8,k,0,f.low(),f.low());else sendArea(2,modern.id(),0,BlockPos.ZERO,BlockPos.ZERO,k,0);});
                    if(r.has(x,y))h.add(tr("crop_"+Fields.CROPS[i].name().toLowerCase(java.util.Locale.ROOT)));
                }
            }else if(zoneCard.kind==1){
                if(modern==null)drawMineDepth(p,x,y,h,z.x,z.y+17,z.w);
                else drawMineSetting(p,x,y,h,z.x,z.y+17,z.w,modern.option(),n->sendArea(2,modern.id(),0,BlockPos.ZERO,BlockPos.ZERO,n,0));
            }else if(zoneCard.kind==5&&modern!=null){
                drawSpecies(p,x,y,h,z.x+4,z.y+17,modern.option(),k->sendArea(2,modern.id(),0,BlockPos.ZERO,BlockPos.ZERO,k,0));
            }else if(zoneCard.kind==8&&modern!=null){
                Item[] items={Items.SWEET_BERRIES,Items.BROWN_MUSHROOM,Items.BARREL};
                for(int i=0;i<items.length;i++){
                    int k=i;actionIcon(p,x,y,h,new Rect(z.x+5+i*19,z.y+17,17,17),"sw48_forage_"+k,items[i],-1,modern.option()==i,true,
                        ()->sendArea(2,modern.id(),0,BlockPos.ZERO,BlockPos.ZERO,k,0));
                }
            }else if(zoneCard.kind==4){
                var pen=modern==null?SettlementMod.ClientMessage.work.paddock():modern.pen();
                if(pen==null){back();return;}
                var types=Husbandry.Species.values();
                for(int i=0;i<types.length;i++){
                    int k=i,keep=pen.keep(types[i]),bx=z.x+4+(i%2)*83,by=z.y+18+(i/2)*15;
                    var name=types[i].type.getDescription();
                    label(p,name,bx,by+3,45,0xffe6edf2);
                    var dec=new Rect(bx+44,by,11,13);var inc=new Rect(bx+69,by,11,13);
                    control(p,x,y,h,dec,Component.literal("−"),null,false,keep>0,()->{if(modern==null)sendWork(15,k,keep-1,pen.low(),pen.low());else sendArea(2,modern.id(),k,BlockPos.ZERO,BlockPos.ZERO,keep-1,0);});
                    control(p,x,y,h,inc,Component.literal("+"),null,false,keep<24,()->{if(modern==null)sendWork(15,k,keep+1,pen.low(),pen.low());else sendArea(2,modern.id(),k,BlockPos.ZERO,BlockPos.ZERO,keep+1,0);});
                    label(p,Component.literal(keep==0?"—":Integer.toString(keep)),bx+57,by+3,13,0xffe6edf2);
                    if(new Rect(bx,by,80,13).has(x,y))h.add(tr("sw_keep_adults",name));
                }
            }else if(zoneCard.kind==3){
                var w=currentWarehouse();if(w==null){back();return;}
                label(p,tr("sw_priority"),z.x+5,z.y+23,74,0xffe6edf2);
                for(int i=1;i<=5;i++){int v=i;
                    var r=new Rect(z.x+70+(i-1)*18,z.y+17,16,13);
                    control(p,x,y,h,r,Component.literal(Integer.toString(i)),null,w.priority()==i,true,()->warehouse(2,w.id(),0,v));
                }
                button(p,x,y,h,z.x+4,z.y+31,z.w-8,13,w.defaultAllowed()?"sw_default_allow":"sw_default_deny",false,true,()->warehouse(3,w.id(),0,w.defaultAllowed()?0:1));
                for(int i=0;i<categories.length;i++){int cat=i;int rule=w.categories().getOrDefault(i,0);
                    var r=new Rect(z.x+4+i%2*82,z.y+46+i/2*15,80,13);
                    control(p,x,y,h,r,Component.empty().append(tr("sw_cat_"+categories[i])).append(" "+ruleMark(rule)),null,rule!=0,true,()->warehouse(4,w.id(),cat,(rule+1)%3));
                    if(r.has(x,y))h.add(tr("sw_rule_"+rule));
                }
                button(p,x,y,h,z.x+4,z.y+93,z.w-8,14,"sw_item_rules",false,true,()->{
                    setMode(ITEM_RULE,"choose");search.setValue("");
                    catalog=Registry.ITEM.stream().filter(it->it!=Items.AIR).toList();filter();
                });
            }
            if(modern!=null&&WorkZones.supportsThreshold(modern.kind()))drawZoneThreshold(p,x,y,h,z,modern);
            button(p,x,y,h,z.x+4,z.y+z.h-18,z.w-8,14,zoneConfirm?"field_confirm_remove":"field_remove",zoneConfirm,true,()->{
                if(zoneConfirm)removeZone();else zoneConfirm=true;
            });
        }
        void drawMineDepth(PoseStack p,int x,int y,List<Component> h,int bx,int by,int w){
            drawMineSetting(p,x,y,h,bx,by,w,SettlementMod.ClientMessage.work.mineDepth(),n->zoneSetting(1,n));
        }
        void drawMineSetting(PoseStack p,int x,int y,List<Component> h,int bx,int by,int w,int depth,java.util.function.IntConsumer set){
            label(p,tr("sw_mine_depth",depth),bx+4,by+3,w-39,0xffe6edf2);
            button(p,x,y,h,bx+w-34,by,14,14,"fewer",false,depth>1,()->set.accept(depth-1));
            button(p,x,y,h,bx+w-18,by,14,14,"more",false,depth<24,()->set.accept(depth+1));
        }
        static String ruleMark(int rule){return switch(rule){case 1->"+";case 2->"×";default->"·";};}
        void drawWarehouseItems(PoseStack p,int x,int y,float delta,List<Component> h){
            var w=currentWarehouse();if(w==null){back();return;}
            int xx=cx(),yy=cy();card(p,xx,yy,cw(),162,false);
            label(p,tr("sw_item_rules"),xx+7,yy+5,cw()-31,0xffe6edf2);
            button(p,x,y,h,xx+cw()-21,yy+1,18,14,"nav_exit",false,true,this::back);
            search.render(p,x,y,delta);
            if(search.getValue().isBlank()&&!search.isFocused())label(p,tr("craft_search"),xx+13,yy+22,cw()-30,0xffaebaa5);
            for(int i=0;i<4*columns()&&i+offset<filtered.size();i++){
                var it=filtered.get(i+offset);int rule=w.items().getOrDefault(it,0);
                var r=new Rect(xx+8+i%columns()*20,yy+39+i/columns()*20,19,19);
                control(p,x,y,h,r,null,it,rule!=0,true,()->warehouse(5,w.id(),Registry.ITEM.getId(it),(rule+1)%3));
                if(rule!=0)font.drawShadow(p,ruleMark(rule),r.x+11,r.y+10,rule==1?0xff8af0a7:0xffff8c8c);
                if(r.has(x,y))h.add(tr("sw_rule_"+rule));
            }
            label(p,tr("sw_cycle"),xx+8,yy+127,cw()-16,0xffaebaa5);
        }
        void drawZoneThreshold(PoseStack p,int x,int y,List<Component> h,Rect z,WorkZones.Area area){
            int by=z.y+z.h-36,value=area.threshold();
            Rect dec=new Rect(z.x+4,by,13,14),inc=new Rect(z.x+z.w-17,by,13,14);
            control(p,x,y,h,dec,Component.literal("−"),null,false,value>0,()->setZoneThreshold(area,Math.max(0,value-thresholdStep())));
            control(p,x,y,h,inc,Component.literal("+"),null,false,value<WorkZones.MAX_THRESHOLD,()->setZoneThreshold(area,Math.min(WorkZones.MAX_THRESHOLD,value+thresholdStep())));
            Component amount=value==0?tr("sw_zone_unlimited"):Component.literal(Integer.toString(value));
            Rect info=new Rect(dec.x+14,by,inc.x-dec.x-15,14);
            control(p,x,y,h,info,null,null,false,value>0,()->setZoneThreshold(area,0));
            centeredScaled(p,tr("sw_zone_limit",amount),info,0xffd6eaf5);
            if(new Rect(z.x+4,by,z.w-8,14).has(x,y))h.add(tr("sw_zone_limit_hint"));
        }
        static int thresholdStep(){return hasShiftDown()?32:hasControlDown()?64:1;}
        void setZoneThreshold(WorkZones.Area area,int value){
            sendArea(3,area.id(),0,BlockPos.ZERO,BlockPos.ZERO,value,0);
        }
        void drawDemolitionToggle(PoseStack p,int x,int y,List<Component> h){
            var r=demoButton();
            var active=mode==DEMO;
            card(p,r.x,r.y,r.w,r.h,active||r.has(x,y));
            int cx=r.x+r.w/2,cy=r.y+r.h/2,red=0xffff737c;
            for(int a=-6;a<=6;a++)for(int b=-6;b<=6;b++)
                if(a*a+b*b>=24&&a*a+b*b<=44||Math.abs(a-b)<=1&&a*a+b*b<=34)fill(p,cx+a,cy+b,cx+a+1,cy+b+1,red);
            if(r.has(x,y))h.add(tr("sw_demo"));
        }
        void drawDemoCard(PoseStack p,int x,int y,List<Component> h){
            var view=SettlementMod.ClientMessage.demolition;
            var b=demoPanel();backdrop(p,b);
            var bell=SettlementMod.ClientMessage.layout.bell();
            if(bell==null){
                label(p,tr("sw_demo"),b.x+5,b.y+5,b.w-10,0xffffb1b5);
                var hint=Component.translatable(SettlementMod.PREFIX+"no_bell");
                label(p,hint,b.x+5,b.y+20,b.w-10,0xffd0e7f1);
                if(b.has(x,y))h.add(hint);
                return;
            }
            int count=view.cells().size();
            var status=count==0?tr("sw_demo_mark_help"):tr(view.active()?"sw_demo_progress":"sw_demo_count",count);
            label(p,status,b.x+5,b.y+6,b.w-10,0xffffb1b5);
            if(new Rect(b.x+3,b.y+3,b.w-6,14).has(x,y))h.add(status);
            if(count==0){
                var tip=tr("sw_demo_confirm_help");
                label(p,tip,b.x+5,b.y+22,b.w-10,0xffd0e7f1);
                if(new Rect(b.x+3,b.y+17,b.w-6,19).has(x,y))h.add(tip);
            }else if(view.active()){
                button(p,x,y,h,b.x+4,b.y+21,b.w-8,16,"sw_demo_stop",false,true,()->demolition(2,BlockPos.ZERO,BlockPos.ZERO));
            }else{
                int normal=b.w-28;
                button(p,x,y,h,b.x+4,b.y+21,normal,16,"sw_confirm_demolition",true,!markingDemo,()->demolition(1,BlockPos.ZERO,BlockPos.ZERO));
                button(p,x,y,h,b.x+6+normal,b.y+21,18,16,"nav_exit",false,!markingDemo,()->demolition(2,BlockPos.ZERO,BlockPos.ZERO));
            }
        }
        void drawInspector(PoseStack p,int x,int y,List<Component> h){
            if(!inspection())return;
            var b=inspectBox();backdrop(p,b);var plan=inspectedPlan();
            if(plan!=null){
                button(p,x,y,h,b.x+2,b.y+2,b.w-4,b.h-4,plan.active()?(confirmCancel?"sw_stop_project_confirm":"sw_stop_project"):"start_build",!plan.active(),true,this::activateDraft);
                return;
            }
            button(p,x,y,h,b.x+b.w-16,b.y+2,14,13,"nav_exit",false,true,this::clearSelection);
            var ids=List.copyOf(selectedPeople);var known=SettlementMod.ClientMessage.colony.people();
            if(ids.size()==1&&mc.level.getEntity(ids.get(0)) instanceof Worker w){
                var held=w.getMainHandItem();
                int titleWidth=b.w-(held.isEmpty()?22:41);
                var status=Component.translatable(SettlementMod.PREFIX+known.getOrDefault(w.getId(),"waiting"));
                label(p,w.getName(),b.x+5,b.y+5,titleWidth,0xffe6edf2);
                label(p,status,b.x+5,b.y+17,b.w-9,0xffc7dce7);
                if(new Rect(b.x+3,b.y+3,titleWidth,25).has(x,y)){h.add(w.getName());h.add(status);}
                if(!held.isEmpty()){
                    var weapon=new Rect(b.x+b.w-35,b.y+2,16,16);
                    mc.getItemRenderer().renderGuiItem(held,weapon.x,weapon.y);
                    if(weapon.has(x,y))h.add(held.getHoverName());
                }
            }else{
                label(p,tr("inspect_people",ids.size()),b.x+5,b.y+5,b.w-24,0xffe6edf2);
                if(new Rect(b.x+3,b.y+2,b.w-22,15).has(x,y)){
                    for(int i=0;i<ids.size();i++)if(mc.level.getEntity(ids.get(i)) instanceof Worker w){
                        h.add(Component.empty().append(w.getName()).append(" · ").append(Component.translatable(SettlementMod.PREFIX+known.getOrDefault(w.getId(),"waiting"))));
                    }
                }
            }
            if(combatControls())drawCombatControls(p,x,y,h,b,ids,b.y+(ids.size()==1?27:17));
        }
        void drawCombatControls(PoseStack p,int x,int y,List<Component> h,Rect b,List<Integer> ids,int yy){
            if(ids.size()==1&&mc.level.getEntity(ids.get(0)) instanceof Worker w){
                int half=(b.w-12)/2,role=w.combatRole();
                actionIcon(p,x,y,h,new Rect(b.x+4,yy,half,15),"sw_role_melee",Items.IRON_SWORD,-1,role==0,true,()->defense(0,0,BlockPos.ZERO,ids));
                actionIcon(p,x,y,h,new Rect(b.x+6+half,yy,half,15),"sw_role_ranged",Items.BOW,-1,role==1,true,()->defense(0,1,BlockPos.ZERO,ids));
                yy+=16;
            }
            String[] forms={"sw_form_line","sw_form_column","sw_form_spread"};
            Item[] icons={Items.IRON_BARS,Items.LADDER,Items.MAP};
            int unit=(b.w-43)/3;
            for(int i=0;i<forms.length;i++){
                final int choice=i;
                actionIcon(p,x,y,h,new Rect(b.x+4+i*(unit+1),yy,unit,13),forms[i],icons[i],-1,formation==i,true,()->formation=choice);
            }
            actionIcon(p,x,y,h,new Rect(b.x+b.w-30,yy,26,13),fastFormation?"sw_form_run":"sw_form_march",
                fastFormation?Items.FEATHER:Items.LEATHER_BOOTS,-1,fastFormation,true,()->fastFormation=!fastFormation);
            button(p,x,y,h,b.x+4,yy+15,b.w-8,14,"sw_attack_free",true,true,()->defense(2,0,BlockPos.ZERO,ids));
            String[] commands={"sw_follow","sw_return","sw_bell_guard","sw_stock_guard"};
            Item[] markers={Items.LEAD,Items.COMPASS,Items.BELL,Items.CHEST};
            int width=(b.w-8)/4;
            for(int i=0;i<4;i++){int c=i;
                actionIcon(p,x,y,h,new Rect(b.x+4+i*width,yy+31,width-1,15),commands[i],markers[i],-1,false,true,
                    ()->defense(c<2?4+c:6,c==3?1:0,BlockPos.ZERO,ids));
            }
        }
        void drawSelectedMarkers(PoseStack p){
            if(!selectMode()||selectedPeople.isEmpty())return;
            for(var t:targets){
                if(t.entity<0||!selectedPeople.contains(t.entity)||withinUI(t.x,t.y))continue;
                int x=(int)t.x,y=(int)t.y;
                fill(p,x-3,y-9,x+4,y-8,0xc0adf3ff);
                fill(p,x-2,y-8,x+3,y-7,0xf0adf3ff);
            }
        }
        @Override public void render(PoseStack pose,int x,int y,float delta){
            hud.clear();
            List<Component> hover=new ArrayList<>();
            drawSelectedMarkers(pose);
            layoutHud(pose,x,y,hover);
            var raidNotice=SettlementMod.ClientMessage.raid;
            if(raidNotice.phase()==SettlementRaids.WARNING&&raidNotice.seconds()>0){
                var warning=tr("sw_raid_warning",raidNotice.seconds());
                int w=Math.min(width-10,font.width(warning)+14),px=(width-w)/2,py=height-45;
                fill(pose,px,py,px+w,py+14,0xd031201b);
                centeredScaled(pose,warning,new Rect(px,py,w,14),0xffffd6a1);
            }

            drawInspector(pose,x,y,hover);
            if(residentCardOpen())drawResidentCard(pose,x,y,hover);
            if(mode==ITEM_RULE)drawWarehouseItems(pose,x,y,delta,hover);
            if(mode==CRAFT){
                int xx=cx(), yy=cy(), w=cw();
                card(pose,xx,yy,w,163,false);
                label(pose,mc.level.getBlockState(orderStation).getBlock().getName(),xx+8,yy+5,w-83,0xffe4c37f);
                button(pose,x,y,hover,xx+w-20,yy+1,17,15,"nav_exit",false,true,this::back);
                if(stationKind.cooks()){
                    var fuel=new Rect(xx+w-41,yy+1,19,16);
                    mc.getItemRenderer().renderGuiItem(new ItemStack(Items.COAL),fuel.x,fuel.y);
                    if(fuel.has(x,y))hover.add(tr("fuel_hint"));
                }
                search.render(pose,x,y,delta);
                if(search.getValue().isBlank()&&!search.isFocused())
                    label(pose,tr("craft_search"),xx+14,yy+22,w-29,0xffaebaa5);
                for(int i=0;i<countShown()&&offset+i<filtered.size();i++){
                    var it=filtered.get(offset+i);int ix=xx+8+i%columns()*20,iy=yy+38+i/columns()*20;
                    boolean over=x>=ix&&x<ix+20&&y>=iy&&y<iy+20;
                    card(pose,ix,iy,19,19,over||selectedItem==it);
                    mc.getItemRenderer().renderGuiItem(new ItemStack(it),ix+1,iy+1);
                    if(over)hover.add(it.getDescription());
                }
                button(pose,x,y,hover,xx+7,yy+82,17,16,"fewer",false,amount>1,()->amount=Math.max(1,amount-(hasShiftDown()?10:1)));
                font.draw(pose,Integer.toString(amount),xx+27,yy+86,0xffe8dec8);
                button(pose,x,y,hover,xx+46,yy+82,17,16,"more",false,amount<Crafting.REQ,()->amount=Math.min(Crafting.REQ,amount+(hasShiftDown()?10:1)));
                if(selectedItem!=Items.AIR){
                    mc.getItemRenderer().renderGuiItem(new ItemStack(selectedItem),xx+68,yy+82);
                    label(pose,selectedItem.getDescription(),xx+86,yy+86,w-147,0xffe8dec8);
                }
                button(pose,x,y,hover,xx+w-59,yy+82,53,16,"enqueue",selectedItem!=Items.AIR,selectedItem!=Items.AIR,()->craft(1,orderStation,Registry.ITEM.getId(selectedItem),amount));
                var rows=stationOrders();
                font.draw(pose,tr("queue",rows.size()),xx+8,yy+103,0xffc2ab7d);
                for(int i=0;i<Math.min(4,rows.size());i++){
                    var q=rows.get(i+Math.min(queueScroll,Math.max(0,rows.size()-4)));int ry=yy+114+i*11;
                    var label=q.left()+" × "+q.item().getDescription().getString();
                    font.draw(pose,font.plainSubstrByWidth(label,w-88),xx+8,ry,0xffe8dec8);
                    var status=tr("craft"+q.status());
                    font.draw(pose,font.plainSubstrByWidth(status.getString(),61),xx+w-77,ry,0xffcfb679);
                    font.draw(pose,"×",xx+w-15,ry,0xffedbb95);
                    if(x>=xx&&x<xx+w&&y>=ry&&y<ry+11)hover.add(Component.literal(label+" · ").append(status));
                }
            }
            if(stockVisible())drawStock(pose,x,y,hover);
            if(dataTab())drawManagement(pose,x,y,hover);
            if(worldTool()){
                Rect b=toolBanner();backdrop(pose,b);
                Component info=tr(tip);
                label(pose,info,b.x+5,b.y+5,b.w-26,0xffe6edf2);
                button(pose,x,y,hover,b.x+b.w-18,b.y+2,15,14,"nav_exit",false,true,this::back);
            }
            if(noticeUntil>mc.level.getGameTime()&&!notice.getString().isBlank()){
                var str=font.plainSubstrByWidth(notice.getString(),Math.max(30,width-21));
                int ww=font.width(str)+12,tx=(width-ww)/2;
                int noticeY=mode==DEMO?30:height-43;
                card(pose,tx,noticeY,ww,12,false);font.draw(pose,str,tx+6,noticeY+2,0xffe8d6a4);
            }
            if(hover.isEmpty()&&mouseCell!=null&&mousePlan!=null&&!withinUI(x,y)&&style<0&&mousePlan.active()){
                if(mouseCell.flag()>1&&mouseCell.flag()<4)hover.add(tr("reason"+mouseCell.flag()));
                for(var deficit:mousePlan.shortages().stream().limit(2).toList())
                    hover.add(tr("need_material",deficit.count(),Blueprints.block(deficit.type()).getName()));
            }
            if(selecting&&Math.hypot(mouseX-dragX,mouseY-dragY)>=4){
                int a=(int)Math.min(mouseX,dragX),b=(int)Math.min(mouseY,dragY),c=(int)Math.max(mouseX,dragX),d=(int)Math.max(mouseY,dragY);
                fill(pose,a,b,c,d,0x303baf90);fill(pose,a,b,c,b+1,0xff83e5b4);fill(pose,a,d-1,c,d,0xff83e5b4);
                fill(pose,a,b,a+1,d,0xff83e5b4);fill(pose,c-1,b,c,d,0xff83e5b4);
            }
            if(hover.isEmpty()&&combatTarget!=null&&!withinUI(x,y))hover.add(tr("sw_attack_target",combatTarget.getDisplayName()));
            if(!hover.isEmpty()&&!selecting&&!rotating)renderComponentTooltip(pose,hover,x,y);
        }
        boolean stockShown=true;
        long lastStockPoll=-101;
        int stockScroll;
        Warehouse.Category stockCategory;
        StockDisplay.Section stockSubgroup;
        StockSummary.View lastStock;
        List<StockDisplay.Group> stockGroups=List.of();
        List<StockLine> cachedStockLines=List.of();
        Warehouse.Category lastStockCategory;
        StockDisplay.Section lastStockSubgroup;
        int lastStockColumns;
        static final int STOCK_HEAD=12, STOCK_ICON=22, STOCK_LABEL=10;
        record StockLine(Warehouse.Category group,StockDisplay.Section section,long count,List<StockDisplay.Entry> items){
            int height(){return items.isEmpty()?STOCK_LABEL:STOCK_ICON;}
        }
        record StockWindow(List<StockLine> lines,int from,int end,int height,int maxScroll){}
        boolean stockVisible(){return stockShown&&mode==-1&&!inspection()&&SettlementMod.ClientMessage.layout.bell()!=null;}
        int stockWidth(){return Math.min(98,Math.max(31,width/3));}
        Rect stockBox(){return stockBox(stockWindow());}
        Rect stockBox(StockWindow window){
            int w=stockWidth();
            return new Rect(width-w-5,wy()+3,w,STOCK_HEAD+window.height()+2);
        }
        List<StockLine> stockLines(){
            var view=StockSummary.latest();
            int columns=Math.max(1,(stockWidth()-9)/STOCK_ICON);
            if(view==lastStock&&columns==lastStockColumns&&stockCategory==lastStockCategory&&stockSubgroup==lastStockSubgroup)
                return cachedStockLines;
            if(view!=lastStock){lastStock=view;stockGroups=view==null?List.of():StockDisplay.groups(view);}
            lastStockColumns=columns;lastStockCategory=stockCategory;lastStockSubgroup=stockSubgroup;
            var out=new ArrayList<StockLine>();
            for(var group:stockGroups){
                out.add(new StockLine(group.category(),null,group.count(),List.of()));
                if(group.category()!=stockCategory)continue;
                for(var sub:group.subgroups()){
                    if(group.category()!=Warehouse.Category.MISC){
                        out.add(new StockLine(group.category(),sub.section(),sub.count(),List.of()));
                        if(sub.section()!=stockSubgroup)continue;
                    }
                    var items=sub.items();
                    for(int i=0;i<items.size();i+=columns)
                        out.add(new StockLine(group.category(),sub.section(),0,items.subList(i,Math.min(i+columns,items.size()))));
                }
            }
            return cachedStockLines=List.copyOf(out);
        }
        StockWindow stockWindow(){
            var lines=stockLines();
            if(lines.isEmpty())return new StockWindow(lines,0,0,STOCK_LABEL,0);
            int budget=Math.max(STOCK_ICON,Math.min(153,height-wy()-STOCK_HEAD-30));
            int max=lines.size(), used=0;
            while(max>0&&used+lines.get(max-1).height()<=budget)used+=lines.get(--max).height();
            int from=Math.max(0,Math.min(stockScroll,max)),end=from,h=0;
            while(end<lines.size()&&h+lines.get(end).height()<=budget)h+=lines.get(end++).height();
            return new StockWindow(lines,from,end,h,max);
        }
        static String stockCountShort(long count){
            if(count>=1_000_000_000)return (count/1_000_000_000)+"G";
            if(count>=1_000_000)return (count/1_000_000)+"M";
            if(count>=10_000)return (count/1_000)+"k";
            return Long.toString(count);
        }
        void drawStock(PoseStack p,int x,int y,List<Component> h){
            var window=stockWindow();
            stockScroll=window.from();
            var box=stockBox(window);fadedPanel(p,box,false);
            var view=StockSummary.latest();
            label(p,tr("sw_stock_summary"),box.x+4,box.y+2,box.w-16,0xffd6eaf5);
            if(window.from()>0||window.end()<window.lines().size())
                font.draw(p,window.from()>0&&window.end()<window.lines().size()?":":window.from()>0?"^":"v",box.x+box.w-9,box.y+2,0xff8bcadb);
            if(new Rect(box.x,box.y,box.w,STOCK_HEAD).has(x,y)){
                h.add(tr("sw_stock_summary"));
                if(view!=null&&view.truncated())h.add(tr("sw_stock_limited"));
            }
            int yy=box.y+STOCK_HEAD;
            if(window.lines().isEmpty()){
                var empty=tr(view==null?"sw_factions_loading":"sw_stock_empty");
                label(p,empty,box.x+4,yy,box.w-8,0xffaebfce);
                if(new Rect(box.x,yy,box.w,STOCK_LABEL).has(x,y))h.add(empty);
                return;
            }
            for(int i=window.from();i<window.end();i++){
                var line=window.lines().get(i);
                if(line.items().isEmpty()){
                    boolean cat=line.section()==null,open=cat?stockCategory==line.group():stockSubgroup==line.section();
                    int inset=cat?3:9;
                    var r=new Rect(box.x+inset,yy,box.w-inset-3,STOCK_LABEL);
                    if(r.has(x,y))fadedPanel(p,r,true);
                    var title=tr(cat?"sw_stock_"+line.group().name().toLowerCase(java.util.Locale.ROOT):"sw_stock_sub_"+line.section().key);
                    var count=stockCountShort(line.count());
                    int countX=box.x+box.w-4-font.width(count);
                    font.draw(p,open?"-":"+",r.x,yy+1,0xff8bcadb);
                    label(p,title,r.x+8,yy+1,countX-r.x-10,cat?0xffdcecf4:0xffaecbd9);
                    font.draw(p,count,countX,yy+1,0xffddebf2);
                    if(r.has(x,y))h.add(Component.empty().append(title).append(" ("+line.count()+")"));
                    hud.add(new Control(r,true,()->{
                        if(cat){stockCategory=open?null:line.group();stockSubgroup=null;}
                        else stockSubgroup=open?null:line.section();
                    }));
                }else{
                    for(int col=0;col<line.items().size();col++){
                        var entry=line.items().get(col);
                        var r=new Rect(box.x+7+col*STOCK_ICON,yy,STOCK_ICON-1,STOCK_ICON-1);
                        fadedPanel(p,r,r.has(x,y));
                        mc.getItemRenderer().renderGuiItem(entry.icon(),r.x+2,r.y);
                        centeredScaled(p,Component.literal(stockCountShort(entry.count())),new Rect(r.x,r.y+14,r.w,7),0xfff0f7fa);
                        if(r.has(x,y))h.add(Component.empty().append(entry.icon().getHoverName()).append(" ("+entry.count()+")"));
                    }
                }
                yy+=line.height();
            }
        }
        final java.util.LinkedHashSet<Integer> railSelected=new java.util.LinkedHashSet<>();
        long lastCardPoll=-100;
        int railOffset=0;
        static final net.minecraft.resources.ResourceLocation RESIDENT_PORTRAIT=
            new net.minecraft.resources.ResourceLocation("minecraft","textures/entity/villager/villager.png");
        boolean railVisible(){return mode==-1&&!inspection()&&!SettlementMod.ClientMessage.work.residents().isEmpty();}
        boolean residentCardOpen(){return railVisible()&&!railSelected.isEmpty();}
        int railRows(){return Math.max(1,Math.min(8,(height-wy()-90)/16));}
        Rect residentRailBox(){return new Rect(5,wy()+3,Math.min(92,width/4),Math.min(railRows(),SettlementMod.ClientMessage.work.residents().size())*16);}
        Rect residentCardBox(){
            var rail=residentRailBox();
            int w=Math.min(168,width-rail.w-18),h=railSelected.size()==1?102:37;
            return new Rect(rail.x+rail.w+3,rail.y,w,h);
        }
        void requestResidentCard(){
            if(railSelected.size()!=1)return;
            lastCardPoll=mc.level.getGameTime();
            SettlementMod.WIRE.sendToServer(new ResidentCards.Order(0,List.copyOf(railSelected)));
        }
        void pickResident(int number){
            if(!hasShiftDown()){railSelected.clear();railSelected.add(number);}
            else if(!railSelected.remove(number))railSelected.add(number);
            if(railSelected.size()==1){ResidentCards.current=null;requestResidentCard();}
        }
        void drawResidentRail(PoseStack p,int x,int y,List<Component> h){
            var rows=SettlementMod.ClientMessage.work.residents();
            var box=residentRailBox();int visible=railRows(),i=0;
            railOffset=Math.min(railOffset,Math.max(0,rows.size()-visible));
            for(var row:rows.subList(railOffset,Math.min(rows.size(),railOffset+visible))){
                int yy=box.y+i++*16;
                var resident=resident(row.number());
                var status=resident==null?tr("sw_not_loaded"):Component.translatable(SettlementMod.PREFIX+
                    SettlementMod.ClientMessage.colony.people().getOrDefault(resident.getId(),"waiting"));
                var name=residentName(row.number());
                Rect r=new Rect(box.x,yy,box.w,15);
                fadedPanel(p,r,r.has(x,y)||railSelected.contains(row.number()));
                hud.add(new Control(r,resident!=null,()->pickResident(row.number())));
                RenderSystem.setShaderTexture(0,RESIDENT_PORTRAIT);
                RenderSystem.setShaderColor(1f,1f,1f,1f);
                blit(p,r.x+2,yy+2,10,11,8f,8f,8,10,64,64);
                label(p,name,r.x+14,yy+3,box.w-16,0xffe6edf2);
                if(r.has(x,y)){h.add(name);h.add(status);}
            }
        }
        void residentStack(PoseStack p,ItemStack stack,int x,int y,int mx,int my,List<Component> h){
            fill(p,x,y,x+16,y+16,0xc7313c44);
            if(stack.isEmpty())return;
            mc.getItemRenderer().renderGuiItem(stack,x,y);
            mc.getItemRenderer().renderGuiItemDecorations(font,stack,x,y);
            if(new Rect(x,y,17,17).has(mx,my))h.add(stack.getHoverName());
        }
        void drawResidentCard(PoseStack p,int x,int y,List<Component> h){
            var box=residentCardBox();backdrop(p,box);
            dismissIcon(p,x,y,h,new Rect(box.x+box.w-17,box.y+1,15,13),railSelected::clear);
            boolean group=railSelected.size()>1;
            int number=railSelected.iterator().next();var w=resident(number);
            label(p,group?tr("inspect_people",railSelected.size()):residentName(number),box.x+5,box.y+5,box.w-22,0xffe4edf4);
            var view=ResidentCards.current;
            if(!group&&w!=null){
                int sat=SettlementMod.ClientMessage.work.residents().stream().filter(r->r.number()==number).mapToInt(SettlementMod.PriorityRow::satiety).findFirst().orElse(-1);
                var hp=tr("sw_card_health",(int)Math.ceil(w.getHealth()),(int)Math.ceil(w.getMaxHealth()),Math.max(0,sat));
                label(p,hp,box.x+5,box.y+16,box.w-22,0xffd5ecdf);
                if(new Rect(box.x+4,box.y+14,box.w-8,11).has(x,y))h.add(hp);
                var effects=view!=null&&view.number()==number?view.effects():List.<Component>of();
                var effect=tr(effects.isEmpty()?"sw_card_no_effect":"sw_card_effects",effects.size());
                label(p,effect,box.x+5,box.y+26,box.w-10,0xffbdc8da);
                if(new Rect(box.x+4,box.y+24,box.w-8,11).has(x,y))h.addAll(effects);
                int cols=Math.max(1,Math.min(9,(box.w-10)/17));
                int pos=0;
                for(var slot:net.minecraft.world.entity.EquipmentSlot.values()){
                    residentStack(p,w.getItemBySlot(slot),box.x+5+pos*17,box.y+36,x,y,h);pos++;
                    if(pos>=cols)break;
                }
                if(view!=null&&view.number()==number)for(int i=0;i<Math.min(view.cargo().size(),cols*2);i++)
                    residentStack(p,view.cargo().get(i),box.x+5+(i%cols)*17,box.y+53+(i/cols)*17,x,y,h);
            }
            var ids=List.copyOf(railSelected);
            var allWar=SettlementMod.ClientMessage.work.wartime();
            boolean anyDraft=ids.stream().map(this::resident).anyMatch(a->a!=null&&a.drafted()),
                    anyPeace=ids.stream().map(this::resident).anyMatch(a->a!=null&&!a.drafted());
            int yy=box.y+box.h-15,half=(box.w-10)/2;
            if(allWar&&new Rect(box.x,yy,box.w,15).has(x,y))h.add(tr("sw_card_global_war"));
            button(p,x,y,h,box.x+3,yy,half,13,"sw_card_draft",false,anyPeace&&!allWar,()->sendDraft(1,ids));
            button(p,x,y,h,box.x+6+half,yy,half,13,"sw_card_undraft",false,anyDraft,()->sendDraft(2,ids));
        }
        void sendDraft(int action,List<Integer> ids){
            SettlementMod.WIRE.sendToServer(new ResidentCards.Order(action,ids));
        }
        Worker resident(int number){
            for(var row:SettlementMod.ClientMessage.work.residents())
                if(row.number()==number&&row.entity()>=0&&mc.level.getEntity(row.entity()) instanceof Worker w)return w;
            return null;
        }
        Component residentName(int number){
            var w=resident(number);
            return w!=null?w.getName():Component.translatable("settlementworkers.worker_name",number);
        }
        void drawManagement(PoseStack p,int x,int y,List<Component> h){
            int xx=wx(),yy=wy(),w=ww();
            backdrop(p,new Rect(xx,yy,w,workHeight()));
            int tab=0;while(tab<TABS.length-1&&TABS[tab]!=mode)tab++;
            label(p,tr(TAB_NAMES[tab]),xx+6,yy+5,w-34,0xffd6eaf5);
            dismissIcon(p,x,y,h,new Rect(xx+w-17,yy+1,15,13),this::back);
            switch(mode){
                case WORK->drawWorks(p,x,y,h);
                case SCHEDULE->drawSchedule(p,x,y,h);
                case CHOICES->drawChoices(p,x,y,h);
                case FACTIONS->drawFactions(p,x,y,h);
                default->label(p,tr("sw_research_wip"),xx+7,yy+27,w-14,0xffaebfce);
            }
        }
        static int scheduleColor(int i){return switch(i){
            case Routine.WORK->0xffe89b63;case Routine.SLEEP->0xff8a82dc;case Routine.FREE->0xffe5cf60;
            case Routine.SPECIALTY->0xff69c892;default->0xffbbcdd4;
        };}
        void drawSchedule(PoseStack p,int x,int y,List<Component> h){
            var view=SettlementMod.ClientMessage.work;var rows=view.residents();int xx=wx(),yy=wy(),ww=ww();
            Item[] legend={Items.IRON_PICKAXE,Items.WHITE_BED,Items.CAKE,Items.CLOCK,Items.NAME_TAG};
            for(int i=0;i<5;i++){
                final int m=i;var r=new Rect(xx+5+i*15,yy+14,14,13);
                control(p,x,y,h,r,null,null,brush==m,true,()->brush=m);
                compactItem(legend[i],r,10);
                fill(p,r.x+2,r.y+11,r.x+r.w-2,r.y+12,scheduleColor(m));
                if(r.has(x,y))h.add(tr("sw_slot_"+m));
            }
            actionIcon(p,x,y,h,new Rect(xx+ww-24,yy+15,18,13),view.routine()?"sw_schedule_on":"sw_schedule_off",Items.REDSTONE_TORCH,
                -1,view.routine(),true,()->sendWork(7,0,view.routine()?0:1,BlockPos.ZERO,BlockPos.ZERO));
            int start=clockStart(),cell=clockCell();
            for(int hour=0;hour<24;hour++){
                if(hour%3!=0&&cell<12)continue;
                String title=Integer.toString(hour);float scale=.72f;
                p.pushPose();
                p.translate(start+hour*cell+(cell-font.width(title)*scale)*.5,yy+28,0);
                p.scale(scale,scale,1);font.draw(p,title,0,0,0xffbfd1de);p.popPose();
            }
            if(rows.isEmpty())label(p,tr("priorities_no_residents"),xx+5,yy+36,ww-10,0xffcbc7a8);
            for(int i=0;i<Math.min(rows.size(),rowsShown());i++){
                var row=rows.get(rowStart(rows.size())+i);int py=yy+tableHead()+i*15,number=row.number();
                label(p,residentName(number),xx+5,py+4,start-xx-8,0xffe3edf3);
                for(int hour=0;hour<24;hour++){
                    final int slot=hour;
                    Rect r=new Rect(start+hour*cell,py,Math.max(1,cell-1),10);
                    int m=strokeRow==number&&hour>=Math.min(strokeFirst,strokeEnd)&&hour<=Math.max(strokeFirst,strokeEnd)?brush:row.schedule()[(hour+18)%24];
                    fill(p,r.x,r.y,r.x+r.w,r.y+r.h,scheduleColor(m));if(r.has(x,y)){
                        fill(p,r.x,r.y,r.x+r.w,r.y+1,0xffffffff);
                        h.add(Component.literal(String.format(java.util.Locale.ROOT,"%02d:00",hour)));h.add(tr("sw_slot_"+m));
                    }
                    hud.add(new Control(r,true,()->{strokeRow=number;strokeFirst=strokeEnd=slot;}));
                }
                int right=xx+ww-31;
                actionIcon(p,x,y,h,new Rect(right,py,13,14),"sw_copy_row",Items.PAPER,-1,scheduleCopy==number,true,()->scheduleCopy=number);
                actionIcon(p,x,y,h,new Rect(right+14,py,13,14),"sw_paste_row",Items.WRITABLE_BOOK,-1,false,scheduleCopy>=0&&scheduleCopy!=number,
                    ()->sendWork(18,0,0,new BlockPos(number,0,0),new BlockPos(scheduleCopy,0,0)));
            }
        }
        void sendChoice(int row,int field,String id){
            if(mc.getConnection()!=null)SettlementMod.WIRE.sendToServer(new SettlementMod.ChoiceOrder(row,field,id));
        }
        static Item choiceItem(String id){
            var key=net.minecraft.resources.ResourceLocation.tryParse(id);
            return id.isEmpty()||key==null?Items.AIR:Registry.ITEM.get(key);
        }
        void selectChoice(int number,int field){
            choicePerson=number;choiceField=field;choiceOffset=0;
            choiceOptions=Registry.ITEM.stream().filter(it->ResidentChoices.accepts(field,it))
                .sorted(java.util.Comparator.comparing(i->i.getDescription().getString(),String.CASE_INSENSITIVE_ORDER)).toList();
        }
        void drawChoices(PoseStack p,int x,int y,List<Component> h){
            int xx=wx(),yy=wy(),w=ww();var view=SettlementMod.ClientMessage.work;var rows=view.residents();
            if(choiceField>=0){
                button(p,x,y,h,xx+5,yy+18,Math.min(w-25,124),15,"sw_choice_auto",false,true,()->{sendChoice(choicePerson,choiceField,"");choiceField=-1;});
                button(p,x,y,h,xx+w-20,yy+18,16,15,"nav_exit",false,true,()->choiceField=-1);
                int cols=Math.max(1,(w-10)/20), maxRows=Math.max(1,(workHeight()-39)/19);
                int at=Math.min(choiceOffset,Math.max(0,choiceOptions.size()-cols*maxRows));
                for(int i=0;i<cols*maxRows&&at+i<choiceOptions.size();i++){
                    var item=choiceOptions.get(at+i);Rect r=new Rect(xx+5+i%cols*20,yy+36+i/cols*19,18,17);
                    control(p,x,y,h,r,null,item,false,true,()->{sendChoice(choicePerson,choiceField,Registry.ITEM.getKey(item).toString());choiceField=-1;});
                    if(r.has(x,y))h.add(item.getDescription());
                }
                return;
            }
            if(rows.isEmpty())label(p,tr("priorities_no_residents"),xx+5,yy+37,w-10,0xffcbc7a8);
            int start=xx+Math.min(96,w/4),cell=Math.min(54,Math.max(12,(xx+w-start-32)/8));
            Item[] icons={Items.BREAD,Items.IRON_SWORD,Items.SHIELD,Items.IRON_HELMET,Items.IRON_CHESTPLATE,Items.IRON_LEGGINGS,Items.IRON_BOOTS};
            for(int j=0;j<7;j++){
                Rect r=new Rect(start+cell*(j+1),yy+16,cell-1,16);
                mc.getItemRenderer().renderGuiItem(new ItemStack(icons[j]),r.x+Math.max(0,(r.w-16)/2),r.y);
                if(r.has(x,y))h.add(tr("sw_choice_"+j));
            }
            label(p,tr("sw_choice_combat"),start,yy+20,cell-1,0xffbdcedd);
            for(int i=0;i<Math.min(rows.size(),rowsShown());i++){
                var row=rows.get(rowStart(rows.size())+i);int py=yy+36+i*15,number=row.number();
                var resident=resident(number);boolean loaded=row.satiety()>=0;
                label(p,residentName(number),xx+5,py+3,start-xx-7,0xffe3edf3);
                if(loaded){int sx=xx+5,bar=Math.max(1,start-sx-4);
                    fill(p,sx,py+11,sx+bar,py+13,0xff384551);
                    fill(p,sx,py+11,sx+bar*row.satiety()/100,py+13,0xff91bf70);
                    if(new Rect(sx,py,bar,16).has(x,y))h.add(tr("sw_satiety",row.satiety()));
                }
                Rect role=new Rect(start,py,cell-1,14);
                control(p,x,y,h,role,null,row.combat()==0?Items.IRON_SWORD:Items.BOW,false,loaded&&view.wartime(),
                    ()->sendChoice(number,7,row.combat()==0?"1":"0"));
                if(role.has(x,y))h.add(tr(row.combat()==0?"sw_role_melee":"sw_role_ranged"));
                for(int j=0;j<7;j++){
                    int field=j;String pref=row.choices()[field];Item item=choiceItem(pref);
                    ItemStack equipped=ItemStack.EMPTY;
                    if(resident!=null&&field!=0){
                        var equipment=switch(field){
                            case 1->net.minecraft.world.entity.EquipmentSlot.MAINHAND;case 2->net.minecraft.world.entity.EquipmentSlot.OFFHAND;
                            case 3->net.minecraft.world.entity.EquipmentSlot.HEAD;case 4->net.minecraft.world.entity.EquipmentSlot.CHEST;
                            case 5->net.minecraft.world.entity.EquipmentSlot.LEGS;default->net.minecraft.world.entity.EquipmentSlot.FEET;
                        };
                        equipped=resident.getItemBySlot(equipment);
                    }
                    Rect r=new Rect(start+cell*(j+1),py,cell-1,14);
                    control(p,x,y,h,r,item==Items.AIR&&equipped.isEmpty()?Component.literal("·"):null,item!=Items.AIR?item:equipped.isEmpty()?null:equipped.getItem(),!pref.isEmpty(),loaded,
                        ()->selectChoice(number,field));
                    if(r.has(x,y)){
                        h.add(tr("sw_choice_"+field));h.add(item==Items.AIR?tr("sw_choice_auto"):item.getDescription());
                        if(!equipped.isEmpty())h.add(tr("sw_equipped",equipped.getHoverName()));
                    }
                }
                int right=xx+w-31;
                actionIcon(p,x,y,h,new Rect(right,py,13,14),"sw_copy_row",Items.PAPER,-1,choicesCopy==number,loaded,()->choicesCopy=number);
                actionIcon(p,x,y,h,new Rect(right+14,py,13,14),"sw_paste_row",Items.WRITABLE_BOOK,-1,false,loaded&&choicesCopy>=0&&choicesCopy!=number,
                    ()->sendChoice(number,9,Integer.toString(choicesCopy)));
            }
        }
        void drawFactions(PoseStack p,int x,int y,List<Component> h){
            int xx=wx(),yy=wy(),w=ww();
            actionIcon(p,x,y,h,new Rect(xx+w-35,yy+1,16,13),"sw_factions_refresh",Items.COMPASS,-1,false,true,()->{factionOffset=0;SettlementFactions.request();});
            boolean owned=SettlementMod.ClientMessage.layout.bell()!=null;
            if(renameFaction){
                search.render(p,x,y,0);
                if(search.getValue().isBlank()&&!search.isFocused())label(p,tr("sw_factions_rename"),xx+8,yy+23,w-56,0xffbbd0dc);
                button(p,x,y,h,xx+w-43,yy+20,37,14,"sw_factions_save",false,owned,()->{
                    sendChoice(0,8,search.getValue());renameFaction=false;search.setValue("");arrangeSearch();
                });
            } else button(p,x,y,h,xx+6,yy+20,Math.min(w-12,112),14,"sw_factions_rename",false,owned,()->{
                renameFaction=true;search.setValue("");arrangeSearch();setFocused(search);search.setFocused(true);
            });
            var data=SettlementFactions.latest();
            if(data==null){label(p,tr("sw_factions_loading"),xx+7,yy+40,w-14,0xffa9c5d5);return;}
            var threat=tr("sw_threat_"+data.threat().name().toLowerCase(java.util.Locale.ROOT),data.enemies());
            label(p,tr("sw_bandits",threat),xx+7,yy+39,w-14,0xffe7b087);
            label(p,tr("sw_factions_players"),xx+7,yy+51,w-14,0xffa9c5d5);
            if(data.settlements().isEmpty())label(p,tr("sw_factions_empty"),xx+7,yy+65,w-14,0xffd4e5ee);
            int visible=Math.max(1,(workHeight()-62)/10), from=Math.min(factionOffset,Math.max(0,data.settlements().size()-visible));
            for(int i=0;i<visible&&i+from<data.settlements().size();i++){
                var e=data.settlements().get(i+from);
                var owner=e.owner().isBlank()?tr("sw_factions_unknown"):Component.literal(e.owner());
                var name=e.name().isBlank()?tr("sw_factions_default_name",owner):Component.literal(e.name());
                var line=tr("sw_factions_entry",name,owner);
                int dy=yy+63+i*10;
                label(p,line,xx+7,dy,w-14,e.online()?0xffd4e5ee:0xffaebcc7);
                if(new Rect(xx+7,dy,w-14,11).has(x,y))h.add(line);
            }
        }
        void compactItem(Item item,Rect r,int maximum){
            int size=Math.min(maximum,Math.min(r.w,r.h)-1);if(size<1)return;
            var model=RenderSystem.getModelViewStack();model.pushPose();
            model.translate(r.x+(r.w-size)*.5,r.y+(r.h-size)*.5,0);
            model.scale(size/16f,size/16f,1);RenderSystem.applyModelViewMatrix();
            try{mc.getItemRenderer().renderGuiItem(new ItemStack(item),0,0);}
            finally{model.popPose();RenderSystem.applyModelViewMatrix();}
        }
        int startOfJobs(){return wx()+Math.min(61,ww()/4);}
        int jobCell(){return Math.max(3,Math.min(12,(wx()+ww()-4-startOfJobs())/WorkPriorities.COLUMNS.size()));}
        Rect rankCell(int j,int row){return new Rect(startOfJobs()+j*jobCell(),wy()+tableHead()+row*15,jobCell()-1,13);}
        boolean changePriority(double x,double y,boolean increase){
            if(!workPanel(x,y)||x<startOfJobs())return false;
            var work=SettlementMod.ClientMessage.work;var rows=work.residents();
            for(int i=0;i<Math.min(rows.size(),rowsShown());i++)for(int j=0;j<WorkPriorities.COLUMNS.size();j++){
                if(!rankCell(j,i).has(x,y))continue;
                var row=rows.get(rowStart(rows.size())+i);var worker=resident(row.number());
                if(!work.wartime()&&(worker==null||!worker.drafted())){
                    int job=WorkPriorities.COLUMNS.get(j).ordinal(),rank=row.levels()[job];
                    int next=increase?(rank==0?WorkPriorities.LOWEST:Math.max(WorkPriorities.HIGHEST,rank-1)):
                        (rank==0||rank==WorkPriorities.LOWEST?0:rank+1);
                    if(next!=rank)sendWork(0,job,next,new BlockPos(row.number(),0,0),BlockPos.ZERO);
                }
                return true;
            }
            return false;
        }
        Item workIcon(WorkPriorities.Kind kind){return switch(kind){
            case CRAFT->Items.CRAFTING_TABLE;case BUILD->Items.BRICKS;case FARM->Items.IRON_HOE;case FOREST->Items.IRON_AXE;
            case MINE->Items.IRON_PICKAXE;case HAUL->Items.CHEST_MINECART;case HUSBANDRY->Items.HAY_BLOCK;
            case COOK->Items.COOKED_BEEF;case SMITH->Items.ANVIL;case CARPENTRY->Items.OAK_PLANKS;case TAILOR->Items.SHEARS;
            case ALCHEMY->Items.BREWING_STAND;case STONECUTTING->Items.STONECUTTER;case HARVEST->Items.WHEAT;
            case FIRE->Items.WATER_BUCKET;case FISH->Items.FISHING_ROD;case PATIENT->Items.WHITE_BED;case MEDICINE->Items.HONEY_BOTTLE;
            case HUNT->Items.BOW;case TRAIN->Items.IRON_SWORD;case FORAGE->Items.SWEET_BERRIES;
        };}
        void drawWorks(PoseStack p,int x,int y,List<Component> h){
            int xx=wx(),yy=wy(),w=ww();var work=SettlementMod.ClientMessage.work;var rows=work.residents();
            int start=startOfJobs(),n=WorkPriorities.COLUMNS.size(),cell=jobCell();
            for(int j=0;j<n;j++){
                var kind=WorkPriorities.COLUMNS.get(j);
                var r=new Rect(start+j*cell,yy+15,cell-1,15);
                compactItem(workIcon(kind),r,11);
                if(r.has(x,y))h.add(tr("job_"+kind.name().toLowerCase(java.util.Locale.ROOT)));
            }
            if(new Rect(xx+5,yy+14,start-xx-6,16).has(x,y))h.add(tr(work.wartime()?"sw_war_on":"priority_click"));
            if(rows.isEmpty())label(p,tr("priorities_no_residents"),xx+7,yy+33,w-14,0xffcbc7a8);
            for(int i=0;i<Math.min(rowsShown(),rows.size());i++){
                var row=rows.get(i+rowStart(rows.size()));int py=yy+tableHead()+i*15;
                var name=residentName(row.number());
                label(p,Component.literal("№"+row.number()),xx+7,py+4,start-xx-39,0xffede3c6);
                if(new Rect(xx+5,py,start-xx-5,16).has(x,y)){
                    h.add(name);
                    if(row.role()>=0&&row.role()<WorkPriorities.KINDS.length)
                        h.add(tr("sw_job_role",tr("job_"+WorkPriorities.KINDS[row.role()].name().toLowerCase(java.util.Locale.ROOT))));
                }
                actionIcon(p,x,y,h,new Rect(start-35,py,15,14),"sw_choose_role",Items.NAME_TAG,-1,row.role()>=0,!work.wartime(),()->{
                    var eligible=WorkPriorities.COLUMNS.stream().filter(k->row.skills()[k.ordinal()]>=2).mapToInt(Enum::ordinal).toArray();
                    int idx=-1;for(int j=0;j<eligible.length;j++)if(eligible[j]==row.role())idx=j;
                    if(eligible.length>0)sendWork(13,idx+1==eligible.length?255:eligible[idx+1],0,new BlockPos(row.number(),0,0),BlockPos.ZERO);
                });
                actionIcon(p,x,y,h,new Rect(start-19,py,15,14),row.personal()==null?"sw_choose_personal":"sw_remove_personal",Items.CHEST,-1,
                    row.personal()!=null,!work.wartime()&&row.role()>=0,()->{
                        if(row.personal()!=null)sendWork(14,0,1,new BlockPos(row.number(),0,0),BlockPos.ZERO);
                        else {setMode(-1,"sw_pick_private");personalResident=row.number();}
                    });
                for(int j=0;j<n;j++){
                    int job=WorkPriorities.COLUMNS.get(j).ordinal(),rank=row.levels()[job];Rect r=rankCell(j,i);
                    card(p,r.x,r.y,r.w,r.h,rank==WorkPriorities.HIGHEST||r.has(x,y)&&!work.wartime());
                    if(rank!=0)centeredScaled(p,Component.literal(Integer.toString(rank)),r,work.wartime()?0xffa4a9ae:0xffe6edf2);
                    if(r.has(x,y)){h.add(tr("job_"+WorkPriorities.KINDS[job].name().toLowerCase(java.util.Locale.ROOT)));h.add(tr("priority"+rank));if(WorkerProfessions.skill(WorkPriorities.KINDS[job]))h.add(tr("sw_skill_level",row.skills()[job]));}
                }
            }
        }
    }
}
