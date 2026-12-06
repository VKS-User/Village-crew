package dev.settlement.workers;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Personal timetable overrides are keyed by stable resident UUID, not loaded entity IDs. */
final class PerResidentSchedule {
    static final int HOURS=24;
    private static final int INHERIT=-1;
    private final Map<UUID,byte[]> rows=new HashMap<>();

    int mode(UUID worker,Routine.Schedule fallback,long time){
        int hour=(int)(Math.floorMod(time,Routine.DAY)/1000);
        var row=rows.get(worker);
        return row==null||row[hour]==INHERIT?fallback.hours[hour]:row[hour];
    }

    byte[] snapshot(UUID worker,Routine.Schedule fallback){
        var result=fallback.hours.clone();
        var row=rows.get(worker);
        if(row!=null)for(int i=0;i<HOURS;i++)if(row[i]!=INHERIT)result[i]=row[i];
        return result;
    }

    /** Inclusive range; reversed drags are equivalent to forward drags. */
    boolean paint(UUID worker,Routine.Schedule fallback,int from,int to,int mode){
        if(worker==null||from<0||from>=HOURS||to<0||to>=HOURS||mode<INHERIT||mode>Routine.SPECIALTY)return false;
        int first=Math.min(from,to),last=Math.max(from,to);
        if(mode==INHERIT&&!rows.containsKey(worker))return false;
        var row=rows.computeIfAbsent(worker,id->{
            var next=new byte[HOURS];Arrays.fill(next,(byte)INHERIT);return next;
        });
        boolean changed=false;
        for(int i=first;i<=last;i++)if(row[i]!=mode){row[i]=(byte)mode;changed=true;}
        clearEmpty(worker,row);
        return changed;
    }

    /** Take a snapshot of the effective row, including any inherited village hours. */
    boolean copy(UUID source,UUID destination,Routine.Schedule fallback){
        if(source==null||destination==null||source.equals(destination))return false;
        var next=snapshot(source,fallback);
        return !Arrays.equals(rows.put(destination,next),next);
    }

    void remove(UUID worker){rows.remove(worker);}

    CompoundTag save(){
        var n=new CompoundTag();
        rows.forEach((worker,row)->n.putByteArray(worker.toString(),row.clone()));
        return n;
    }

    void load(CompoundTag n){
        rows.clear();
        for(String key:n.getAllKeys()){
            if(!n.contains(key,Tag.TAG_BYTE_ARRAY))continue;
            UUID id;
            try{id=UUID.fromString(key);}catch(IllegalArgumentException ex){continue;}
            var stored=n.getByteArray(key);
            var row=new byte[HOURS];Arrays.fill(row,(byte)INHERIT);
            for(int i=0;i<Math.min(stored.length,HOURS);i++)
                if(stored[i]>=Routine.WORK&&stored[i]<=Routine.SPECIALTY)row[i]=stored[i];
            rows.put(id,row);
            clearEmpty(id,row);
        }
    }

    private void clearEmpty(UUID worker,byte[] row){
        for(byte hour:row)if(hour!=INHERIT)return;
        rows.remove(worker);
    }
}
