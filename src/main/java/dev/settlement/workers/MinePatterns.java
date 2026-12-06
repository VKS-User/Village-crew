package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;

final class MinePatterns {
    enum Mode { VOLUME, STRAIGHT, SPIRAL, TERRACE, TUNNEL;
        static Mode of(int i){return i>=0&&i<values().length?values()[i]:VOLUME;}
    }
    record Plan(Mode mode,MineJob.Area area,int bottom,int surface,Set<BlockPos> cells){
        boolean contains(BlockPos p){return p.getY()>=bottom&&p.getY()<=surface
            &&SettlementMod.inFootprint(p,area.low(),area.high())&&(mode==Mode.VOLUME||cells.contains(p));}
    }
    static Plan of(Mode mode,MineJob.Area a,int depth,BlockPos origin){
        if(a==null||depth<1||depth>MineJob.MAX_DEPTH||a.low().getY()!=a.high().getY())return null;
        int x0=a.low().getX(),x1=a.high().getX(),z0=a.low().getZ(),z1=a.high().getZ(),y=a.low().getY();
        int width=x1-x0+1,len=z1-z0+1;
        var entry=origin!=null&&a.contains(origin)?origin:a.low();
        var cells=new HashSet<BlockPos>();
        switch(mode){
            case VOLUME -> {if(width*len<2)return null;}
            case TERRACE -> {
                if(width<2||len<2)return null;
                for(int i=0;i<depth;i++){
                    int in=Math.min(i/2,Math.min((width-2)/2,(len-2)/2));
                    for(int x=x0+in;x<=x1-in;x++)for(int z=z0+in;z<=z1-in;z++)cells.add(new BlockPos(x,y-i,z));
                }
            }
            case SPIRAL -> {
                if(width<3||len<3)return null;
                var ring=new ArrayList<BlockPos>();
                for(int x=x0;x<x1;x++)ring.add(new BlockPos(x,y,z0));
                for(int z=z0;z<z1;z++)ring.add(new BlockPos(x1,y,z));
                for(int x=x1;x>x0;x--)ring.add(new BlockPos(x,y,z1));
                for(int z=z1;z>z0;z--)ring.add(new BlockPos(x0,y,z));
                int start=0;
                for(int i=1;i<ring.size();i++)if(ring.get(i).distSqr(entry)<ring.get(start).distSqr(entry))start=i;
                for(int i=0;i<depth;i++){
                    var p=ring.get((start+i)%ring.size()).below(i);
                    for(int j=0;j<3&&p.getY()+j<=y;j++)cells.add(p.above(j));
                }
            }
            case STRAIGHT,TUNNEL -> {
                boolean east=width>=len;
                int steps=east?width:len,side=east?len:width,strips=mode==Mode.STRAIGHT?2:1;
                if(steps<depth||side<strips)return null;
                int along=east?entry.getX()-x0:entry.getZ()-z0,across=east?entry.getZ()-z0:entry.getX()-x0;
                int start=Math.max(0,Math.min(across,side-strips));
                boolean forward=along<=(steps-1)/2;
                for(int i=0;i<depth;i++)for(int j=0;j<strips;j++){
                    int n=forward?i:steps-1-i;
                    var p=new BlockPos(x0+(east?n:start+j),mode==Mode.TUNNEL?y-1:y-i,z0+(east?start+j:n));
                    for(int k=0;k<(mode==Mode.TUNNEL?2:3)&&p.getY()+k<=y;k++)cells.add(p.above(k));
                }
            }
        }
        return new Plan(mode,a,mode==Mode.TUNNEL?y-1:y-depth+1,y,Set.copyOf(cells));
    }
    static boolean access(Plan p,VolumeMine.Shaft shaft,BlockPos at){
        if(p.mode()==Mode.VOLUME||at.getY()<p.bottom()||at.getY()>p.surface())return false;
        int steps=p.mode()==Mode.TERRACE?Math.min((p.surface()-at.getY())/2,7)+1:1;
        for(int i=1;i<=steps;i++){
            var wanted=shaft.at(at.getY()).relative(shaft.facing(),i);
            if(SettlementMod.inFootprint(wanted,p.area().low(),p.area().high())&&at.equals(wanted))return true;
        }
        return false;
    }
}
