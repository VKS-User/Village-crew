package dev.settlement.workers;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class DebugWandScreen extends Screen {
    private final boolean bell;
    private int confirm=-1,power=1;
    DebugWandScreen(boolean bell){super(SettlementClient.tr("debug_menu"));this.bell=bell;}
    @Override public boolean isPauseScreen(){return false;}
    @Override protected void init(){
        int x=width/2-132,y=Math.max(24,height/2-80);
        int[] codes=bell?new int[]{26,27,28,29}:new int[]{20,21,22,23,24,25,26,27,28,29};
        for(int i=0;i<codes.length;i++){
            int action=codes[i];
            addRenderableWidget(new Button(x+(i%2)*134,y+(i/2)*22,130,19,SettlementClient.tr("debug_action_"+action),b->{
                if(action>=26&&action<=28&&confirm!=action){confirm=action;b.setMessage(SettlementClient.tr("debug_confirm"));return;}
                SettlementMod.WIRE.sendToServer(new SettlementMod.ZoneSettings(action,action==24?power*3:power));
                onClose();
            }));
        }
        addRenderableWidget(new Button(x,y+113,130,19,SettlementClient.tr("debug_strength",power),b->{
            power=power%3+1;b.setMessage(SettlementClient.tr("debug_strength",power));
        }));
        addRenderableWidget(new Button(x+134,y+113,130,19,SettlementClient.tr("nav_exit"),b->onClose()));
    }
    @Override public void render(PoseStack pose,int x,int y,float a){
        renderBackground(pose);
        drawCenteredString(pose,font,title,width/2,Math.max(8,height/2-98),0xffffffff);
        super.render(pose,x,y,a);
    }
}
