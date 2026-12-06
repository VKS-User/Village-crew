package dev.settlement.workers;

import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

final class CargoLimit {
    static final int MAX=32;
    static int count(Container c){
        int n=0;
        for(int i=0;i<c.getContainerSize();i++)n+=c.getItem(i).getCount();
        return n;
    }
    static int count(Iterable<ItemStack> stacks){
        int n=0;for(var stack:stacks)n+=stack.getCount();return n;
    }
    /** Equal round-robin shares, passing unused room to the other eligible loads. */
    static int[] split(int room,int... demands){
        var amounts=new int[demands.length];
        int remaining=Math.max(0,Math.min(MAX,room));
        while(remaining>0){
            boolean moved=false;
            for(int i=0;i<demands.length&&remaining>0;i++)
                if(amounts[i]<demands[i]){amounts[i]++;remaining--;moved=true;}
            if(!moved)break;
        }
        return amounts;
    }
}
