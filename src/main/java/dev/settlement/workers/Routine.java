package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.phys.Vec3;

final class Routine {
    static final int WORK=0,SLEEP=1,FREE=2,ANY=3,SPECIALTY=4;
    static final long DAY=24000L;
    static final class Schedule {
        final byte[] hours=new byte[24];
        Schedule(){Arrays.fill(hours,13,23,(byte)SLEEP);}
        int mode(long day){return hours[(int)(Math.floorMod(day,DAY)/1000)];}
        void set(int hour,int mode){if(hour>=0&&hour<24&&mode>=0&&mode<=ANY)hours[hour]=(byte)mode;}
        void load(byte[] t){for(int i=0;i<Math.min(24,t.length);i++)set(i,t[i]);}
    }
    private final Worker w;
    private static final UUID HUNGER=UUID.fromString("12367c20-c313-4a5f-9ae7-83f19cae1632");
    private static final UUID STARVATION=UUID.fromString("a7a5a560-86bf-40dd-a7f5-b821282356b3");
    private long fedUntil,foodRetry,restUntil,bedRetry,lastMeal=-1,needsAt=-1,recoveredAt=-1;
    private int fatigue;
    private long hungerAdvance;
    private boolean exhausted,critical;
    private BlockPos food,bed,bedStand;
    private long bedUntil;
    private final Map<BlockPos,Long> blockedMeals=new HashMap<>(),blockedBeds=new HashMap<>();
    Routine(Worker w){this.w=w;}
    void save(CompoundTag n){
        n.putLong("HungerAdvance",hungerAdvance);n.putLong("FedUntil",fedUntil);n.putInt("Fatigue",fatigue);n.putLong("RestUntil",restUntil);
        if(lastMeal>=0)n.putLong("NeedsLastMeal",lastMeal);n.putBoolean("NeedsExhausted",exhausted);
    }
    void load(CompoundTag n){
        hungerAdvance=Math.max(0,Math.min(31*DAY,n.getLong("HungerAdvance")));fedUntil=n.getLong("FedUntil");restUntil=n.getLong("RestUntil");fatigue=Math.max(0,Math.min(48000,n.getInt("Fatigue")));
        lastMeal=n.contains("NeedsLastMeal")?n.getLong("NeedsLastMeal"):-1;exhausted=n.getBoolean("NeedsExhausted");
        needsAt=recoveredAt=-1;critical=false;
    }
    void clear(){w.settlementWake();abandonBed();if(food!=null)w.stopPath();food=null;bedRetry=0;recoveredAt=-1;}
    private void modifier(net.minecraft.world.entity.ai.attributes.Attribute attr,UUID key,double amount){
        var a=w.getAttribute(attr);if(a==null)return;
        var old=a.getModifier(key);if(old!=null&&amount!=0&&Math.abs(old.getAmount()-amount)<.005)return;
        if(old!=null)a.removeModifier(key);
        if(amount<-.00001)a.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(key,"Settlement needs",amount,
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_TOTAL));
    }
    void speed(long now,boolean on){
        modifier(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED,HUNGER,on?(critical?-.22:fatigue>=SettlementOptions.fatigue()/2?-.08:0):0);
        if(!on){critical=false;modifier(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH,STARVATION,0);}
    }
    void tickNeeds(long now,SettlementData.Village v){
        if(now==needsAt)return;needsAt=now;
        if(lastMeal<0)lastMeal=fedUntil==0?now:Math.min(now,Math.max(0,fedUntil-DAY));
        if(fedUntil==0)fedUntil=now+1200;
        long severeAt=(long)SettlementOptions.hungerDays()*DAY,elapsed=Math.max(0,now-lastMeal)+hungerAdvance;
        boolean previous=critical;
        critical=elapsed>=severeAt;
        if(critical&&!previous&&w.level instanceof ServerLevel l&&w.getOwner()!=null&&l.getPlayerByUUID(w.getOwner()) instanceof net.minecraft.server.level.ServerPlayer owner)
            SettlementMod.say(owner,"needs_hungry",w.getName());
        double deficit=critical?Math.min(1,.25+(elapsed-severeAt)*.75/DAY):0;
        modifier(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH,STARVATION,-deficit*(1-SettlementOptions.minHealth()/100.0));
        if(w.getHealth()>w.getMaxHealth())w.setHealth(w.getMaxHealth());
        speed(now,true);
        if(fatigue>=SettlementOptions.fatigue())exhausted=true;
    }
    void working(long now){if(fatigue<48000)fatigue++;recoveredAt=-1;}
    int workTicks(int base){return critical?Math.max(base+1,(int)Math.ceil(base*1.35)):base;}
    void advance(int ticks,long now){if(lastMeal<0)lastMeal=now;hungerAdvance=Math.min(31*DAY,hungerAdvance+Math.max(0,ticks));fedUntil=Math.max(1,fedUntil-ticks);needsAt=-1;}
    int fatigue(){return fatigue;}
    int needsPercent(long now){return lastMeal<0?100:Math.max(0,100-(int)Math.min(100,(Math.max(0,now-lastMeal)+hungerAdvance)*100/(SettlementOptions.hungerDays()*DAY)));}
    WorkPriorities.Kind activeSpecialty(SettlementData.Village v,long dayTime){
        return v.personalSchedule.mode(w.getUUID(),v.schedule,dayTime)==SPECIALTY?w.professions.specialty():null;
    }
    boolean preemptsWork(ServerLevel l,SettlementData.Village v,long now){
        int mode=v.personalSchedule.mode(w.getUUID(),v.schedule,l.getDayTime());
        if(mode==SLEEP||mode==FREE||exhausted)return true;
        refreshFoodChoice();
        if(!critical||now<foodRetry)return false;
        var available=w.hasRoutineFood(this::meal)||findFood(l,v,now)!=null;
        if(!available)foodRetry=now+100;
        return available;
    }
    private String currentMeal="";
    private void refreshFoodChoice(){
        String chosen=ResidentChoices.value(w,ResidentChoices.FOOD);
        if(chosen.equals(currentMeal))return;
        currentMeal=chosen;foodRetry=0;blockedMeals.clear();
        if(food!=null){food=null;w.stopPath();}
    }
    private boolean meal(ItemStack s){return SettlementOptions.isFood(s)&&ResidentChoices.matches(currentMeal,s);}
    static boolean night(long dayTime){long time=Math.floorMod(dayTime,DAY);return time>=13000&&time<23000;}
    private BlockPos head(ServerLevel l,SettlementData.Village v,BlockPos p){
        if(!v.contains(p)||!l.hasChunkAt(p))return null;
        var s=l.getBlockState(p);if(!(s.getBlock() instanceof BedBlock))return null;
        var f=s.getValue(BedBlock.FACING);
        var h=s.getValue(BedBlock.PART)==BedPart.FOOT?p.relative(f):p;var foot=h.relative(f.getOpposite());
        if(!v.contains(h)||!v.contains(foot)||!l.hasChunkAt(h)||!l.hasChunkAt(foot))return null;
        var a=l.getBlockState(h);var b=l.getBlockState(foot);
        return a.is(s.getBlock())&&b.is(s.getBlock())&&a.getValue(BedBlock.PART)==BedPart.HEAD&&b.getValue(BedBlock.PART)==BedPart.FOOT
            &&a.getValue(BedBlock.FACING)==f&&b.getValue(BedBlock.FACING)==f&&!a.getValue(BedBlock.OCCUPIED)&&!b.getValue(BedBlock.OCCUPIED)?h:null;
    }
    private boolean safeStand(ServerLevel l,SettlementData.Village v,BlockPos p){
        return Defense.safeTile(l,v,p);
    }
    private void abandonBed(){if(bed!=null)w.stopPath();bed=bedStand=null;bedUntil=0;}
    private boolean at(BlockPos p){return p!=null&&w.distanceToSqr(Vec3.atBottomCenterOf(p))<=1.15;}
    private static boolean localBed(ServerLevel l,SettlementData.Village v,BlockPos p){
        if(!v.contains(p))return false;
        double distance=v.bell.distSqr(p);
        for(var other:SettlementData.get(l).villages.values())
            if(other!=v&&other.contains(p)&&other.bell.distSqr(p)<distance)return false;
        return true;
    }
    private boolean chooseBed(ServerLevel l,SettlementData.Village v,long now){
        blockedBeds.values().removeIf(t->t<=now);
        var candidates=l.getPoiManager().findAll(r->r.is(PoiTypes.HOME),p->localBed(l,v,p),w.blockPosition(),32,PoiManager.Occupancy.ANY)
            .map(p->head(l,v,p)).filter(Objects::nonNull).distinct().filter(p->!blockedBeds.containsKey(p))
            .sorted(Comparator.comparingDouble(p->p.distSqr(w.blockPosition()))).limit(12).toList();
        for(var h:candidates){
            if(!l.getEntitiesOfClass(Worker.class,new AABB(h).inflate(36,36,36),other->other!=w&&h.equals(other.bedTarget())).isEmpty())continue;
            var foot=h.relative(l.getBlockState(h).getValue(BedBlock.FACING).getOpposite());var stops=new HashSet<BlockPos>();
            for(var end:List.of(h,foot))for(var side:Direction.Plane.HORIZONTAL)for(int y:new int[]{0,-1,1}){
                var p=end.relative(side).offset(0,y,0);if(safeStand(l,v,p))stops.add(p);
            }
            var near=stops.stream().filter(this::at).findFirst().orElse(null);
            if(near!=null){w.settlementWake();w.stopPath();bed=h;bedStand=near;bedUntil=now+50;return true;}
            if(stops.isEmpty()){blockedBeds.put(h,now+160);continue;}
            w.settlementWake();
            var path=w.getNavigation().createPath(stops,0);
            if(path==null||!path.canReach()){blockedBeds.put(h,now+160);continue;}
            w.stopPath();
            if(!w.getNavigation().moveTo(path,1)){blockedBeds.put(h,now+160);continue;}
            bed=h;bedStand=path.getTarget();bedUntil=now+Worker.travelBudget(path,180);return true;
        }
        return false;
    }
    boolean idle(ServerLevel l,SettlementData.Village v,long now){return idle(l,v,now,l.getDayTime());}
    boolean idle(ServerLevel l,SettlementData.Village v,long now,long dayTime){
        tickNeeds(now,v);int mode=v.personalSchedule.mode(w.getUUID(),v.schedule,dayTime);
        if(critical&&seekMeal(l,v,now))return true;
        if((mode==ANY||mode==SPECIALTY&&w.professions.specialty()==null)&&fatigue>=SettlementOptions.fatigue()*3/4)exhausted=true;
        if(mode==SLEEP||exhausted){
            if(food!=null){food=null;w.stopPath();}
            if(w.isSleeping()){recover(now,true);w.workState("routine_sleep");return true;}
            if(bed!=null&&(head(l,v,bed)==null||now>=bedUntil||!at(bedStand)&&w.getNavigation().isDone())){
                blockedBeds.put(bed,now+140);abandonBed();bedRetry=now;
            }
            if(bed==null&&now>=bedRetry&&!chooseBed(l,v,now))bedRetry=now+160;
            if(bed!=null&&at(bedStand)){
                var target=bed;abandonBed();w.startSleeping(target);recover(now,true);w.workState("routine_sleep");return true;
            }
            if(bed==null){
                if(!w.isInWater()&&safeStand(l,v,w.blockPosition())
                    &&(w.isOnGround()||!l.noCollision(w,w.getBoundingBox().move(0,-.08,0))))w.sleepOnGround();
                recover(now,false);
            }
            w.workState("routine_night");return true;
        }
        if(w.isSleeping()||w.groundSleeping()||bed!=null){w.settlementWake();abandonBed();bedRetry=0;}
        if(now<restUntil){w.workState("routine_rest");return true;}
        if(seekMeal(l,v,now))return true;
        if(mode==FREE){recover(now,false);w.workState("routine_rest");w.leisure(l,v,now);return true;}
        recoveredAt=-1;return false;
    }
    private void recover(long now,boolean bedSleep){
        long dt=recoveredAt<0?1:Math.max(0,Math.min(100,now-recoveredAt));recoveredAt=now;
        int rate=SettlementOptions.bedRecovery();if(!bedSleep)rate=Math.max(1,rate/3);
        fatigue=Math.max(0,fatigue-(int)dt*rate);
        if(exhausted&&fatigue<=SettlementOptions.fatigue()/5)exhausted=false;
    }
    private BlockPos findFood(ServerLevel l,SettlementData.Village v,long now){
        blockedMeals.values().removeIf(t->t<=now);
        BlockPos target=Stocks.pick(l,v,w.blockPosition(),this::hasMeal,blockedMeals.keySet());
        var own=v.personalChests.get(w.getUUID());
        return target!=null?target:own!=null&&!blockedMeals.containsKey(own)&&hasMeal(Stocks.at(l,v,own))?own:null;
    }
    private boolean seekMeal(ServerLevel l,SettlementData.Village v,long now){
        refreshFoodChoice();
        if(now<fedUntil||now<foodRetry)return false;
        if(food==null){
            food=findFood(l,v,now);
            if(food==null){
                var meal=w.takeRoutineFood(this::meal);
                if(!meal.isEmpty()){eat(v,now,meal);return true;}
                miss(now);return false;
            }
            w.settlementWake();abandonBed();w.stopPath();
        }
        var c=Stocks.at(l,v,food);
        if(c==null||!Stocks.registered(l,v,food)&&!PersonalStorage.own(l,v,w.getUUID(),food)||!hasMeal(c)){miss(now);return false;}
        if(!w.reach(l,food,now,false)){
            if(w.travelExpired(now)){miss(now);return false;}
            w.workState("routine_food");return true;
        }
        for(int i=0;i<c.getContainerSize();i++)if(meal(c.getItem(i))){
            var meal=c.removeItem(i,1);c.setChanged();eat(v,now,meal);return true;
        }
        miss(now);return false;
    }
    private void eat(SettlementData.Village v,long now,ItemStack meal){
        if(meal.hasCraftingRemainingItem())w.stash(meal.getCraftingRemainingItem());
        lastMeal=now;hungerAdvance=0;fedUntil=now+DAY;food=null;w.stopPath();needsAt=-1;tickNeeds(now,v);
        w.playSound(net.minecraft.sounds.SoundEvents.GENERIC_EAT,.6f,1f);
        w.workState("routine_eat");w.defer(now+35);
    }
    private boolean hasMeal(net.minecraft.world.Container c){
        if(c==null)return false;
        for(int i=0;i<c.getContainerSize();i++)if(meal(c.getItem(i)))return true;
        return false;
    }
    boolean hungry(long now){return fedUntil!=0&&now>=fedUntil;}
    BlockPos bedTarget(){return bed;}
    private void miss(long now){if(food!=null){blockedMeals.put(food,now+600);foodRetry=now+20;}else foodRetry=now+100;food=null;w.stopPath();}
}
