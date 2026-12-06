package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

final class PersonalStorage {
    static boolean privateAt(ServerLevel l,SettlementData.Village v,BlockPos at){
        if(at==null)return false;
        var canonical=Stocks.canonical(l,at);
        return v.personalChests.values().stream().anyMatch(p->Stocks.canonical(l,p).equals(canonical));
    }
    static boolean own(ServerLevel l,SettlementData.Village v,UUID w,BlockPos at){
        var p=v.personalChests.get(w);
        return p!=null&&at!=null&&Stocks.canonical(l,p).equals(Stocks.canonical(l,at));
    }
    static boolean assign(ServerLevel l,SettlementData d,UUID owner,Worker worker,BlockPos at){
        var v=d.get(owner);
        if(v==null||!owner.equals(worker.getOwner())||!v.workerNumbers.containsKey(worker.getUUID()))return false;
        if(at==null){v.personalChests.remove(worker.getUUID());d.setDirty();return true;}
        if(worker.professions.specialty()==null||Stocks.at(l,v,at)==null)return false;
        var pos=Stocks.canonical(l,at);
        for(var col:d.villages.values()){
            if(Stocks.registered(l,col,pos))return false;
            for(var e:col.personalChests.entrySet())
                if(!e.getKey().equals(worker.getUUID())&&Stocks.canonical(l,e.getValue()).equals(pos))return false;
        }
        v.personalChests.put(worker.getUUID(),pos.immutable());v.invalidateWarehouses();d.setDirty();return true;
    }
    static BlockPos target(ServerLevel l,SettlementData.Village v,Worker w,Collection<ItemStack> cargo,Set<BlockPos> skip){
        var publicDepot=Stocks.depositTarget(l,v,w.blockPosition(),cargo,skip);
        if(publicDepot!=null)return publicDepot;
        var p=v.personalChests.get(w.getUUID());var c=Stocks.at(l,v,p);
        return c!=null&&!skip.contains(p)&&cargo.stream().anyMatch(s->Stocks.fits(c,s))?p:null;
    }
    static boolean canDeposit(ServerLevel l,SettlementData.Village v,Worker w,BlockPos p,Container c,Collection<ItemStack> cargo){
        return c!=null&&(own(l,v,w.getUUID(),p)?cargo.stream().anyMatch(s->Stocks.fits(c,s)):Stocks.canDeposit(l,v,p,c,cargo));
    }
    static void deposit(ServerLevel l,SettlementData.Village v,Worker w,BlockPos p,Container c,ItemStack s){
        if(c!=null&&own(l,v,w.getUUID(),p)){Worker.insert(c,s);c.setChanged();}
        else Stocks.deposit(l,v,p,c,s);
    }
}
