package dev.settlement.workers;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraftforge.client.event.ScreenEvent;

final class ChestCamera {
    private record Session(SettlementClient.Board board,ClientLevel world,LocalPlayer player,long expires){
        boolean valid(Minecraft m){return m.level==world&&m.player==player&&player!=null&&player.isAlive()
            &&!player.isSpectator()&&m.getConnection()!=null&&m.getCameraEntity()==board.eye;}
    }
    private static Session pending,active;
    private static Screen chest;
    static void request(SettlementClient.Board board){
        var m=board.mc;pending=new Session(board,m.level,m.player,System.nanoTime()+5_000_000_000L);
    }
    static void opening(ScreenEvent.Opening e){
        var m=Minecraft.getInstance();
        if(pending!=null&&e.getCurrentScreen()==pending.board&&e.getNewScreen() instanceof ContainerScreen
            &&pending.valid(m)&&System.nanoTime()<=pending.expires){active=pending;chest=e.getNewScreen();pending=null;}
    }
    static boolean holds(SettlementClient.Board board){return active!=null&&active.board==board;}
    static void tick(Minecraft m){
        if(pending!=null&&(m.screen!=pending.board||!pending.valid(m)||System.nanoTime()>pending.expires))pending=null;
        if(active==null||m.screen==chest&&active.valid(m))return;
        var last=active;active=null;chest=null;
        if(m.screen==last.board)return;
        if(m.screen==null&&last.valid(m)){m.setScreen(last.board);if(m.screen==last.board)return;}
        last.board.removed();
    }
}
