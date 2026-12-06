package dev.settlement.workers;

import java.util.List;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import com.mojang.blaze3d.vertex.PoseStack;

/** Curated block shortcuts. Every choice uses the same draft tool as the vanilla picker. */
final class BuildQuickMenu extends Screen {
    private record Choice(Block block,String tip) {
        Component label(){return block.getName();}
        ItemStack icon(){return block.asItem().getDefaultInstance();}
    }
    private record Category(String key, Block icon,List<Choice> choices){}
    private static Choice choice(Block block,String desc){return new Choice(block,desc);}
    private static final Category[] CATEGORIES={
        new Category("workshop",Blocks.CRAFTING_TABLE,List.of(choice(Blocks.CRAFTING_TABLE,"table"),choice(Blocks.FURNACE,"furnace"),
            choice(Blocks.SMOKER,"smoker"),choice(Blocks.BLAST_FURNACE,"blast"),choice(Blocks.ANVIL,"anvil"),choice(Blocks.STONECUTTER,"stonecutter"),choice(Blocks.GRINDSTONE,"grindstone"))),
        new Category("storage",Blocks.CHEST,List.of(choice(Blocks.CHEST,"chest"),choice(Blocks.BARREL,"barrel"))),
        new Category("lighting",Blocks.LANTERN,List.of(choice(Blocks.TORCH,"torch"),choice(Blocks.LANTERN,"lantern"),choice(Blocks.SOUL_LANTERN,"soul_lantern"),choice(Blocks.REDSTONE_LAMP,"redstone_lamp"),choice(Blocks.GLOWSTONE,"glowstone"))),
        new Category("living",Blocks.RED_BED,List.of(choice(Blocks.RED_BED,"bed"),choice(Blocks.WHITE_BED,"bed"),choice(Blocks.BELL,"bell"),
            choice(Blocks.COMPOSTER,"composter"))),
        new Category("all",Blocks.BOOKSHELF,List.of())
    };
    private static final int STEP=25, BUTTON=22;
    private static Screen entering;
    private final Screen board;
    private final IntConsumer pick;
    private final Runnable nativePicker;
    private final net.minecraft.client.multiplayer.ClientLevel world;
    private int category;
    private boolean returning;

    private BuildQuickMenu(Screen board,IntConsumer pick,Runnable nativePicker) {
        super(tr("title"));
        this.board=board;
        this.pick=pick;
        this.nativePicker=nativePicker;
        world=Minecraft.getInstance().level;
    }
    static boolean open(Screen board,IntConsumer pick,Runnable nativePicker){
        var mc=Minecraft.getInstance();
        if(mc.screen!=board||mc.level==null||mc.player==null||!mc.player.isAlive()||mc.player.isSpectator())return false;
        var menu=new BuildQuickMenu(board,pick,nativePicker);
        entering=board;
        try{mc.setScreen(menu);}
        finally{entering=null;}
        if(mc.screen!=menu&&mc.screen!=board)board.removed();
        return mc.screen==menu;
    }
    static boolean isTransitionFrom(Screen caller){return caller==entering;}
    private static Component tr(String key){return Component.translatable("settlementworkers.buildquick."+key);}
    private int x(){return (width-6*STEP)/2;}
    private int y(){return Math.max(12,height-103);}
    private boolean hit(double px,double py,int x,int y){return px>=x&&px<x+BUTTON&&py>=y&&py<y+BUTTON;}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void tick(){
        if(minecraft.level!=world||minecraft.player==null||!minecraft.player.isAlive()||minecraft.player.isSpectator())
            minecraft.setScreen(null);
    }
    private void closeToBoard(Runnable task){
        if(minecraft.screen!=this)return;
        if(minecraft.level!=world||minecraft.player==null||!minecraft.player.isAlive()||minecraft.player.isSpectator()){
            minecraft.setScreen(null);
            return;
        }
        returning=true;
        try{minecraft.setScreen(board);}
        finally{returning=false;}
        if(minecraft.screen==board)task.run();
        else if(minecraft.screen!=this)board.removed();
    }
    @Override public void removed(){if(!returning)board.removed();}
    @Override public void onClose(){closeToBoard(()->{});}
    private void button(PoseStack pose,int x,int y,ItemStack icon,boolean selected,boolean hovered){
        fill(pose,x,y,x+BUTTON,y+BUTTON,selected?0xff97c7cb:hovered?0xff71858b:0xff354248);
        fill(pose,x+1,y+1,x+BUTTON-1,y+BUTTON-1,selected?0xff2a4d54:hovered?0xff2c3b42:0xff152125);
        itemRenderer.renderAndDecorateItem(icon,x+3,y+3);
    }
    @Override public void render(PoseStack pose,int mouseX,int mouseY,float partial){
        int x=x(),y=y();
        fill(pose,x-5,y-19,x+6*STEP+2,y+(1+(CATEGORIES[category].choices.size()+5)/6)*STEP+2,0xd018242a);
        drawString(pose,font,title,x,y-13,0xffdce9eb);
        List<net.minecraft.util.FormattedCharSequence> tooltip=List.of();
        for(int i=0;i<CATEGORIES.length;i++){
            var c=CATEGORIES[i];int left=x+i*STEP;
            boolean over=hit(mouseX,mouseY,left,y);
            button(pose,left,y,c.icon.asItem().getDefaultInstance(),i==category,over);
            if(over)tooltip=List.of(tr(c.key).getVisualOrderText());
        }
        var entries=CATEGORIES[category].choices;
        for(int i=0;i<entries.size();i++){
            int left=x+i%6*STEP,top=y+(1+i/6)*STEP;var entry=entries.get(i);boolean over=hit(mouseX,mouseY,left,top);
            button(pose,left,top,entry.icon(),false,over);
            if(over){
                var titleAndUse=new java.util.ArrayList<net.minecraft.util.FormattedCharSequence>();
                titleAndUse.add(entry.label().getVisualOrderText());
                titleAndUse.addAll(font.split(tr(entry.tip),Math.max(90,Math.min(190,width-25))));
                tooltip=titleAndUse;
            }
        }
        if(!tooltip.isEmpty())renderTooltip(pose,tooltip,mouseX,mouseY);
    }
    @Override public boolean mouseClicked(double mouseX,double mouseY,int button){
        if(button==1){onClose();return true;}
        if(button!=0)return true;
        int x=x(),y=y();
        for(int i=0;i<CATEGORIES.length;i++)if(hit(mouseX,mouseY,x+i*STEP,y)){
            click();
            if(i==CATEGORIES.length-1)closeToBoard(nativePicker);
            else category=i;
            return true;
        }
        var entries=CATEGORIES[category].choices;
        for(int i=0;i<entries.size();i++)if(hit(mouseX,mouseY,x+i%6*STEP,y+(1+i/6)*STEP)){
            int kind=Blueprints.type(entries.get(i).block);
            if(kind>=0){click();closeToBoard(()->pick.accept(kind));}
            return true;
        }
        return true;
    }
    private void click(){minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK,1));}
}
