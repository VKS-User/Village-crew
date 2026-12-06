package dev.settlement.workers;

import java.util.*;

final class WorkPriorities {
    // Serialization and packet indexes depend on ordinal. Display order is explicit.
    enum Kind { CRAFT, BUILD, FARM, FOREST, MINE, HAUL, HUSBANDRY, COOK, SMITH, CARPENTRY, TAILOR, ALCHEMY, STONECUTTING, HARVEST, FIRE, FISH, PATIENT, MEDICINE, HUNT, TRAIN, FORAGE;
        boolean production(){return this==CRAFT||this==COOK||this==SMITH||this==CARPENTRY||this==TAILOR||this==ALCHEMY||this==STONECUTTING;}
    }
    static final Kind[] KINDS=Kind.values();
    static final List<Kind> COLUMNS=List.of(Kind.FIRE,Kind.PATIENT,Kind.MEDICINE,Kind.HUNT,Kind.FORAGE,Kind.FOREST,Kind.MINE,Kind.HARVEST,Kind.FARM,Kind.HUSBANDRY,Kind.BUILD,Kind.HAUL,Kind.CRAFT,Kind.COOK,Kind.SMITH,Kind.CARPENTRY,Kind.TAILOR,Kind.ALCHEMY,Kind.STONECUTTING,Kind.FISH,Kind.TRAIN);
    static final int HIGHEST=1, LOWEST=5, NORMAL=3;
    private final int[] levels=new int[KINDS.length];
    WorkPriorities(){Arrays.fill(levels,NORMAL);levels[Kind.FIRE.ordinal()]=0;levels[Kind.FISH.ordinal()]=0;levels[Kind.PATIENT.ordinal()]=0;levels[Kind.MEDICINE.ordinal()]=0;levels[Kind.HUNT.ordinal()]=0;levels[Kind.TRAIN.ordinal()]=0;refresh();}
    private List<Kind> ranking=COLUMNS;
    int get(Kind type){return levels[type.ordinal()];}
    int[] snapshot(){return levels.clone();}
    List<Kind> ranking(){return ranking;}
    void set(int index,int level){
        if(index<0||index>=levels.length||level<0||level>LOWEST)return;
        levels[index]=level;refresh();
    }
    void load(int[] data){load(data,false);}
    void load(int[] data,boolean legacy){
        for(int i=0;i<Math.min(data.length,levels.length);i++){
            int old=data[i];
            levels[i]=legacy?switch(old){case 1->5;case 2->3;case 3->1;default->0;}:Math.max(0,Math.min(LOWEST,old));
        }
        for(var kind:KINDS)if(kind.production()&&kind.ordinal()>=data.length&&data.length>0)
            levels[kind.ordinal()]=levels[Kind.CRAFT.ordinal()];
        if(data.length>0&&data.length<=Kind.HARVEST.ordinal())levels[Kind.HARVEST.ordinal()]=levels[Kind.FARM.ordinal()];
        refresh();
    }
    private void refresh(){
        // Stream sorting is stable: same rank follows the actual UI column order.
        ranking=COLUMNS.stream().filter(k->get(k)>0).sorted(Comparator.comparingInt(this::get)).toList();
    }
}
