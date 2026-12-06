package dev.settlement.workers;

import java.util.Objects;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;

/**
 * The real creative screen, used exclusively as a block picker. Its native
 * rendering, creative tabs, search, scroll bar, and tooltips are unchanged.
 * It never changes game mode, installs a live inventory listener, or handles
 * a click with the vanilla inventory-changing implementation.
 */
public final class CreativeBlueprintPicker extends CreativeModeInventoryScreen {
    private static Screen entering;
    private final Screen returnTo;
    private final IntConsumer selected;
    private final LocalPlayer player;
    private boolean returning;

    private CreativeBlueprintPicker(LocalPlayer player, Screen returnTo, IntConsumer selected) {
        super(player);
        this.player=player;
        this.returnTo=returnTo;
        this.selected=selected;
        passEvents=false;
    }

    static boolean isTransitionFrom(Screen caller) {
        return entering==caller;
    }

    static boolean open(Screen returnTo, IntConsumer selected) {
        Objects.requireNonNull(returnTo);
        Objects.requireNonNull(selected);
        var mc=Minecraft.getInstance();
        var player=mc.player;
        if(mc.screen!=returnTo||mc.level==null||mc.gameMode==null||player==null
            ||!player.isAlive()||player.isSpectator()||player.containerMenu!=player.inventoryMenu
            ||!player.inventoryMenu.getCarried().isEmpty())return false;
        CreativeBlueprintPicker picker;
        // The vanilla constructor sets the client player's containerMenu. Keep
        // the picker menu private and restore the real menu before opening it.
        var realMenu=player.containerMenu;
        try {
            picker=new CreativeBlueprintPicker(player,returnTo,selected);
        } finally {
            player.containerMenu=realMenu;
        }
        entering=returnTo;
        try {
            mc.setScreen(picker);
        } finally {
            entering=null;
        }
        // Another mod may replace ScreenEvent.Opening with a different screen.
        if(mc.screen!=picker&&mc.screen!=returnTo)returnTo.removed();
        return mc.screen==picker;
    }

    @Override protected void slotClicked(Slot slot,int index,int button,ClickType click) {
        // Never invoke CreativeModeInventoryScreen.slotClicked: even on a
        // genuine creative player this is a blueprint pick, not an item grant.
        if(click!=ClickType.PICKUP||button!=0||slot==null
            ||index<0||index>=45||!(slot.container instanceof SimpleContainer)
            ||getSelectedTab()==CreativeModeTab.TAB_INVENTORY.getId())return;
        if(slot.getItem().getItem() instanceof BlockItem item){
            int kind=Blueprints.type(item.getBlock());
            if(kind>=0)finish(kind);
        }
    }

    private void finish(int kind) {
        var mc=Minecraft.getInstance();
        if(mc.screen!=this)return;
        if(mc.player!=player||mc.level==null||!player.isAlive()||player.isSpectator()){
            mc.setScreen(null);
            return;
        }
        returning=true;
        try {
            mc.setScreen(returnTo);
            if(mc.screen==returnTo&&kind>=0)selected.accept(kind);
        } finally {
            returning=false;
        }
    }

    @Override public void onClose(){
        // Do not call LocalPlayer.closeContainer; this is not a real menu.
        finish(-1);
    }

    @Override public void removed(){
        // The native implementation calls menu.removed(), which can clear the
        // real inventory cursor stack via ItemPickerMenu's delegation.
        if(minecraft!=null)minecraft.keyboardHandler.setSendRepeatsToGui(false);
        if(!returning)returnTo.removed();
    }
}
