package dev.settlement.workers;

import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.*;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.*;

public final class Worker extends Villager {
    enum Job { FIND, SEED, CUT, PLANT, STORE, BUILD_STOCK, BUILD_PLACE }
    private static final net.minecraft.network.syncher.EntityDataAccessor<String> SPEECH=
        net.minecraft.network.syncher.SynchedEntityData.defineId(Worker.class,net.minecraft.network.syncher.EntityDataSerializers.STRING);
    private long speechDue,speechEnd;
    private String lastLine="";
    @Override protected void defineSynchedData(){super.defineSynchedData();entityData.define(SPEECH,"");entityData.define(COMBAT_ROLE,Defense.MELEE);entityData.define(COMBAT_VISIBLE,false);entityData.define(DRAFTED,false);}
    private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> COMBAT_ROLE=
        net.minecraft.network.syncher.SynchedEntityData.defineId(Worker.class,net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Boolean> COMBAT_VISIBLE=
        net.minecraft.network.syncher.SynchedEntityData.defineId(Worker.class,net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Boolean> DRAFTED=
        net.minecraft.network.syncher.SynchedEntityData.defineId(Worker.class,net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    boolean drafted(){return entityData.get(DRAFTED);}
    void setDrafted(boolean drafted){entityData.set(DRAFTED,drafted);}
    boolean inMilitary(SettlementData.Village village){return village!=null&&(village.wartime||drafted());}
    String residentName(){return ResidentIdentity.name(this);}
    boolean combatVisible(){return entityData.get(COMBAT_VISIBLE);}
    void setCombatVisible(boolean visible){entityData.set(COMBAT_VISIBLE,visible);}
    void combatFollow(net.minecraft.server.level.ServerPlayer p){defense.follow(this,p.getUUID());}
    boolean combatReturn(){return defense.returnPrevious(this);}
    int combatRole(){return entityData.get(COMBAT_ROLE);}
    void setCombatRole(int v){entityData.set(COMBAT_ROLE,v==Defense.RANGED?Defense.RANGED:Defense.MELEE);}
    void combatRoleOrder(int v){defense.change(this,v);}
    void combatMove(BlockPos at,boolean fast){defense.order(this,at,fast);}
    void combatAttack(net.minecraft.world.entity.Mob target){defense.attack(this,target);}
    String speech(){return entityData.get(SPEECH);}
    @Override public void tick(){
        super.tick();
        if(level instanceof ServerLevel l&&owner!=null&&isAlive()){
            ResidentIdentity.ensure(this);
            if(!isBaby()&&!isSleeping()&&!groundSleeping())speechTick(l,l.getGameTime());
        }
    }
    private void speechTick(ServerLevel l,long now){
        if(speechEnd>0&&now>=speechEnd){entityData.set(SPEECH,"");speechEnd=0;}
        if(speechDue==0){speechDue=now+220+getRandom().nextInt(420);return;}
        if(now<speechDue)return;
        var scene=speechScene(state);
        int i=getRandom().nextInt(3)+1;String key=scene+i;
        if(key.equals(lastLine))key=scene+(i%3+1);
        if(!trySpeech(l,now,key)){speechDue=now+95+getRandom().nextInt(130);return;}
        lastLine=key;speechDue=now+600+getRandom().nextInt(700);
    }
    boolean trySpeech(ServerLevel l,long now,String key){
        if(!speech().isEmpty()||l.getEntitiesOfClass(Worker.class,getBoundingBox().inflate(7,4,7),w->w!=this&&!w.speech().isEmpty()).size()>0)return false;
        entityData.set(SPEECH,key);speechEnd=now+72;
        var sound=key.startsWith("stock")||key.startsWith("path")?net.minecraft.sounds.SoundEvents.VILLAGER_NO:net.minecraft.sounds.SoundEvents.VILLAGER_AMBIENT;
        playSound(sound,.35F,.9F+getRandom().nextFloat()*.2F);
        return true;
    }
    static String speechScene(String status){
        if(status.startsWith("craft_make_"))return "craft";
        return switch(status){
            case "cut","get_seed" -> "forest";
            case "farm_seed","farm_sow","farm_harvest","carry_crop" -> "farm";
            case "build_stock","build_place" -> "build";
            case "craft_fetch","craft_walk","craft_make","craft_deliver" -> "craft";
            case "mine_work","haul_fetch","haul_carry","fire_fighting","fishing_wait" -> "work_more";
            case "routine_sleep","routine_rest","routine_night" -> "rest";
            case "stock_full","blocked_stock","need_stock" -> "stock";
            case "blocked_tree","blocked_build" -> "path";
            default -> "idle";
        };
    }
    private UUID owner;
    private final MineJob mine=new MineJob(this);
    private final Defense defense=new Defense();
    private final CivilianThreat civilianThreat=new CivilianThreat();
    private boolean wasWartime;
    private final HaulJob haul=new HaulJob(this);
    private final Routine routine=new Routine(this);
    BlockPos bedTarget(){return routine.bedTarget();}
    int fatigue(){return routine.fatigue();}
    int needsPercent(){return routine.needsPercent(level.getGameTime());}
    void advanceNeeds(int ticks){routine.advance(ticks,level.getGameTime());}
    boolean groundSleeping(){return hasPose(Pose.SLEEPING)&&!isSleeping();}
    void sleepOnGround(){if(!groundSleeping()){stopPath();setDeltaMovement(Vec3.ZERO);setPose(Pose.SLEEPING);}}
    void settlementWake(){if(isSleeping())stopSleeping();else if(groundSleeping())setPose(Pose.STANDING);}
    @Override public Direction getBedOrientation(){return groundSleeping()?Direction.fromYRot(getYRot()):super.getBedOrientation();}
    private final CraftJob craft=new CraftJob(this);
    private final IdleMovement idleMovement=new IdleMovement(this);
    private final Demolition demolition=new Demolition(this);
    private final Husbandry husbandry=new Husbandry(this);
    public static net.minecraft.world.entity.ai.attributes.AttributeSupplier.Builder createAttributes(){
        return Villager.createAttributes().add(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED,IdleMovement.WALK_SPEED);
    }
    static long travelBudget(Path path,long floor){return path==null?floor:Math.max(floor,48+13L*path.getNodeCount());}
    private final FarmJob farm=new FarmJob(this);
    private final AuxiliaryWork auxiliary=new AuxiliaryWork(this);
    private final WorkerMedicine medicine=new WorkerMedicine(this);
    private final HuntJob hunt=new HuntJob(this);
    private final TrainingJob training=new TrainingJob(this);
    private final TreeFarmJob trees=new TreeFarmJob(this);
    private final ForageJob forage=new ForageJob(this);
    private final ArrayList<ItemStack> buildExtra=new ArrayList<>();
    private boolean drainSaplings;
    int carried(){return CargoLimit.count(cargo)+buildItem.getCount()+CargoLimit.count(buildExtra)+farm.carried()+mine.ladderCargo().getCount()
        +haul.carried()+craft.carried()+husbandry.carried()+CargoLimit.count(trees.carried());}
    int carryRoom(){return Math.max(0,CargoLimit.MAX-carried());}
    boolean hasItem(Item item){return contains(cargo,item);}
    void stash(ItemStack incoming){
        if(incoming.isEmpty())return;
        var stack=incoming.copy();var limited=stack.split(Math.min(stack.getCount(),carryRoom()));
        if(!limited.isEmpty()){var left=cargo.addItem(limited);if(!left.isEmpty())spawnAtLocation(left);}
        if(!stack.isEmpty())spawnAtLocation(stack);
    }
    boolean canCarryAll(Collection<ItemStack> drops){
        if(CargoLimit.count(drops)>carryRoom())return false;
        var copy=new SimpleContainer(cargo.getContainerSize());
        for(int i=0;i<cargo.getContainerSize();i++)copy.setItem(i,cargo.getItem(i).copy());
        for(var drop:drops){var item=drop.copy();insert(copy,item);if(!item.isEmpty())return false;}
        return true;
    }
    void consume(Item item){for(int i=0;i<cargo.getContainerSize();i++)if(cargo.getItem(i).is(item)){cargo.removeItem(i,1);return;}}
    void workState(String value){state=value;}
    void defer(long tick){next=tick;}
    private long failedPathAt=-1,recoverAt=0;
    private int failedPaths=0;
    boolean travelExpired(long now){
        if(!workNav.failed())return false;
        if(now!=failedPathAt){
            failedPaths=failedPathAt>=0&&now-failedPathAt<=360?failedPaths+1:1;
            failedPathAt=now;
        }
        return true;
    }
    private void recoverPosition(ServerLevel l,SettlementData.Village v,long now){
        if(failedPaths<3||now<recoverAt||now-failedPathAt>180||isPassenger()||getLeashHolder()!=null||!v.contains(blockPosition()))return;
        failedPaths=0;recoverAt=now+1200;
        for(var anchor:v.stock==null?List.of(v.bell):List.of(v.stock,v.bell)){
            for(int r=1;r<=3;r++)for(int x=-r;x<=r;x++)for(int z=-r;z<=r;z++)for(int dy:new int[]{0,1,-1}){
                if(Math.max(Math.abs(x),Math.abs(z))!=r)continue;
                var at=anchor.offset(x,dy,z);
                if(!Defense.safeTile(l,v,at)||!l.isPositionEntityTicking(at)
                    ||!l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(at).expandTowards(0,.95,0),e->e!=this).isEmpty())continue;
                stopPath();teleportTo(at.getX()+.5,at.getY(),at.getZ()+.5);setDeltaMovement(Vec3.ZERO);return;
            }
        }
    }
    boolean stationWalk(ServerLevel l,BlockPos at,long now){return stationWalk(l,at,now,false);}
    boolean stationWalk(ServerLevel l,BlockPos at,long now,boolean field){
        workNav.advance(l,at,field,now);
        return false;
    }
    final WorkerProfessions professions=new WorkerProfessions();
    void earn(WorkPriorities.Kind k){professions.earn(k,1);}
    int workTicks(WorkPriorities.Kind k,int base){return routine.workTicks(professions.ticks(k,base));}
    void leisure(ServerLevel l,SettlementData.Village v,long now){idleMovement.tick(l,v,now);}
    boolean hasRoutineFood(java.util.function.Predicate<ItemStack> valid){
        for(int i=0;i<cargo.getContainerSize();i++)if(valid.test(cargo.getItem(i)))return true;
        return false;
    }
    ItemStack takeRoutineFood(java.util.function.Predicate<ItemStack> valid){
        for(int i=0;i<cargo.getContainerSize();i++)if(valid.test(cargo.getItem(i)))return cargo.removeItem(i,1);
        return ItemStack.EMPTY;
    }
    private final WorkTools.Kit workTools=new WorkTools.Kit();
    private final WorkTools.Fetch forestTools=new WorkTools.Fetch();
    WorkTools.Kit toolKit(){return workTools;}
    ItemStack workTool(BlockState block){return workTools.choose(this,block);}
    void wearTool(ItemStack tool){workTools.wear(this,tool);}
    private final SimpleContainer cargo=new SimpleContainer(18);
    java.util.List<ItemStack> residentCargoSnapshot(){var result=new java.util.ArrayList<ItemStack>();for(int i=0;i<cargo.getContainerSize();i++)result.add(cargo.getItem(i).copy());return java.util.List.copyOf(result);}
    private Job job=Job.FIND;
    private BlockPos root, stand, depot;
    private final WorkNavigation workNav=new WorkNavigation(this);
    private int forestTrip,forestScan,forestRound,forestZone;
    private final Map<Integer,Integer> wildScan=new HashMap<>();
    private BlockPos forestScanMin,forestScanMax;
    private final Map<BlockPos,Long> depotRetry=new HashMap<>();
    private Item seed=Items.AIR;
    private final ArrayDeque<BlockPos> logs=new ArrayDeque<>();
    private final Map<BlockPos,Long> retry=new HashMap<>();
    private BlockState firstLog;
    private long next, travelUntil, strike;
    private boolean plantedOwed,felledRoot;
    private String state="waiting";
    private BlockPos buildAt;
    private int buildId, buildType;
    private long buildSwing, buildProgressAt;
    private int buildProgressNode, buildStandTries;
    private double buildBestNodeDist;
    private BlockPos buildApproachAt;
    private final Set<BlockPos> buildRejectedStands=new HashSet<>();
    private ItemStack buildItem=ItemStack.EMPTY;
    Worker(EntityType<? extends Villager> type, Level level){super(type,level);jumpControl=WorkerGroundNavigation.jumpGuard(this);setPersistenceRequired();}
    @Override protected net.minecraft.world.entity.ai.navigation.PathNavigation createNavigation(Level level){return new WorkerGroundNavigation(this,level);}
    void setOwner(UUID id){owner=id;if(id!=null&&!level.isClientSide)ResidentIdentity.ensure(this);}
    UUID getOwner(){return owner;}
    String status(){return state;}
    boolean hasBuildItem(){return !buildItem.isEmpty();}
    int buildMaterialCount(Item item){return buildItem.is(item)?buildItem.getCount():0;}
    boolean seekingFarmSeeds(){return farm.seekingSeeds();}
    @Override protected void registerGoals(){goalSelector.addGoal(0,new net.minecraft.world.entity.ai.goal.OpenDoorGoal(this,true));}
    @Override public boolean removeWhenFarAway(double n){return false;}
    @Override public boolean canChangeDimensions(){return false;}
    @Override public InteractionResult mobInteract(net.minecraft.world.entity.player.Player p, InteractionHand hand){
        if(!level.isClientSide && p instanceof net.minecraft.server.level.ServerPlayer sp && p.getUUID().equals(owner))
            SettlementMod.say(sp,"worker_status",getDisplayName(),net.minecraft.network.chat.Component.translatable(SettlementMod.PREFIX+state));
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    @Override public void addAdditionalSaveData(CompoundTag n){
        super.addAdditionalSaveData(n);
        if(owner!=null)n.putUUID("SettlementOwner",owner);
        n.put("SettlementCargo",cargo.createTag());craft.save(n);haul.save(n);routine.save(n);farm.save(n);husbandry.save(n);mine.save(n);auxiliary.save(n);trees.save(n);
        var extras=new net.minecraft.nbt.ListTag();
        for(var stack:buildExtra)if(!stack.isEmpty())extras.add(stack.save(new CompoundTag()));
        n.put("BuildExtra",extras);
        professions.save(n);workTools.save(n);defense.save(n);n.putInt("CombatRole",combatRole());
        n.putBoolean("IndividualDraft",drafted());civilianThreat.save(n);
        if(!buildItem.isEmpty())n.put("BuildItem",buildItem.save(new CompoundTag()));
        if(plantedOwed && root!=null){n.putLong("PlantAt",root.asLong());n.putString("PlantItem",ForgeRegistries.ITEMS.getKey(seed).toString());}
    }
    @Override public void readAdditionalSaveData(CompoundTag n){
        super.readAdditionalSaveData(n);
        if(n.hasUUID("SettlementOwner"))owner=n.getUUID("SettlementOwner");
        cargo.fromTag(n.getList("SettlementCargo",10));craft.load(n);haul.load(n);routine.load(n);farm.load(n);husbandry.load(n);mine.load(n);auxiliary.load(n);trees.load(n);
        buildExtra.clear();for(var tag:n.getList("BuildExtra",10)){
            var stack=ItemStack.of((CompoundTag)tag);if(!stack.isEmpty())buildExtra.add(stack);
        }
        professions.load(n);workTools.load(n);defense.load(n);setCombatRole(n.getInt("CombatRole"));
        setDrafted(n.getBoolean("IndividualDraft"));civilianThreat.load(n);
        if(owner!=null&&!level.isClientSide)ResidentIdentity.ensure(this);
        var speed=getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);if(speed!=null)speed.setBaseValue(IdleMovement.WALK_SPEED);
        if(n.contains("BuildItem"))buildItem=ItemStack.of(n.getCompound("BuildItem"));
        if(n.contains("PlantAt")){
            root=BlockPos.of(n.getLong("PlantAt"));var id=ResourceLocation.tryParse(n.getString("PlantItem"));
            seed=id==null?Items.AIR:ForgeRegistries.ITEMS.getValue(id);
            plantedOwed=seed!=null&&seed!=Items.AIR;job=plantedOwed?Job.PLANT:Job.FIND;
        }
    }
    @Override public void remove(Entity.RemovalReason reason){
        if(level instanceof ServerLevel l && owner!=null){
            var d=SettlementData.get(l);
            craft.release(d.get(owner));farm.clear(d);mine.clear(d);demolition.clear(d);husbandry.clear(d);idleMovement.stop();routine.clear();auxiliary.clear();medicine.clear();hunt.clear(d);training.clear();trees.clear(d);forage.clear();
            if(root!=null)d.reserved.values().removeIf(getUUID()::equals);
            if(buildAt!=null)d.buildClaims.remove(buildAt.asLong(),getUUID());
        }
        super.remove(reason);
    }
    @Override public void die(DamageSource source){
        if(level instanceof ServerLevel l && owner!=null){
            var d=SettlementData.get(l);craft.release(d.get(owner));craft.drop();farm.clear(d);farm.drop();mine.clear(d);mine.drop();demolition.clear(d);husbandry.clear(d);idleMovement.stop();haul.drop();routine.clear();auxiliary.clear();medicine.clear();hunt.clear(d);training.clear();trees.clear(d);forage.clear();auxiliary.drop();trees.drop();d.remove(owner,getUUID());
            defense.drop(this);husbandry.drop();workTools.drop(this);
            if(!buildItem.isEmpty())spawnAtLocation(buildItem);for(var stack:buildExtra)if(!stack.isEmpty())spawnAtLocation(stack);
            for(int i=0;i<cargo.getContainerSize();i++)if(!cargo.getItem(i).isEmpty())spawnAtLocation(cargo.removeItemNoUpdate(i));
        }
        super.die(source);
    }
    @Override public boolean hurt(DamageSource source,float amount){
        boolean hurt=super.hurt(source,amount);
        if(hurt&&isAlive()&&owner!=null&&level instanceof ServerLevel l
            &&source.getEntity() instanceof Mob attacker&&attacker instanceof net.minecraft.world.entity.monster.Enemy){
            var v=SettlementData.get(l).get(owner);
            if(v!=null&&!inMilitary(v)){
                long now=l.getGameTime();
                civilianThreat.hit(attacker,now,getRandom()::nextBoolean);next=now;
            }
        }
        return hurt;
    }
    private void suspendCivilianJobs(SettlementData d,SettlementData.Village v){
        craft.release(v);farm.clear(d);mine.clear(d);demolition.clear(d);husbandry.clear(d);
        idleMovement.stop();routine.clear();auxiliary.clear();medicine.clear();hunt.clear(d);training.clear();trees.clear(d);forage.clear();
        endBuild(d);
        // Keep the obligation to restore a previously felled stump after the interruption.
        if(plantedOwed){d.reserved.values().removeIf(getUUID()::equals);job=Job.PLANT;}
        else release(d);
        stopPath();
    }
    @Override protected void customServerAiStep(){
        if(!(level instanceof ServerLevel l) || owner==null || isBaby() || isDeadOrDying())return;
        var d=SettlementData.get(l);var v=d.get(owner);long tick=l.getGameTime();
        boolean military=inMilitary(v);
        if((tick<next && military==wasWartime&&!civilianThreat.active()) || !isSleeping()&&!isOnGround()&&!isInWater()&&!mine.climbing()&&!((WorkerGroundNavigation)getNavigation()).traversingLadder())return;
        if(v==null || !l.hasChunkAt(v.bell)||!l.getBlockState(v.bell).is(Blocks.BELL)){
            if(craft.active())craft.release(v);
            if(farm.active())farm.clear(d);
            if(mine.active())mine.clear(d);
            if(demolition.active())demolition.clear(d);
            if(husbandry.active())husbandry.clear(d);
            idleMovement.stop();
            auxiliary.clear();medicine.clear();hunt.clear(d);training.clear();trees.clear(d);forage.clear();
            routine.clear();routine.speed(tick,false);civilianThreat.clear(this);
            if(defense.equipped()){defense.peace(this);wasWartime=false;}
            if(buildAt!=null) endBuild(d);
            if(!plantedOwed) release(d); state="no_bell";getNavigation().stop();next=tick+40;return;
        }
        if(military){
            civilianThreat.clear(this);
            if(!wasWartime){suspendCivilianJobs(d,v);wasWartime=true;}
            defense.tick(l,this,v,tick);return;
        }
        if(wasWartime||defense.equipped()){wasWartime=false;defense.peace(this);stopPath();next=tick;}
        var attacker=civilianThreat.valid(l,this,tick);
        if(attacker!=null){
            if(civilianThreat.begin())suspendCivilianJobs(d,v);
            civilianThreat.tick(l,this,v,attacker,tick);return;
        }
        if(job==Job.FIND&&buildAt==null&&!isSleeping()&&!groundSleeping()&&!farm.active()&&!mine.active()&&!demolition.active()&&!husbandry.active()&&!craft.active()&&!auxiliary.active()&&!medicine.active()&&!hunt.active()&&!training.active()&&!trees.active()&&!forage.active()&&defense.peaceTick(l,this,v,tick))return;
        husbandry.refundInactive();
        drainSaplings=v.low==null||carried()>=CargoLimit.MAX;
        if(carried()>CargoLimit.MAX)farm.drainSeeds();
        farm.checkSeedUse(v);
        boolean working=trees.active()||forage.active()||training.active()||hunt.active()||medicine.active()||auxiliary.active()||craft.active()||farm.active()||mine.active()||demolition.active()||husbandry.active()||job!=Job.FIND||buildAt!=null;
        var specialty=v.routine?routine.activeSpecialty(v,l.getDayTime()):null;
        if(v.routine){
            routine.tickNeeds(tick,v);
            WorkPriorities.Kind current=trees.active()?WorkPriorities.Kind.FOREST:forage.active()?WorkPriorities.Kind.FORAGE:training.active()?WorkPriorities.Kind.TRAIN:hunt.active()?WorkPriorities.Kind.HUNT:medicine.active()?medicine.discipline():auxiliary.active()?auxiliary.discipline():craft.active()?craft.discipline():
                farm.active()?farm.discipline():mine.active()?WorkPriorities.Kind.MINE:
                demolition.active()||buildAt!=null?WorkPriorities.Kind.BUILD:
                husbandry.active()?WorkPriorities.Kind.HUSBANDRY:
                job!=Job.FIND&&job!=Job.STORE?WorkPriorities.Kind.FOREST:null;
            if(working&&(routine.preemptsWork(l,v,tick)||specialty!=null&&current!=null&&current!=specialty)){
                if(plantedOwed){/* Finish restoring the stump rather than lose the tree/sapling. */}
                else {
                    craft.release(v);farm.clear(d);mine.clear(d);demolition.clear(d);husbandry.clear(d);
                    auxiliary.clear();medicine.clear();hunt.clear(d);training.clear();trees.clear(d);forage.clear();endBuild(d);release(d);stopPath();
                    if(routine.idle(l,v,tick))return;
                }
            }
            if(working)routine.working(tick);
        }else {routine.clear();routine.speed(tick,false);}
        if(trees.active()){trees.tick(l,d,v,tick);return;}
        if(forage.active()){forage.tick(l,v,tick);return;}
        if(training.active()){training.tick(l,v,tick);return;}
        if(hunt.active()){hunt.tick(l,d,v,tick);return;}
        if(medicine.active()){medicine.tick(l,v,tick);return;}
        if(auxiliary.active()){auxiliary.tick(l,v,tick);return;}
        if(craft.active()){craft.tick(l,d,v,tick);return;}
        if(farm.active()){farm.tick(l,d,v,tick);return;}
        if(mine.active()){mine.tick(l,d,v,tick);return;}
        if(demolition.active()){demolition.tick(l,d,v,tick);return;}
        if(husbandry.active()){husbandry.tick(l,d,v,tick);return;}
        if(v.routine&&job==Job.FIND&&buildAt==null&&routine.idle(l,v,tick))return;
        // A missing stockpile prevents taking fresh work, not completing work in hand
        // (in particular, a tree whose stump already needs replanting).
        if(buildAt!=null){buildTick(l,d,v,tick);return;}
        if(root!=null&&!withinForest(v,root)){release(d);next=tick+20;return;}
        if(root!=null){
            var claim=d.reserved.putIfAbsent(root.asLong(),getUUID());
            if(claim!=null&&!claim.equals(getUUID())){release(d);next=tick+20;return;}
        }
        switch(job){
            case FIND -> {
                recoverPosition(l,v,tick);
                depotRetry.values().removeIf(t->t<=tick);
                if(hasHaul()&&PersonalStorage.target(l,v,this,cargoForDeposit(),depotRetry.keySet())!=null){
                    idleMovement.stop();job=Job.STORE;state="carry";return;
                }
                var ranking=v.prioritiesFor(getUUID()).ranking();
                if(specialty!=null)ranking=ranking.contains(specialty)?java.util.List.of(specialty):java.util.List.of();
                if(ranking.isEmpty()){state="disabled_jobs";idleMovement.tick(l,v,tick);next=tick+20;return;}
                boolean draft=v.projects.values().stream().anyMatch(p->!p.active);
                boolean building=v.projects.values().stream().anyMatch(p->p.active);
                String waiting="waiting";
                for(var task:ranking){
                    boolean started=switch(task){
                        case CRAFT,COOK,SMITH,CARPENTRY,TAILOR,ALCHEMY,STONECUTTING -> craft.begin(l,v,tick,task);
                        case BUILD -> demolition.start(l,d,v,tick)||clearWorkSite(l,v,tick)||chooseBuild(l,d,v,tick);
                        case FARM,HARVEST -> farm.start(l,d,v,tick,task==WorkPriorities.Kind.HARVEST);
                        case MINE -> mine.start(l,d,v,tick);
                        case PATIENT,MEDICINE -> medicine.start(l,v,tick,task);
                        case TRAIN -> training.start(l,v,tick);
                        case HUNT -> hunt.start(l,d,v,tick);
                        case FIRE -> auxiliary.startFire(l,v,tick);
                        case FISH -> auxiliary.startFishing(l,v,tick);
                        case HAUL -> false; // Carrying completed work is handled by the shared deposit pipeline.
                        case HUSBANDRY -> husbandry.start(l,d,v,tick);
                        case FOREST -> startTrees(l,d,v,tick);
                        case FORAGE -> forage.start(l,v,tick);
                    };
                    if(started)return;
                    String reason=switch(task){
                        case BUILD -> Demolition.pending(v)?"demolition_wait":building?"waiting_build":"waiting";
                        case FARM,HARVEST -> !WorkZones.fields(v).isEmpty()?state:"waiting";
                        case MINE -> !WorkZones.mines(v).isEmpty()?state:"waiting";
                        case HUSBANDRY -> !WorkZones.pens(v).isEmpty()?state:"waiting";
                        case FOREST -> hasForestWork(v)||!v.workZones.positions(WorkZones.Kind.TREE_FARM).isEmpty()?state:"waiting";
                        default -> "waiting";
                    };
                    if(waitValue(reason)>waitValue(waiting))waiting=reason;
                }
                if(waiting.equals("waiting")){
                    var allowed=ranking;
                    var order=v.crafts.values().stream().filter(o->allowed.contains(o.discipline())).findFirst().orElse(null);
                    if(order!=null){
                        int reason=order.status;
                        waiting=switch(reason){
                            case Crafting.TABLE -> "choose_table";
                            case Crafting.MATERIAL -> "idle_craft_material";
                            case Crafting.BLOCKED -> "idle_craft_blocked";
                            case Crafting.FULL -> "stock_full";
                            case Crafting.STOCK -> "need_stock";
                            case Crafting.FUEL -> "craft_missing_fuel";
                            case Crafting.STATION_PATH -> "craft_blocked_station";
                            default -> "waiting";
                        };
                    }else if(draft&&!building&&ranking.contains(WorkPriorities.Kind.BUILD))waiting="draft_only";
                    else if(v.low==null&&v.field==null&&v.mine==null&&v.paddock==null&&!building&&v.crafts.isEmpty()&&v.workZones.all().isEmpty())waiting="need_work";
                }
                if(hasHaul()&&waiting.equals("waiting"))
                    waiting=Stocks.available(l,v).isEmpty()?"need_stock":depotRetry.isEmpty()?"stock_full":"blocked_stock";
                state=waiting;idleMovement.tick(l,v,tick);next=tick+20+getRandom().nextInt(10);
            }
            case SEED -> {
                var c=depot(l,v,tick,seed,4);
                if(c==null){fail(d,tick,"no_seed");return;}
                if(!reach(l,depot,tick,false)){if(travelExpired(tick)){blockDepot(tick);fail(d,tick,"blocked_stock");}return;}
                if(c==null || !takeSeed(c)){fail(d,tick,"no_seed");return;}
                stopPath();depot=null;job=Job.CUT;state="cut";
            }
            case CUT -> {
                if(root==null||!l.hasChunkAt(root) || (!felledRoot && (!l.getBlockState(root).equals(firstLog) || (forestZone==0&&!isValidPlant(l,root,seed))))){
                    fail(d,tick,"waiting");return;
                }
                if(logs.isEmpty()){job=Job.PLANT;return;}
                BlockPos at=logs.peekFirst();
                if(!l.hasChunkAt(at)||!withinForest(v,at)||!l.getWorldBorder().isWithinBounds(at)){job=Job.PLANT;return;}
                BlockState block=l.getBlockState(at);
                if(!block.is(firstLog.getBlock())){logs.removeFirst();strike=0;return;}
                if(strike==0&&forestTools.pending(this,l,v,block,tick,WorkPriorities.Kind.FOREST))return;
                if(!reach(l,root,tick,true)){if(travelExpired(tick)){if(plantedOwed){job=Job.PLANT;stopPath();}else fail(d,tick,"blocked_tree");}return;}
                var tool=workTool(block);
                if(strike==0){strike=tick+workTicks(WorkPriorities.Kind.FOREST,WorkTools.ticks(block,l,at,tool));swing(InteractionHand.MAIN_HAND);return;}
                if(tick<strike){if((strike-tick)%14==0)swing(InteractionHand.MAIN_HAND);return;}
                strike=0;logs.removeFirst();
                if(!net.minecraftforge.event.ForgeEventFactory.getMobGriefingEvent(l,this) ||
                    ForgeHooks.onBlockBreakEvent(l,net.minecraft.world.level.GameType.SURVIVAL,FakePlayerFactory.getMinecraft(l),at)==-1){if(plantedOwed){job=Job.PLANT;}else fail(d,tick,"protected_tree");return;}
                var drops=WorkTools.drops(block,l,at,l.getBlockEntity(at),this,tool);
                if(!canCarryAll(drops)){if(plantedOwed)job=Job.PLANT;else fail(d,tick,"stock_full");return;}
                if(l.destroyBlock(at,false,this)){
                    earn(WorkPriorities.Kind.FOREST);
                    wearTool(tool);
                    if(at.equals(root)){felledRoot=true;plantedOwed=forestZone==0;}
                    for(var stack:drops)stash(stack);
                }
            }
            case PLANT -> {
                if(plantedOwed && l.hasChunkAt(root) && l.getBlockState(root).isAir() && isValidPlant(l,root,seed)
                    && net.minecraftforge.event.ForgeEventFactory.getMobGriefingEvent(l,this)){
                    if(!reach(l,root,tick,true)){
                        if(travelExpired(tick)){state="blocked_tree";stopPath();next=tick+60;}
                        return;
                    }
                    if(containsSeed() && l.setBlockAndUpdate(root,((BlockItem)seed).getBlock().defaultBlockState())) {consumeSeed();swing(InteractionHand.MAIN_HAND);}
                }
                boolean rooted=plantedOwed||felledRoot;
                release(d);
                if(rooted&&++forestTrip<4&&hasForestWork(v)&&v.prioritiesFor(getUUID()).ranking().contains(WorkPriorities.Kind.FOREST)
                    &&cargo.canAddItem(new ItemStack(Items.BIRCH_LOG))&&plan(l,d,v,tick,true))return;
                forestTrip=0;job=hasHaul()?Job.STORE:Job.FIND;state=hasHaul()?"carry":"waiting";
            }
            case STORE -> {
                var loads=cargoForDeposit();
                var c=Stocks.at(l,v,depot);
                if(c==null||!PersonalStorage.canDeposit(l,v,this,depot,c,loads)){
                    depotRetry.values().removeIf(t->t<=tick);stopPath();
                    depot=PersonalStorage.target(l,v,this,loads,depotRetry.keySet());c=Stocks.at(l,v,depot);
                }
                if(c==null){
                    state=Stocks.available(l,v).isEmpty()?"need_stock":depotRetry.isEmpty()?"stock_full":"blocked_stock";
                    job=Job.FIND;next=tick+25;return;
                }
                if(!reach(l,depot,tick,false)){if(travelExpired(tick)){state="blocked_stock";blockDepot(tick);next=tick+20;}return;}
                int beforeDeposit=carried();
                for(var recovered:haul.cargo())PersonalStorage.deposit(l,v,this,depot,c,recovered);
                haul.cargo().removeIf(ItemStack::isEmpty);
                for(int i=0;i<cargo.getContainerSize();i++){
                    var stack=cargo.getItem(i);if(!stack.isEmpty()&&(drainSaplings||!isSapling(stack.getItem()))){PersonalStorage.deposit(l,v,this,depot,c,stack);if(stack.isEmpty())cargo.setItem(i,ItemStack.EMPTY);}
                }
                if(!buildItem.isEmpty())PersonalStorage.deposit(l,v,this,depot,c,buildItem);
                for(var material:buildExtra)PersonalStorage.deposit(l,v,this,depot,c,material);buildExtra.removeIf(ItemStack::isEmpty);
                for(var seeds:trees.refunds(v))PersonalStorage.deposit(l,v,this,depot,c,seeds);
                farm.unload(l,v,depot,c);
                if(mine.refundLadders(v))PersonalStorage.deposit(l,v,this,depot,c,mine.ladderCargo());
                if(carried()<beforeDeposit)earn(WorkPriorities.Kind.HAUL);
                c.setChanged();stopPath();depot=null;
                if(hasHaul()){state="stock_full";next=tick+40;}else {job=Job.FIND;state="waiting";next=tick+5;}
            }
        }
    }
    private static int waitValue(String reason){
        return switch(reason){
            case "waiting" -> 0;
            case "farm_wait","mine_wait","no_tree","waiting_build","mine_stair_complete" -> 1;
            default -> 2;
        };
    }
    boolean clearWorkSite(ServerLevel l,SettlementData.Village v,long tick){
        if(v.projects.isEmpty())return false;
        var base=blockPosition();
        var jobs=v.projects.values().stream().filter(q->q.active).toList();
        if(jobs.stream().noneMatch(q->q.cells.keySet().stream().anyMatch(at->new net.minecraft.world.phys.AABB(at).intersects(getBoundingBox()))))return false;
        Set<BlockPos> options=new HashSet<>();
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)for(int y=-1;y<=1;y++){
            if(x*x+z*z<2||x*x+z*z>12)continue;var p=base.offset(x,y,z);
            if(l.hasChunkAt(p)&&l.getBlockState(p.below()).isFaceSturdy(l,p.below(),Direction.UP)
                &&l.getBlockState(p).getCollisionShape(l,p).isEmpty()&&l.getBlockState(p.above()).getCollisionShape(l,p.above()).isEmpty()
                &&jobs.stream().noneMatch(q->q.cells.containsKey(p)||q.cells.containsKey(p.above())))options.add(p);
        }
        if(options.isEmpty())return false;
        var path=getNavigation().createPath(options,0);
        if(path==null||!path.canReach())return false;
        idleMovement.stop();getNavigation().moveTo(path,1);next=tick+27;return true;
    }
    boolean chooseBuild(ServerLevel l,SettlementData d,SettlementData.Village v,long tick){
        if(v.projects.isEmpty())return false;
        v.buildBlocked.values().removeIf(t->t<=tick);
        for(var project:new ArrayList<>(v.projects.values())){
            if(!project.active)continue;
            boolean free=Blueprints.free(l,owner,project);
            for(var e:new ArrayList<>(project.cells.entrySet())){
                var at=e.getKey();int kind=e.getValue();
                if(Blueprints.bedHead(kind)||!l.hasChunkAt(at)||d.buildClaims.containsKey(at.asLong())||v.buildBlocked.containsKey(at.asLong()))continue;
                if(Blueprints.matches(l,at,kind)){Blueprints.done(d,v,project,at);continue;}
                if(!Blueprints.prepare(l,v,project,at,kind)||!Blueprints.freeOfEntities(l,at,kind))continue;
                if(!free){
                    var item=Blueprints.block(kind).asItem();
                    long reservations=l.getEntitiesOfClass(Worker.class,v.box().inflate(24,384,24),
                        w->owner.equals(w.owner)&&w.job==Job.BUILD_STOCK&&Blueprints.block(w.buildType).asItem()==item).size();
                    if(Stocks.count(l,v,item)<=reservations)continue;
                }
                d.buildClaims.put(at.asLong(),getUUID());buildAt=at;buildId=project.id;buildType=kind;
                job=free?Job.BUILD_PLACE:Job.BUILD_STOCK;state=free?"build_place":"build_stock";stopPath();return true;
            }
        }
        return false;
    }
    private void buildTick(ServerLevel l,SettlementData d,SettlementData.Village v,long tick){
        var q=v.projects.get(buildId);var at=buildAt;
        if(q==null || !q.active || !Objects.equals(q.cells.get(at),buildType) || !v.contains(at)
            || !l.hasChunkAt(at) || !l.getWorldBorder().isWithinBounds(at)){endBuild(d);return;}
        if(!Blueprints.empty(l,at)){
            if(Blueprints.matches(l,at,buildType))Blueprints.done(d,v,q,at);
        d.buildClaims.remove(at.asLong(),getUUID());
            endBuild(d);return;
        }
        if(job==Job.BUILD_STOCK&&Blueprints.free(l,owner,q)){stopPath();depot=null;job=Job.BUILD_PLACE;state="build_place";}
        if(job==Job.BUILD_STOCK){
            var item=Blueprints.block(buildType).asItem();
            int needed=(int)q.cells.values().stream().filter(k->!Blueprints.bedHead(k)&&Blueprints.block(k).asItem()==item).count();
            var c=depot(l,v,tick,item,needed);if(c==null){endBuild(d);next=tick+15;return;}
            if(!reach(l,depot,tick,false)){if(travelExpired(tick)){blockDepot(tick);pauseBuild(d,v,tick);}return;}
            int held=0,pending=0,sharing=1;
            for(var other:l.getEntitiesOfClass(Worker.class,v.box().inflate(24,384,24),w->owner.equals(w.owner)&&w!=this)){
                if(other.buildAt==null)continue;
                if(other.buildId==q.id&&other.buildItem.is(item))held+=other.buildItem.getCount();
                if(other.job==Job.BUILD_STOCK&&Blueprints.block(other.buildType).asItem()==item){
                    pending++;if(other.buildId==q.id)sharing++;
                }
            }
            int available=Blueprints.count(c,item);
            int localPending=Math.max(0,pending-Math.max(0,Stocks.count(l,v,item)-available));
            int amount=Math.min(Math.max(1,(needed-held+sharing-1)/sharing),Math.max(1,available-localPending));
            var demands=new java.util.LinkedHashMap<Item,Integer>();demands.put(item,amount);
            for(var k:q.cells.values()){
                if(Blueprints.bedHead(k))continue;
                var kind=Blueprints.block(k).asItem();
                if(kind!=item&&demands.size()<=CargoLimit.MAX)demands.merge(kind,1,Integer::sum);
            }
            var keys=new ArrayList<>(demands.keySet());
            int[] need=keys.stream().mapToInt(k->Math.min(demands.get(k),Blueprints.count(c,k))).toArray();
            int[] allocation=CargoLimit.split(carryRoom(),need);
            buildItem=Blueprints.take(c,item,allocation[0]);
            for(int i=1;i<keys.size();i++)if(allocation[i]>0){
                var stack=Blueprints.take(c,keys.get(i),allocation[i]);if(!stack.isEmpty())buildExtra.add(stack);
            }
            if(buildItem.isEmpty()){endBuild(d);next=tick+12;return;}
            stopPath();depot=null;job=Job.BUILD_PLACE;state="build_place";return;
        }
        if(buildItem.isEmpty()&&!Blueprints.free(l,owner,q)){endBuild(d);next=tick+10;return;}
        if(!buildReach(l,at,tick)){if(tick>=travelUntil)pauseBuild(d,v,tick);return;}
        if(buildSwing==0){buildSwing=tick+workTicks(WorkPriorities.Kind.BUILD,12);swing(InteractionHand.MAIN_HAND);return;}
        if(tick<buildSwing)return;
        if(!Blueprints.prepare(l,v,q,at,buildType)||!Blueprints.freeOfEntities(l,at,buildType)
            ||!net.minecraftforge.event.ForgeEventFactory.getMobGriefingEvent(l,this)){
            pauseBuild(d,v,tick);return;
        }
        if(!Blueprints.place(l,this,at,buildType)){pauseBuild(d,v,tick);return;}
        if(!buildItem.isEmpty()&&!Blueprints.free(l,owner,q))buildItem.shrink(1);
        earn(WorkPriorities.Kind.BUILD);Blueprints.done(d,v,q,at);
        d.buildClaims.remove(at.asLong(),getUUID());
        if((!buildItem.isEmpty()||!buildExtra.isEmpty()||Blueprints.free(l,owner,q))&&continueBuild(l,d,v,q,tick))return;
        endBuild(d);
    }
    private boolean continueBuild(ServerLevel l,SettlementData d,SettlementData.Village v,Blueprints.Project q,long tick){
        var free=Blueprints.free(l,owner,q);
        var candidates=q.cells.entrySet().stream().filter(e->{
            var at=e.getKey();int kind=e.getValue();
            return (free||hasBuildMaterial(Blueprints.block(kind).asItem()))&&!d.buildClaims.containsKey(at.asLong())
                &&v.buildBlocked.getOrDefault(at.asLong(),0L)<=tick&&Blueprints.prepare(l,v,q,at,kind)&&Blueprints.freeOfEntities(l,at,kind);
        }).sorted(java.util.Comparator.comparingDouble(e->e.getKey().distSqr(blockPosition()))).limit(12).toList();
        for(var candidate:candidates){
            var at=candidate.getKey();
            stopPath();resetBuildApproach(at);
            if(!buildReady(l,at)&&!startBuildApproach(l,at,tick)){
                v.buildBlocked.put(at.asLong(),tick+40);continue;
            }
            buildAt=at;buildType=candidate.getValue();if(!free)useBuildMaterial(Blueprints.block(buildType).asItem());
            d.buildClaims.put(at.asLong(),getUUID());
            buildSwing=0;state="build_place";return true;
        }
        return false;
    }
    private boolean hasBuildMaterial(Item item){return buildItem.is(item)||buildExtra.stream().anyMatch(s->s.is(item));}
    private void useBuildMaterial(Item item){
        if(buildItem.is(item))return;
        for(int i=0;i<buildExtra.size();i++)if(buildExtra.get(i).is(item)){
            var next=buildExtra.remove(i);if(!buildItem.isEmpty())buildExtra.add(buildItem);buildItem=next;return;
        }
    }
    private boolean clearPlacementRay(ServerLevel l,Vec3 from,BlockPos p){
        for(double y:new double[]{.92,.52})for(double x:new double[]{.5,.18,.82})for(double z:new double[]{.5,.18,.82}){
            var target=new Vec3(p.getX()+x,p.getY()+y,p.getZ()+z);
            if(l.clip(new net.minecraft.world.level.ClipContext(from,target,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,this))
                .getType()==net.minecraft.world.phys.HitResult.Type.MISS)return true;
        }
        return false;
    }
    private boolean buildReady(ServerLevel l,BlockPos p){
        double dx=getX()-p.getX()-.5, dz=getZ()-p.getZ()-.5,dy=getY()-p.getY();
        return dx*dx+dz*dz<=9.1&&dy>=-3.4&&dy<=2.0&&clearPlacementRay(l,getEyePosition(),p);
    }
    private void resetBuildApproach(BlockPos p){
        buildApproachAt=p;buildRejectedStands.clear();buildStandTries=0;buildProgressAt=0;
    }
    private boolean startBuildApproach(ServerLevel l,BlockPos p,long tick){
        if(buildStandTries>=3)return false;
        Set<BlockPos> options=new HashSet<>();
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)for(int y=-2;y<=2;y++){
            if(x*x+z*z>9||x==0&&z==0)continue;var at=p.offset(x,y,z);
            if(buildRejectedStands.contains(at)||WorkerGroundNavigation.blockedFoot(l,at)||!l.getWorldBorder().isWithinBounds(at))continue;
            var below=at.below();
            if(l.getBlockState(below).isFaceSturdy(l,below,Direction.UP)
                &&l.getBlockState(at).getCollisionShape(l,at).isEmpty()&&l.getBlockState(at.above()).getCollisionShape(l,at.above()).isEmpty()
                &&l.getFluidState(at).isEmpty()&&clearPlacementRay(l,Vec3.atBottomCenterOf(at).add(0,getEyeHeight(),0),p))options.add(at);
        }
        var path=options.isEmpty()?null:getNavigation().createPath(options,0);
        if(path==null||!path.canReach()||!getNavigation().moveTo(path,1))return false;
        stand=path.getTarget();travelUntil=tick+travelBudget(path,85);buildStandTries++;
        buildProgressAt=tick;buildProgressNode=-1;buildBestNodeDist=Double.POSITIVE_INFINITY;return true;
    }
    private boolean buildReach(ServerLevel l,BlockPos p,long tick){
        if(!Objects.equals(buildApproachAt,p))resetBuildApproach(p);
        if(buildReady(l,p)){
            getNavigation().stop();getLookControl().setLookAt(p.getX()+.5,p.getY()+.7,p.getZ()+.5);return true;
        }
        buildSwing=0;
        var path=getNavigation().getPath();
        if(stand!=null&&path!=null&&!path.isDone()&&tick<travelUntil){
            int node=path.getNextNodeIndex();
            double distance=position().distanceToSqr(path.getNextEntityPos(this));
            if(node!=buildProgressNode||distance<buildBestNodeDist-.015){
                buildProgressNode=node;buildBestNodeDist=distance;buildProgressAt=tick;
            }
            if(tick-buildProgressAt<18)return false;
        }
        if(stand!=null)buildRejectedStands.add(stand.immutable());
        stopPath();
        if(!startBuildApproach(l,p,tick))travelUntil=tick;
        return false;
    }
    private void pauseBuild(SettlementData d,SettlementData.Village v,long tick){
        var q=v.projects.get(buildId);
        if(buildAt!=null){v.buildBlocked.put(buildAt.asLong(),tick+50);d.buildClaims.remove(buildAt.asLong(),getUUID());}
        if(level instanceof ServerLevel l&&q!=null&&q.active&&job==Job.BUILD_PLACE&&(!buildItem.isEmpty()||Blueprints.free(l,owner,q))
            &&continueBuild(l,d,v,q,tick))return;
        endBuild(d);state="blocked_build";next=tick+20;
    }
    private void endBuild(SettlementData d){
        if(buildAt!=null)d.buildClaims.remove(buildAt.asLong(),getUUID());
        buildAt=null;buildSwing=0;resetBuildApproach(null);depot=null;stopPath();job=buildItem.isEmpty()?Job.FIND:Job.STORE;state=buildItem.isEmpty()?"waiting":"carry";
    }
    private int treeCursor;
    private boolean startTrees(ServerLevel l,SettlementData d,SettlementData.Village v,long now){
        if(carryRoom()==0)return false;
        var farms=v.workZones.positions(WorkZones.Kind.TREE_FARM);
        boolean wildFirst=(treeCursor++&1)==0;
        if(wildFirst&&hasForestWork(v)&&plan(l,d,v,now))return true;
        if(!farms.isEmpty()){
            int from=Math.floorMod(treeCursor/2,farms.size());
            for(int i=0;i<farms.size();i++)if(trees.start(l,d,v,farms.get((from+i)%farms.size()),now))return true;
        }
        return !wildFirst&&hasForestWork(v)&&plan(l,d,v,now);
    }
    static boolean hasForestWork(SettlementData.Village v){
        return v.low!=null&&v.high!=null||!v.workZones.positions(WorkZones.Kind.WILD_FOREST).isEmpty();
    }
    private boolean withinForest(SettlementData.Village v,BlockPos at){
        if(forestZone==0)return v.forest(at);
        var area=v.workZones.get(forestZone);
        return area!=null&&area.kind()==WorkZones.Kind.WILD_FOREST&&area.containsXZ(at)&&v.contains(at);
    }
    boolean plan(ServerLevel l,SettlementData d,SettlementData.Village v,long tick){return plan(l,d,v,tick,false);}
    private boolean plan(ServerLevel l,SettlementData d,SettlementData.Village v,long tick,boolean carriedOnly){
        retry.values().removeIf(t->t<=tick);
        var wild=v.workZones.positions(WorkZones.Kind.WILD_FOREST);
        wildScan.keySet().removeIf(id->v.workZones.get(id)==null);
        int size=wild.size(), count=Math.min(size,3);
        for(int i=0;i<count;i++){
            var area=wild.get(Math.floorMod(forestRound++,size));
            if(planForest(l,d,v,tick,carriedOnly,area.id(),area.low(),area.high(),area::containsXZ,128))return true;
        }
        if(v.low!=null&&v.high!=null)return planForest(l,d,v,tick,carriedOnly,0,v.low,v.high,v::forest,512);
        return false;
    }
    private boolean planForest(ServerLevel l,SettlementData d,SettlementData.Village v,long tick,boolean carriedOnly,int areaId,BlockPos low,BlockPos high,java.util.function.Predicate<BlockPos> inArea,int budget){
        var hits=new ArrayList<BlockPos>();
        if(!v.contains(low)||!v.contains(high))return false;
        boolean wild=areaId!=0;
        int width=high.getX()-low.getX()+1,length=high.getZ()-low.getZ()+1,total=width*length;
        if(width<1||length<1||total<1)return false;
        int near=(Math.max(low.getZ(),Math.min(high.getZ(),getBlockZ()))-low.getZ())*width
            +Math.max(low.getX(),Math.min(high.getX(),getBlockX()))-low.getX();
        if(!wild&&(!low.equals(forestScanMin)||!high.equals(forestScanMax))){forestScanMin=low;forestScanMax=high;forestScan=near;}
        int scan=wild?Math.floorMod(wildScan.getOrDefault(areaId,near),total):Math.floorMod(forestScan,total);
        int count=Math.min(budget,total);
        for(int i=0;i<count;i++){
            int index=(scan+i)%total,x=low.getX()+index%width,z=low.getZ()+index/width;
            if(!l.hasChunk(x>>4,z>>4))continue;
            int surface=l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            int localLow=surface-24, localHigh=surface;
            int anchorLow=low.getY()-3, anchorHigh=high.getY()+5;
            for(int range=0;range<2;range++){
                int bottom=Math.max(l.getMinBuildHeight()+1,range==0?anchorLow:localLow);
                int top=Math.min(l.getMaxBuildHeight()-1,range==0?anchorHigh:localHigh);
                for(int y=bottom;y<=top;y++){
                    if(range==1&&y>=anchorLow&&y<=anchorHigh)continue;
                    var at=new BlockPos(x,y,z);
                    var block=l.getBlockState(at);
                    if(block.is(BlockTags.LOGS)&&!l.getBlockState(at.below()).is(BlockTags.LOGS)
                        &&!d.reserved.containsKey(at.asLong())&&!retry.containsKey(at)&&l.getWorldBorder().isWithinBounds(at))hits.add(at);
                }
            }
        }
        if(wild)wildScan.put(areaId,(scan+count)%total);else forestScan=(scan+count)%total;
        hits.sort(Comparator.comparingDouble(p->p.distSqr(blockPosition())));
        boolean noSeed=false, blocked=false,unsafe=false;
        for(var p:hits.subList(0,Math.min(hits.size(),24))){
            var b=l.getBlockState(p);
            Item sap=wild?Items.AIR:sapling(b);
            if(!wild&&!isValidPlant(l,p,sap))continue;
            var cut=tree(l,inArea,p,b,wild);
            if(cut.isEmpty())cut=trunkInThicket(l,inArea,p,b,wild);
            if(cut.isEmpty()){unsafe=true;retry.put(p,tick+80);continue;}
            if(cut.stream().anyMatch(at->d.reserved.containsKey(at.asLong())))continue;
            boolean carried=wild||contains(cargo,sap);
            if(!carried && (carriedOnly||Stocks.count(l,v,sap)==0)){noSeed=true;continue;}
            var path=pathTo(l,p,true);
            if(path==null && !(adjacent(p,true)&&WorkNavigation.visible(l,this,getEyePosition(),p,true))){blocked=true;retry.put(p,tick+45);continue;}
            root=p;forestZone=areaId;seed=sap;firstLog=b;
            for(var at:cut)d.reserved.put(at.asLong(),getUUID());
            logs.addAll(cut);
            job=carried?Job.CUT:Job.SEED;
            state=carried?"cut":"get_seed";
            if(carried&&path!=null)workNav.adopt(p,true,tick,path);
            return true;
        }
        state=noSeed?Stocks.available(l,v).isEmpty()?"need_stock":"no_seed":blocked?"blocked_tree":unsafe?"unsafe_tree":"no_tree";return false;
    }
    boolean adjacent(BlockPos p,boolean tree){
        double dx=getX()-(p.getX()+.5), dz=getZ()-(p.getZ()+.5);
        return dx*dx+dz*dz<=(tree?6.3:8.9)&&Math.abs(getY()-p.getY())<=2.4;
    }
    Path pathTo(ServerLevel l,BlockPos p,boolean tree){return workNav.find(l,p,tree,Set.of());}
    Set<BlockPos> workStands(ServerLevel l,BlockPos p,boolean tree){
        if(p==null)return new HashSet<>();
        if(!tree&&Stocks.isChest(l,p))return Stocks.approaches(l,this,p);
        Set<BlockPos> options=new HashSet<>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int y=tree?-2:-1;y<=1;y++){
            if(x*x+z*z>5||x==0&&z==0)continue;
            var q=p.offset(x,y,z);
            if(!WorkerGroundNavigation.blockedFoot(l,q)&&l.getWorldBorder().isWithinBounds(q)
                &&(l.getBlockState(q.below()).isFaceSturdy(l,q.below(),Direction.UP)||l.getBlockState(q.below()).is(Blocks.FARMLAND))
                &&l.getBlockState(q).getCollisionShape(l,q).isEmpty()&&l.getBlockState(q.above()).getCollisionShape(l,q.above()).isEmpty()
                &&l.getFluidState(q).isEmpty()&&l.getFluidState(q.above()).isEmpty()
                &&l.getEntitiesOfClass(Worker.class,new net.minecraft.world.phys.AABB(q).inflate(-.13,.05,-.13),w->w!=this).isEmpty()
                &&WorkNavigation.visible(l,this,Vec3.atBottomCenterOf(q).add(0,getEyeHeight(),0),p,tree))options.add(q);
        }
        return options;
    }
    boolean reach(ServerLevel l,BlockPos p,long tick,boolean tree){
        boolean chest=!tree&&Stocks.isChest(l,p);
        if(p!=null&&l.hasChunkAt(p)&&(chest?Stocks.accessible(l,this,p):adjacent(p,tree)&&WorkNavigation.visible(l,this,getEyePosition(),p,tree))){
            workNav.reset();getNavigation().stop();getLookControl().setLookAt(p.getX()+.5,p.getY()+.6,p.getZ()+.5);return true;
        }
        workNav.advance(l,p,tree,tick);return false;
    }
    void stopPath(){stand=null;travelUntil=0;workNav.reset();getNavigation().stop();idleMovement.reset();getMoveControl().setWantedPosition(getX(),getY(),getZ(),0);}
    void release(SettlementData d){
        d.reserved.values().removeIf(getUUID()::equals);
        forestTools.reset();depot=null;root=null;seed=Items.AIR;firstLog=null;plantedOwed=false;felledRoot=false;forestZone=0;logs.clear();strike=0;stopPath();job=Job.FIND;
    }
    void fail(SettlementData d,long tick,String why){if(root!=null)retry.put(root,tick+140);release(d);state=why;next=tick+45;}
    private Container depot(ServerLevel l,SettlementData.Village v,long tick,Item item,int desired){
        var c=Stocks.at(l,v,depot);
        if(c!=null&&Stocks.registered(l,v,depot)&&contains(c,item))return c;
        depotRetry.values().removeIf(t->t<=tick);stopPath();
        depot=Stocks.pickSupplies(l,v,blockPosition(),item,desired,depotRetry.keySet());
        return Stocks.at(l,v,depot);
    }
    private void blockDepot(long tick){if(depot!=null)depotRetry.put(depot,tick+120);depot=null;stopPath();}
    private List<ItemStack> cargoForDeposit(){
        var loads=new ArrayList<ItemStack>(haul.cargo());
        if(!buildItem.isEmpty())loads.add(buildItem);
        for(var material:buildExtra)if(!material.isEmpty())loads.add(material);
        if(owner!=null&&level instanceof ServerLevel l){var v=SettlementData.get(l).get(owner);if(v!=null)loads.addAll(trees.refunds(v));}
        if(farm.hasReturn())loads.add(farm.returnCargo());
        if(returnLadders())loads.add(mine.ladderCargo());
        for(int i=0;i<cargo.getContainerSize();i++){
            var stack=cargo.getItem(i);if(!stack.isEmpty()&&(drainSaplings||!isSapling(stack.getItem())))loads.add(stack);
        }
        return loads;
    }
    static Container stock(ServerLevel l,SettlementData.Village v){return Stocks.at(l,v,v.stock);}
    static void insert(Container c,ItemStack s){
        for(int pass=0;pass<2&&!s.isEmpty();pass++)for(int i=0;i<c.getContainerSize()&&!s.isEmpty();i++){
            var actual=c.getItem(i);
            if(!c.canPlaceItem(i,s))continue;
            int lim=Math.min(s.getMaxStackSize(),c.getMaxStackSize());
            if(pass==0&&!actual.isEmpty()&&ItemStack.isSameItemSameTags(actual,s)&&actual.getCount()<lim){int n=Math.min(lim-actual.getCount(),s.getCount());actual.grow(n);s.shrink(n);}
            if(pass==1&&actual.isEmpty())c.setItem(i,s.split(lim));
        }
    }
    boolean takeSeed(Container c){
        if(containsSeed())return true;
        int remaining=1;
        if(level instanceof ServerLevel l&&owner!=null){
            var d=SettlementData.get(l);var v=d.get(owner);
            if(v!=null&&v.low!=null){
                int colleagues=l.getEntitiesOfClass(Worker.class,v.box().inflate(0,384,0),w->owner.equals(w.owner)
                    &&w.isAlive()&&v.prioritiesFor(w.getUUID()).ranking().contains(WorkPriorities.Kind.FOREST)).size();
                int stock=Blueprints.count(c,seed);
                // Don't take the only seedlings needed by other foresters.
                remaining=Math.max(1,Math.min(4,stock/Math.max(1,colleagues)));
            }
        }
        remaining=Math.min(remaining,carryRoom());
        for(int i=0;i<c.getContainerSize()&&remaining>0;i++)if(c.getItem(i).is(seed)){
            var item=c.getItem(i).copy();item.setCount(1);
            while(remaining>0&&c.getItem(i).is(seed)&&cargo.canAddItem(item)){
                cargo.addItem(c.removeItem(i,1));remaining--;
            }
        }
        if(containsSeed()){c.setChanged();return true;}
        return false;
    }
    void consumeSeed(){for(int i=0;i<cargo.getContainerSize();i++)if(cargo.getItem(i).is(seed)){cargo.removeItem(i,1);return;}}
    boolean containsSeed(){return contains(cargo,seed);}
    static boolean contains(Container c,Item seed){for(int i=0;i<c.getContainerSize();i++)if(c.getItem(i).is(seed))return true;return false;}
    private boolean returnLadders(){return !mine.ladderCargo().isEmpty()&&owner!=null&&level instanceof ServerLevel l&&mine.refundLadders(SettlementData.get(l).get(owner));}
    boolean hasHaul(){if(haul.pending()||!buildItem.isEmpty()||!buildExtra.isEmpty()||farm.hasReturn()||returnLadders())return true;
        if(owner!=null&&level instanceof ServerLevel l){var v=SettlementData.get(l).get(owner);if(v!=null&&!trees.refunds(v).isEmpty())return true;}for(int i=0;i<cargo.getContainerSize();i++)if(!cargo.getItem(i).isEmpty()&&(drainSaplings||!isSapling(cargo.getItem(i).getItem())))return true;return false;}
    static boolean isSapling(Item it){return it instanceof BlockItem b && b.getBlock() instanceof SaplingBlock;}
    static boolean isValidPlant(ServerLevel l,BlockPos root,Item sap){
        return sap instanceof BlockItem b && b.getBlock() instanceof SaplingBlock && b.getBlock().defaultBlockState().canSurvive(l,root);
    }
    static Item sapling(BlockState state){
        var id=ForgeRegistries.BLOCKS.getKey(state.getBlock());
        if(id==null||!id.getPath().endsWith("_log"))return Items.AIR;
        return ForgeRegistries.ITEMS.getValue(new ResourceLocation(id.getNamespace(),id.getPath().replaceFirst("_log$","_sapling")));
    }
    private static List<BlockPos> trunkInThicket(ServerLevel l,java.util.function.Predicate<BlockPos> inArea,BlockPos root,BlockState type,boolean wild){
        // Keep the conservative full-tree policy. For touching trunks, handle one vertical,
        // rooted column at a time rather than treating two trees as one uncuttable object.
        if(!type.hasProperty(RotatedPillarBlock.AXIS)||type.getValue(RotatedPillarBlock.AXIS)!=Direction.Axis.Y)return List.of();
        var out=new ArrayList<BlockPos>();
        for(int y=0;y<23;y++){
            var p=root.above(y);
            if(!l.hasChunkAt(p)||l.isOutsideBuildHeight(p)||!inArea.test(p)||!l.getWorldBorder().isWithinBounds(p))return List.of();
            var state=l.getBlockState(p);
            if(!state.is(type.getBlock())||state.getValue(RotatedPillarBlock.AXIS)!=Direction.Axis.Y){
                if(out.size()<2)return List.of();
                for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=-1;dy<=1;dy++){
                    if(dx*dx+dz*dz>4)continue;
                    var leaf=p.offset(dx,dy,dz);
                    if(l.hasChunkAt(leaf)){
                        var leaves=l.getBlockState(leaf);
                        if(leaves.is(BlockTags.LEAVES)&&leaves.hasProperty(LeavesBlock.PERSISTENT)&&!leaves.getValue(LeavesBlock.PERSISTENT))return out;
                    }
                }
                return List.of();
            }
            out.add(p);
        }
        return List.of();
    }
    static List<BlockPos> tree(ServerLevel l,SettlementData.Village v,BlockPos root,BlockState type){return tree(l,v::forest,root,type,false);}
    private static List<BlockPos> tree(ServerLevel l,java.util.function.Predicate<BlockPos> inArea,BlockPos root,BlockState type,boolean wild){
        var seen=new HashSet<BlockPos>();var todo=new ArrayDeque<BlockPos>();var out=new ArrayList<BlockPos>();
        todo.add(root);seen.add(root);boolean canopy=false;
        while(!todo.isEmpty()){
            var p=todo.removeFirst();
            if(!l.hasChunkAt(p))return List.of();
            var block=l.getBlockState(p);
            if(block.is(BlockTags.LEAVES)){
                if(!wild||block.hasProperty(LeavesBlock.PERSISTENT)&&!block.getValue(LeavesBlock.PERSISTENT))canopy=true;
                continue;
            }
            if(!block.is(type.getBlock()))continue;
            if(!inArea.test(p)||!l.getWorldBorder().isWithinBounds(p)||p.getY()>root.getY()+22||out.size()>=60)return List.of();
            if(!p.equals(root)&&p.getY()==root.getY()&&!l.getBlockState(p.below()).isAir())return List.of();
            out.add(p);
            for(int dy=0;dy<=1;dy++)for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var q=p.offset(dx,dy,dz);
                if(!l.isOutsideBuildHeight(q)&&seen.add(q))todo.add(q);
            }
        }
        if(!canopy||out.size()<2)return List.of();
        out.sort(Comparator.<BlockPos>comparingInt(BlockPos::getY).thenComparingDouble(p->p.distSqr(root)));
        return out;
    }
}
