package dev.settlement.workers;

import java.util.EnumMap;
import net.minecraft.nbt.CompoundTag;

final class WorkerProfessions {
    private static final int[] LEVEL_XP={0,8,24,55,110,200};
    private final EnumMap<WorkPriorities.Kind,Integer> xp=new EnumMap<>(WorkPriorities.Kind.class);
    private WorkPriorities.Kind specialty;
    static boolean skill(WorkPriorities.Kind kind){return kind!=null&&kind!=WorkPriorities.Kind.CRAFT;}
    int xp(WorkPriorities.Kind kind){return xp.getOrDefault(kind,0);}
    int level(WorkPriorities.Kind kind){
        int n=0,v=xp(kind);while(n+1<LEVEL_XP.length&&v>=LEVEL_XP[n+1])n++;return n;
    }
    void earn(WorkPriorities.Kind kind,int count){if(skill(kind)&&count>0)xp.put(kind,(int)Math.min(32767,(long)xp(kind)+count));}
    int ticks(WorkPriorities.Kind kind,int base){return Math.max(1,(int)Math.ceil(base/(1+.08*level(kind))));}
    WorkPriorities.Kind specialty(){return specialty;}
    boolean choose(WorkPriorities.Kind kind){
        if(kind!=null&&(!skill(kind)||level(kind)<2))return false;
        specialty=kind;return true;
    }
    void save(CompoundTag target){
        var n=new CompoundTag();xp.forEach((k,v)->n.putInt(k.name(),v));
        if(specialty!=null)n.putString("Specialty",specialty.name());target.put("SettlementSkills",n);
    }
    void load(CompoundTag source){
        var n=source.getCompound("SettlementSkills");xp.clear();specialty=null;
        for(var kind:WorkPriorities.KINDS)if(skill(kind))earn(kind,n.getInt(kind.name()));
        try{choose(WorkPriorities.Kind.valueOf(n.getString("Specialty")));}catch(IllegalArgumentException ignored){}
    }
}
