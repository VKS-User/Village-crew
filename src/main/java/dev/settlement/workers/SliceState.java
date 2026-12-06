package dev.settlement.workers;
import net.minecraft.core.BlockPos;
public final class SliceState {
    private SliceState(){}
    public static volatile boolean camera;
    public static volatile Slice view;
    public record Slice(int minX,int minZ,int limitY,int size){
        public Slice(int minX,int minZ,int limitY){this(minX,minZ,limitY,SettlementData.SIZE); }
        boolean hides(BlockPos p){return p.getY()>limitY&&p.getX()>=minX&&p.getX()<minX+size&&p.getZ()>=minZ&&p.getZ()<minZ+size;}
    }
    public static boolean hides(BlockPos p){var s=view;return s!=null&&s.hides(p);}
}
