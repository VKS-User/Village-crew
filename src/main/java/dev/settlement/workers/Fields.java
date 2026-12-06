package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;

final class Fields {
    static final int MAX=12;
    enum Crop {
        WHEAT(Blocks.WHEAT,Items.WHEAT_SEEDS), CARROT(Blocks.CARROTS,Items.CARROT),
        POTATO(Blocks.POTATOES,Items.POTATO), BEET(Blocks.BEETROOTS,Items.BEETROOT_SEEDS),
        PUMPKIN(Blocks.PUMPKIN_STEM,Items.PUMPKIN_SEEDS,Blocks.PUMPKIN,Blocks.ATTACHED_PUMPKIN_STEM),
        MELON(Blocks.MELON_STEM,Items.MELON_SEEDS,Blocks.MELON,Blocks.ATTACHED_MELON_STEM),
        CANE(Blocks.SUGAR_CANE,Items.SUGAR_CANE), CACTUS(Blocks.CACTUS,Items.CACTUS);
        // Keep the original CropBlock reference for callers working specifically with annual crops.
        final CropBlock block;
        final Block plant,fruit,attached;
        final Item seed;
        Crop(Block plant,Item seed){this(plant,seed,null,null);}
        Crop(Block plant,Item seed,Block fruit,Block attached){
            this.block=plant instanceof CropBlock b?b:null;
            this.plant=plant;this.seed=seed;this.fruit=fruit;this.attached=attached;
        }
        boolean tilled(){return block!=null||fruit!=null;}
        boolean isColumn(){return this==CANE||this==CACTUS;}
    }
    static final Crop[] CROPS=Crop.values();
    record Plot(BlockPos low,BlockPos high,Crop crop){
        boolean contains(BlockPos at){return at.getY()==low.getY()&&at.getX()>=low.getX()&&at.getX()<=high.getX()&&at.getZ()>=low.getZ()&&at.getZ()<=high.getZ();}
        boolean overlaps(Plot p){return low.getY()==p.low.getY()&&low.getX()<=p.high.getX()&&high.getX()>=p.low.getX()&&low.getZ()<=p.high.getZ()&&high.getZ()>=p.low.getZ();}
        CompoundTag save(){var t=new CompoundTag();t.putLong("Low",low.asLong());t.putLong("High",high.asLong());t.putInt("Crop",crop.ordinal());return t;}
        static Plot load(CompoundTag t){
            var a=BlockPos.of(t.getLong("Low"));var b=BlockPos.of(t.getLong("High"));int i=t.getInt("Crop");
            return i<0||i>=CROPS.length?null:of(a,b,CROPS[i]);
        }
    }
    static Plot of(BlockPos a,BlockPos b,Crop crop){
        if(a.getY()!=b.getY()||Math.abs((long)a.getX()-b.getX())>=MAX||Math.abs((long)a.getZ()-b.getZ())>=MAX)return null;
        return new Plot(new BlockPos(Math.min(a.getX(),b.getX()),a.getY(),Math.min(a.getZ(),b.getZ())),
            new BlockPos(Math.max(a.getX(),b.getX()),a.getY(),Math.max(a.getZ(),b.getZ())),crop);
    }
    static boolean soil(ServerLevel l,BlockPos at){
        var s=l.getBlockState(at);
        return s.is(Blocks.DIRT)||s.is(Blocks.GRASS_BLOCK)||s.is(Blocks.FARMLAND);
    }
    static boolean fieldGround(ServerLevel l,BlockPos at){
        var s=l.getBlockState(at);
        return soil(l,at)||s.is(net.minecraft.tags.BlockTags.SAND)||s.is(net.minecraft.tags.BlockTags.DIRT);
    }
    static boolean ground(ServerLevel l,BlockPos at,Crop crop){
        var s=l.getBlockState(at);
        if(crop==Crop.CANE)return s.is(net.minecraft.tags.BlockTags.DIRT)||s.is(net.minecraft.tags.BlockTags.SAND);
        if(crop==Crop.CACTUS)return s.is(Blocks.SAND)||s.is(Blocks.RED_SAND);
        return soil(l,at);
    }

    static final int IRRIGATION_RADIUS=4, SOURCE_SPACING=6;

    static java.util.List<Integer> irrigationAxis(int lo,int hi){
        if(hi-lo<=2*IRRIGATION_RADIUS)return java.util.List.of((lo+hi)>>1);
        // Keep sources six blocks apart. With the current plot cap this needs at most two.
        int first=lo+Math.min(3,(hi-lo-SOURCE_SPACING)/2);
        return java.util.List.of(first,first+SOURCE_SPACING);
    }

    static boolean safeSource(ServerLevel l,Plot f,BlockPos p){
        if(!f.contains(p)||!soil(l,p)||!l.hasChunkAt(p)||!l.getBlockState(p.above()).isAir()
            ||!l.getFluidState(p.above()).isEmpty()||!l.getWorldBorder().isWithinBounds(p))return false;
        if(!l.getBlockState(p.below()).isFaceSturdy(l,p.below(),net.minecraft.core.Direction.UP))return false;
        for(var direction:net.minecraft.core.Direction.Plane.HORIZONTAL){
            var n=p.relative(direction);
            if(!l.hasChunkAt(n))return false;
            var state=l.getBlockState(n);
            if(!state.is(Blocks.FARMLAND)&&!state.isFaceSturdy(l,n,direction.getOpposite()))return false;
        }
        return true;
    }

    static boolean benefits(ServerLevel l,Plot f,BlockPos p){
        for(int x=Math.max(f.low.getX(),p.getX()-IRRIGATION_RADIUS);x<=Math.min(f.high.getX(),p.getX()+IRRIGATION_RADIUS);x++)
            for(int z=Math.max(f.low.getZ(),p.getZ()-IRRIGATION_RADIUS);z<=Math.min(f.high.getZ(),p.getZ()+IRRIGATION_RADIUS);z++){
                var cell=new BlockPos(x,p.getY(),z);
                if(!cell.equals(p)&&l.hasChunkAt(cell)&&soil(l,cell)&&!water(l,cell))return true;
            }
        return false;
    }

    static boolean water(ServerLevel l,BlockPos at){
        for(int dx=-IRRIGATION_RADIUS;dx<=IRRIGATION_RADIUS;dx++)for(int dz=-IRRIGATION_RADIUS;dz<=IRRIGATION_RADIUS;dz++){
            var p=at.offset(dx,0,dz);
            if(l.hasChunkAt(p)&&(l.getFluidState(p).is(FluidTags.WATER)||l.getFluidState(p.above()).is(FluidTags.WATER)))return true;
        }
        return false;
    }
}
