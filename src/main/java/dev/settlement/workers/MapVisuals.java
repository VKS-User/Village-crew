package dev.settlement.workers;

import java.util.Objects;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** Local map view preferences. A snapshot is shared with asynchronous mesh compilation. */
public final class MapVisuals {
    private record Scope(int minX,int minZ,int size,int minRoofY,boolean foliage,boolean roofs){
        boolean includes(BlockPos p){
            return p.getX()>=minX&&p.getX()-minX<size&&p.getZ()>=minZ&&p.getZ()-minZ<size;
        }
    }

    private static boolean zones, foliage, roofs;
    private static volatile Scope view;
    private MapVisuals(){}

    static boolean zones(){return zones;}
    static boolean foliage(){return foliage;}
    static boolean roofs(){return roofs;}
    static void toggleZones(){zones=!zones;}
    static void toggleFoliage(Minecraft mc){foliage=!foliage;sync(mc);}
    static void toggleRoofs(Minecraft mc){roofs=!roofs;sync(mc);}
    static void enter(Minecraft mc){sync(mc);}
    static void exit(Minecraft mc){setView(mc,null);}

    static void sync(Minecraft mc){
        var layout=SettlementMod.ClientMessage.layout;
        var bell=layout.bell();
        if(!SliceState.camera||mc.level==null||bell==null||!foliage&&!roofs){setView(mc,null);return;}
        int chunks=Math.max(3,Math.min(8,layout.chunks()));
        int x=((bell.getX()>>4)-chunks/2)<<4, z=((bell.getZ()>>4)-chunks/2)<<4, size=chunks*16, y=bell.getY()+2;
        var current=view;
        if(current!=null&&current.minX==x&&current.minZ==z&&current.size==size&&current.minRoofY==y
            &&current.foliage==foliage&&current.roofs==roofs)return;
        setView(mc,new Scope(x,z,size,y,foliage,roofs));
    }

    private static void setView(Minecraft mc,Scope next){
        if(Objects.equals(view,next))return;
        view=next;
        if(mc.level!=null&&mc.levelRenderer!=null)mc.levelRenderer.allChanged();
    }

    static boolean hides(Level l,BlockPos p){
        return filtering(p)&&hides(p,l.getBlockState(p),l::getBlockState);
    }

    public static boolean filtering(BlockPos p){
        var s=view;
        return s!=null&&SliceState.camera&&s.includes(p);
    }

    public static boolean mayHide(BlockPos p,BlockState state){
        var s=view;
        return s!=null&&SliceState.camera&&s.includes(p)
            &&(s.foliage&&MapVisualRules.foliage(state)||s.roofs&&MapVisualRules.roofCandidate(p,state,s.minRoofY));
    }

    public static boolean hides(BlockPos p,BlockState state,Function<BlockPos,BlockState> raw){
        var s=view;
        return s!=null&&SliceState.camera&&s.includes(p)
            &&(s.foliage&&MapVisualRules.foliage(state)||s.roofs&&MapVisualRules.roof(p,state,s.minRoofY,raw));
    }
}
