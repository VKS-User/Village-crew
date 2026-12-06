package dev.settlement.workers.mixin;

import dev.settlement.workers.CreativeBlueprintPicker;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.inventory.ContainerListener;
import net.minecraft.world.inventory.InventoryMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value=CreativeModeInventoryScreen.class,remap=false)
abstract class CreativePickerScreen {
    private boolean sw$isBlueprintPicker(){
        return (Object)this instanceof CreativeBlueprintPicker;
    }

    @Group(name="swPickerCreativeChecks",min=2,max=2)
    @Redirect(method={"init()V","containerTick()V"},
        at=@At(value="INVOKE",target="Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;hasInfiniteItems()Z"),
        remap=false,require=0)
    private boolean sw$catalogueOnly(MultiPlayerGameMode mode){
        return sw$isBlueprintPicker()||mode.hasInfiniteItems();
    }

    @Group(name="swPickerCreativeChecks",min=2,max=2)
    @Redirect(method={"m_7856_()V","m_181908_()V"},
        at=@At(value="INVOKE",target="Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;m_105290_()Z"),
        remap=false,require=0)
    private boolean sw$catalogueOnlySrg(MultiPlayerGameMode mode){
        return sw$isBlueprintPicker()||mode.hasInfiniteItems();
    }

    @Group(name="swPickerListener",min=1,max=1)
    @Redirect(method="init()V",
        at=@At(value="INVOKE",target="Lnet/minecraft/world/inventory/InventoryMenu;addSlotListener(Lnet/minecraft/world/inventory/ContainerListener;)V"),
        remap=false,require=0)
    private void sw$noInventorySync(InventoryMenu menu,ContainerListener listener){
        if(!sw$isBlueprintPicker())menu.addSlotListener(listener);
    }

    @Group(name="swPickerListener",min=1,max=1)
    @Redirect(method="m_7856_()V",
        at=@At(value="INVOKE",target="Lnet/minecraft/world/inventory/InventoryMenu;m_38893_(Lnet/minecraft/world/inventory/ContainerListener;)V"),
        remap=false,require=0)
    private void sw$noInventorySyncSrg(InventoryMenu menu,ContainerListener listener){
        if(!sw$isBlueprintPicker())menu.addSlotListener(listener);
    }
}
