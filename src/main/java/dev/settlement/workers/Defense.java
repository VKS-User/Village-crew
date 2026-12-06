package dev.settlement.workers;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.Blocks;

final class Defense {
    static final int MELEE=0, RANGED=1;
    private static final EquipmentSlot[] ARMOR={EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
    private final EnumMap<EquipmentSlot,ItemStack> civilianArmor=new EnumMap<>(EquipmentSlot.class);
    private final ArrayList<ItemStack> returnKit=new ArrayList<>();
    private final Map<BlockPos,Long> blockedReturn=new HashMap<>();
    private BlockPos returnStock,previousPost;
    private UUID following;
    private long returnRetry;
    private Mob enemy;
    private UUID designated;
    private long targetSince;
    private long searchAt, moveAt, attackAt, gearAt, deadline, drawAt;
    private BlockPos destination, supply, via;
    private Vec3 progress;
    private long stalledAt;
    private int detours;
    private boolean running, reached, blocked, equipped, rearm;
    private ItemStack civilian=ItemStack.EMPTY, sword=ItemStack.EMPTY, bow=ItemStack.EMPTY, shield=ItemStack.EMPTY;
    private ItemStack civilianOff=ItemStack.EMPTY;
    private int ammo, activeRole;
    private final Set<BlockPos> tried=new HashSet<>();
    private final String[] choices=new String[ResidentChoices.SIZE];
    private void refreshChoices(Worker w){
        boolean changed=false;
        for(int i=ResidentChoices.MAIN;i<choices.length;i++){
            String current=ResidentChoices.value(w,i);
            if(!current.equals(choices[i])){choices[i]=current;changed=true;}
        }
        if(changed){if(supply!=null)w.stopPath();supply=null;gearAt=0;tried.clear();}
    }
    private String choice(int field){return choices[field]==null?"":choices[field];}
    private String weaponChoice(){
        var filter=choice(ResidentChoices.MAIN);
        if(filter.isEmpty())return filter;
        var id=net.minecraft.resources.ResourceLocation.tryParse(filter);
        var item=id==null?null:net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(id);
        if(item==null)return "";
        boolean works=activeRole==RANGED?(item instanceof BowItem||item instanceof CrossbowItem):(item instanceof SwordItem||item instanceof AxeItem);
        return works?filter:"";
    }
    private boolean armorMatches(ItemStack stack,EquipmentSlot slot){
        String selected=choice(ResidentChoices.armorField(slot));
        return selected.isEmpty()?stack.is(iron(slot)):ResidentChoices.matches(selected,stack);
    }
    private boolean weaponMatches(ItemStack stack){
        return (activeRole==RANGED?ranged(stack):melee(stack))&&ResidentChoices.matches(weaponChoice(),stack);
    }
    private boolean wantsWeapon(Worker w){
        return w.getMainHandItem().isEmpty()||!weaponChoice().isEmpty()&&!weaponMatches(w.getMainHandItem());
    }
    private boolean wantsArmor(Worker w,EquipmentSlot slot){
        return w.getItemBySlot(slot).isEmpty()||!choice(ResidentChoices.armorField(slot)).isEmpty()&&!armorMatches(w.getItemBySlot(slot),slot);
    }
    private void swapKit(Worker w,EquipmentSlot slot,ItemStack fresh){
        if(fresh.isEmpty())return;
        queueReturn(w.getItemBySlot(slot));w.setItemSlot(slot,fresh);
    }

    void save(CompoundTag n){
        var x=new CompoundTag();x.putBoolean("Equipped",equipped);x.putInt("Mode",activeRole);x.putInt("Ammo",ammo);
        x.put("Civilian",civilian.save(new CompoundTag()));x.put("CivilianOff",civilianOff.save(new CompoundTag()));
        x.put("Sword",sword.save(new CompoundTag()));x.put("Bow",bow.save(new CompoundTag()));x.put("Shield",shield.save(new CompoundTag()));
        if(destination!=null){x.putLong("Post",destination.asLong());x.putBoolean("Run",running);}
        if(previousPost!=null)x.putLong("Previous",previousPost.asLong());
        if(following!=null)x.putUUID("Following",following);
        var armor=new CompoundTag();civilianArmor.forEach((slot,stack)->armor.put(slot.getName(),stack.save(new CompoundTag())));
        x.put("CivilianArmor",armor);
        var kit=new net.minecraft.nbt.ListTag();for(var s:returnKit)if(!s.isEmpty())kit.add(s.save(new CompoundTag()));
        x.put("ReturnKit",kit);
        if(designated!=null)x.putUUID("Target",designated);
        n.put("SettlementArms",x);
    }
    void load(CompoundTag n){
        var x=n.getCompound("SettlementArms");equipped=x.getBoolean("Equipped");activeRole=x.getInt("Mode")==RANGED?RANGED:MELEE;
        ammo=Math.max(0,Math.min(64,x.getInt("Ammo")));
        civilian=ItemStack.of(x.getCompound("Civilian"));civilianOff=ItemStack.of(x.getCompound("CivilianOff"));
        sword=ItemStack.of(x.getCompound("Sword"));bow=ItemStack.of(x.getCompound("Bow"));shield=ItemStack.of(x.getCompound("Shield"));
        destination=x.contains("Post",net.minecraft.nbt.Tag.TAG_LONG)?BlockPos.of(x.getLong("Post")):null;
        designated=x.hasUUID("Target")?x.getUUID("Target"):null;running=x.getBoolean("Run");
        previousPost=x.contains("Previous",net.minecraft.nbt.Tag.TAG_LONG)?BlockPos.of(x.getLong("Previous")):null;
        following=x.hasUUID("Following")?x.getUUID("Following"):null;
        civilianArmor.clear();var armor=x.getCompound("CivilianArmor");
        for(var slot:ARMOR){var stack=ItemStack.of(armor.getCompound(slot.getName()));if(!stack.isEmpty())civilianArmor.put(slot,stack);}
        returnKit.clear();var kit=x.getList("ReturnKit",net.minecraft.nbt.Tag.TAG_COMPOUND);
        for(int i=0;i<Math.min(96,kit.size());i++)queueReturn(ItemStack.of(kit.getCompound(i)));
        rearm=equipped;
    }
    boolean equipped(){return equipped;}
    void enter(Worker w){
        w.setCombatVisible(true);refreshChoices(w);
        if(!equipped){
            clothingAt=null;
            civilian=w.getMainHandItem();civilianOff=w.getOffhandItem();
            for(var slot:ARMOR){
                var stack=w.getItemBySlot(slot);if(!stack.isEmpty())civilianArmor.put(slot,stack);
                w.setItemSlot(slot,ItemStack.EMPTY);
            }
            activeRole=w.combatRole();equipped=true;equipRole(w);reuseReturned(w);
            rearm=true;gearAt=0;returnStock=null;tried.clear();
        }
    }
    private void equipRole(Worker w){
        w.setItemSlot(EquipmentSlot.MAINHAND,activeRole==RANGED?bow:sword);
        w.setItemSlot(EquipmentSlot.OFFHAND,activeRole==MELEE?shield:ItemStack.EMPTY);
        if(activeRole==RANGED)bow=ItemStack.EMPTY;
        else {sword=ItemStack.EMPTY;shield=ItemStack.EMPTY;}
    }
    private void storeRole(Worker w){
        if(activeRole==RANGED)bow=w.getMainHandItem();
        else {sword=w.getMainHandItem();shield=w.getOffhandItem();}
        w.setItemSlot(EquipmentSlot.MAINHAND,ItemStack.EMPTY);w.setItemSlot(EquipmentSlot.OFFHAND,ItemStack.EMPTY);
    }
    private static Item iron(EquipmentSlot slot){
        return switch(slot){
            case HEAD -> Items.IRON_HELMET;
            case CHEST -> Items.IRON_CHESTPLATE;
            case LEGS -> Items.IRON_LEGGINGS;
            case FEET -> Items.IRON_BOOTS;
            default -> Items.AIR;
        };
    }
    private void queueReturn(ItemStack posted){
        if(posted.isEmpty())return;
        for(var have:returnKit)if(ItemStack.isSameItemSameTags(have,posted)&&have.getCount()<have.getMaxStackSize()){
            int moved=Math.min(posted.getCount(),have.getMaxStackSize()-have.getCount());have.grow(moved);posted.shrink(moved);
            if(posted.isEmpty())return;
        }
        returnKit.add(posted);
    }
    private void reuseReturned(Worker w){
        for(var item:returnKit){
            if(w.getMainHandItem().isEmpty()&&weaponMatches(item))
                w.setItemSlot(EquipmentSlot.MAINHAND,item.split(1));
            if(activeRole==MELEE&&w.getOffhandItem().isEmpty()&&item.is(Items.SHIELD)&&ResidentChoices.matches(choice(ResidentChoices.OFF),item))w.setItemSlot(EquipmentSlot.OFFHAND,item.split(1));
            if(activeRole==RANGED&&ammo<16&&item.is(Items.ARROW))ammo+=item.split(16-ammo).getCount();
            for(var slot:ARMOR)if(w.getItemBySlot(slot).isEmpty()&&armorMatches(item,slot))w.setItemSlot(slot,item.split(1));
        }
        returnKit.removeIf(ItemStack::isEmpty);
    }
    void peace(Worker w){
        w.setCombatVisible(false);
        if(equipped){
            w.stopUsingItem();storeRole(w);w.setItemSlot(EquipmentSlot.MAINHAND,civilian);w.setItemSlot(EquipmentSlot.OFFHAND,civilianOff);
            for(var slot:ARMOR){
                queueReturn(w.getItemBySlot(slot));
                w.setItemSlot(slot,civilianArmor.getOrDefault(slot,ItemStack.EMPTY));
            }
            civilianArmor.clear();civilian=civilianOff=ItemStack.EMPTY;equipped=false;
        }
        // Older saves can have unequipped military kit held internally.
        queueReturn(sword);queueReturn(bow);queueReturn(shield);if(ammo>0)queueReturn(new ItemStack(Items.ARROW,ammo));
        sword=bow=shield=ItemStack.EMPTY;ammo=0;
        enemy=null;designated=following=null;targetSince=0;destination=supply=via=previousPost=null;
        searchAt=moveAt=attackAt=gearAt=deadline=drawAt=returnRetry=0;returnStock=null;tried.clear();rearm=false;
    }
    boolean peaceTick(ServerLevel l,Worker w,SettlementData.Village v,long now){
        // Pre-upgrade inventories may still contain spare military gear after loading a peaceful save.
        if(!equipped&&(!sword.isEmpty()||!bow.isEmpty()||!shield.isEmpty()||ammo>0))peace(w);
        if(returnKit.isEmpty())return civilianGear(l,w,v,now);
        if(now<returnRetry)return false;
        if(returnStock==null){
            blockedReturn.values().removeIf(t->t<=now);
            returnStock=Stocks.depositTarget(l,v,w.blockPosition(),returnKit,blockedReturn.keySet());
            if(returnStock==null){returnRetry=now+50;return false;}
            w.stopPath();
        }
        var c=Stocks.at(l,v,returnStock);
        if(c==null||!Stocks.canDeposit(l,v,returnStock,c,returnKit)||w.travelExpired(now)){
            blockedReturn.put(returnStock,now+160);returnStock=null;returnRetry=now+12;w.stopPath();return false;
        }
        if(!w.reach(l,returnStock,now,false)){w.workState("war_return_kit");return true;}
        for(var s:returnKit)Stocks.deposit(l,v,returnStock,c,s);
        returnKit.removeIf(ItemStack::isEmpty);c.setChanged();returnStock=null;w.stopPath();
        returnRetry=now+5;return false;
    }
    private long clothingAfter;
    private BlockPos clothingAt;
    private boolean civilianGear(ServerLevel l,Worker w,SettlementData.Village v,long now){
        boolean legs=w.getItemBySlot(EquipmentSlot.LEGS).isEmpty(), feet=w.getItemBySlot(EquipmentSlot.FEET).isEmpty();
        if(!legs&&!feet||now<clothingAfter)return false;
        if(clothingAt==null){
            clothingAt=Stocks.pick(l,v,w.blockPosition(),c->legs&&Worker.contains(c,Items.LEATHER_LEGGINGS)
                ||feet&&Worker.contains(c,Items.LEATHER_BOOTS),Set.of());
            if(clothingAt==null){clothingAfter=now+180;return false;}
            w.stopPath();
        }
        var c=Stocks.at(l,v,clothingAt);
        if(c==null||!Stocks.registered(l,v,clothingAt)||w.travelExpired(now)){clothingAt=null;clothingAfter=now+180;w.stopPath();return false;}
        if(!w.reach(l,clothingAt,now,false)){w.workState("civilian_gear");return true;}
        if(legs){var stack=Blueprints.take(c,Items.LEATHER_LEGGINGS,1);if(!stack.isEmpty())w.setItemSlot(EquipmentSlot.LEGS,stack);}
        if(feet){var stack=Blueprints.take(c,Items.LEATHER_BOOTS,1);if(!stack.isEmpty())w.setItemSlot(EquipmentSlot.FEET,stack);}
        clothingAt=null;clothingAfter=now+90;w.stopPath();return false;
    }
    void drop(Worker w){
        peace(w);
        for(var s:returnKit)if(!s.isEmpty())w.spawnAtLocation(s);
        returnKit.clear();
        for(var slot:ARMOR){
            var s=w.getItemBySlot(slot);if(!s.isEmpty()){w.setItemSlot(slot,ItemStack.EMPTY);w.spawnAtLocation(s);}
        }
    }
    void change(Worker w,int role){
        w.setCombatRole(role);
        if(!equipped)return;
        if(activeRole!=role){w.stopUsingItem();storeRole(w);activeRole=role;equipRole(w);}
        reuseReturned(w);supply=null;gearAt=drawAt=0;tried.clear();w.stopPath();moveAt=0;rearm=true;
    }
    void order(Worker w,BlockPos feet,boolean fast){
        previousPost=destination==null?w.blockPosition().immutable():destination;
        following=null;destination=feet.immutable();running=fast;reached=blocked=false;deadline=0;moveAt=0;enemy=null;
        via=null;progress=null;stalledAt=0;detours=0;designated=null;targetSince=0;
        drawAt=0;w.stopUsingItem();if(supply==null||!rearm)w.stopPath();
    }
    void attack(Worker w,Mob target){
        previousPost=destination==null?w.blockPosition().immutable():destination;
        clearAttack(w,target);
    }
    private void clearAttack(Worker w,Mob target){
        following=null;destination=via=null;reached=blocked=false;deadline=0;moveAt=searchAt=0;targetSince=0;
        enemy=target;designated=target==null?null:target.getUUID();
        drawAt=0;w.stopUsingItem();if(supply==null||!rearm)w.stopPath();
    }
    void follow(Worker w,UUID player){
        if(!player.equals(following))previousPost=destination==null?w.blockPosition().immutable():destination;
        clearAttack(w,null);following=player;
    }
    boolean returnPrevious(Worker w){
        if(previousPost==null)return false;
        var post=previousPost;order(w,post,false);previousPost=null;return true;
    }
    private boolean followTick(ServerLevel l,Worker w,SettlementData.Village v,long now){
        if(following==null)return false;
        var player=l.getPlayerByUUID(following);
        if(!(player instanceof ServerPlayer p)||!p.isAlive()||p.isSpectator()||!v.contains(p.blockPosition())){
            if(w.getNavigation().isInProgress())w.stopPath();
            w.workState("war_follow_wait");return true;
        }
        if(w.distanceToSqr(p)>12&&now>=moveAt){
            moveAt=now+13;BlockPos best=null;double score=Double.MAX_VALUE;
            var center=p.blockPosition();var pos=w.blockPosition();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)
                if(Math.max(Math.abs(x),Math.abs(z))==2)for(int y:new int[]{0,1,-1,2,-2}){
                    var at=center.offset(x,y,z);
                    if(!safeTile(l,v,at))continue;
                    double d=at.distSqr(pos);if(d<score){score=d;best=at;}
                }
            if(best!=null){
                var path=w.getNavigation().createPath(best,0);
                if(path!=null&&path.canReach())w.getNavigation().moveTo(path,w.distanceToSqr(p)>64?1.32:1);
            }
        }else if(w.distanceToSqr(p)<6&&w.getNavigation().isInProgress())w.stopPath();
        w.workState("war_follow");return true;
    }
    static boolean validTarget(ServerLevel l,SettlementData.Village v,Mob target){
        return target instanceof Enemy&&target.isAlive()&&l.hasChunkAt(target.blockPosition())&&v.contains(target.blockPosition())
            &&l.getWorldBorder().isWithinBounds(target.blockPosition());
    }
    static boolean safeTile(ServerLevel l,SettlementData.Village v,BlockPos p){
        if(!l.hasChunkAt(p)||!v.contains(p)||l.isOutsideBuildHeight(p.above())||!l.getWorldBorder().isWithinBounds(p))return false;
        var floor=l.getBlockState(p.below());var a=l.getBlockState(p);var b=l.getBlockState(p.above());
        return floor.isFaceSturdy(l,p.below(),Direction.UP)&&!floor.is(Blocks.MAGMA_BLOCK)
            &&a.getCollisionShape(l,p).isEmpty()&&b.getCollisionShape(l,p.above()).isEmpty()
            &&a.getFluidState().isEmpty()&&b.getFluidState().isEmpty()
            &&!a.is(Blocks.FIRE)&&!a.is(Blocks.SOUL_FIRE)&&!a.is(Blocks.POWDER_SNOW);
    }
    static List<BlockPos> formation(ServerLevel l,SettlementData.Village v,List<Worker> squad,BlockPos center,int style){
        if(squad.isEmpty())return List.of();
        double dx=center.getX()-squad.stream().mapToDouble(Worker::getX).average().orElse(0);
        double dz=center.getZ()-squad.stream().mapToDouble(Worker::getZ).average().orElse(0);
        int fx=Math.abs(dx)>Math.abs(dz)?(dx<0?-1:1):0, fz=fx==0?(dz<0?-1:1):0;
        var result=new ArrayList<BlockPos>();var used=new HashSet<BlockPos>();
        for(int i=0;i<squad.size();i++){
            int side=style==1?0:style==2?(i%2)*3-(squad.size()>1?1:0):2*i-(squad.size()-1);
            int forward=style==1?-2*i:style==2?-(i/2)*3:0;
            var want=center.offset(fx*forward-fz*side,0,fz*forward+fx*side);
            BlockPos best=null;
            for(int radius=0;radius<=3&&best==null;radius++)for(int x=-radius;x<=radius&&best==null;x++)
                for(int z=-radius;z<=radius&&best==null;z++)if(Math.max(Math.abs(x),Math.abs(z))==radius)
                    for(int y:new int[]{0,1,-1,2,-2}){
                        var p=want.offset(x,y,z);
                        if(!used.contains(p)&&safeTile(l,v,p)){best=p;break;}
                    }
            if(best==null)return List.of();
            result.add(best);used.add(best);
        }
        return result;
    }
    private static boolean melee(ItemStack s){return s.getItem() instanceof SwordItem||s.getItem() instanceof AxeItem;}
    private static boolean ranged(ItemStack s){return s.getItem() instanceof BowItem||s.getItem() instanceof CrossbowItem;}
    private boolean needed(ItemStack s,Worker w){
        if(s.isEmpty())return false;
        for(var slot:ARMOR)if(wantsArmor(w,slot)&&armorMatches(s,slot))return true;
        return (activeRole==RANGED
            ? wantsWeapon(w)&&weaponMatches(s)||ammo<16&&s.is(Items.ARROW)
            : wantsWeapon(w)&&weaponMatches(s)||w.getOffhandItem().isEmpty()&&s.is(Items.SHIELD)&&ResidentChoices.matches(choice(ResidentChoices.OFF),s));
    }
    private boolean gear(ServerLevel l,Worker w,SettlementData.Village v,long now){
        if(now<gearAt)return rearm;
        var noNeed=!wantsWeapon(w)&&(activeRole==RANGED?ammo>=16:!w.getOffhandItem().isEmpty())
            &&Arrays.stream(ARMOR).noneMatch(slot->wantsArmor(w,slot));
        if(noNeed){gearAt=now+120;rearm=false;return false;}
        if(supply==null){
            supply=Stocks.pick(l,v,w.blockPosition(),c->{for(int i=0;i<c.getContainerSize();i++)if(needed(c.getItem(i),w))return true;return false;},tried);
            if(supply==null||tried.size()>=4){supply=null;tried.clear();gearAt=now+80;rearm=false;return false;}
            w.stopPath();
        }
        var c=Stocks.at(l,v,supply);
        if(c==null||!Stocks.registered(l,v,supply)||w.travelExpired(now)){
            tried.add(supply);supply=null;gearAt=now+8;w.stopPath();return rearm;
        }
        if(!w.reach(l,supply,now,false)){w.workState("war_gear");return true;}
        if(wantsWeapon(w)&&(w.getMainHandItem().isEmpty()||returnKit.size()<80)){
            int best=-1;float value=-1;
            for(int i=0;i<c.getContainerSize();i++){
                var s=c.getItem(i);
                if(weaponMatches(s)){
                    float score=activeRole==MELEE?(s.is(Items.IRON_AXE)||s.is(Items.IRON_SWORD)?100:0)
                        +(s.getItem() instanceof SwordItem sw?sw.getDamage():s.getItem() instanceof AxeItem ax?ax.getAttackDamage():0):s.getMaxDamage()-s.getDamageValue();
                    if(score>value){best=i;value=score;}
                }
            }
            if(best>=0)swapKit(w,EquipmentSlot.MAINHAND,c.removeItem(best,1));
        }
        for(int i=0;i<c.getContainerSize();i++){
            var stack=c.getItem(i);
            for(var slot:ARMOR)if(wantsArmor(w,slot)&&armorMatches(stack,slot)
                &&(w.getItemBySlot(slot).isEmpty()||returnKit.size()<80))swapKit(w,slot,c.removeItem(i,1));
            if(activeRole==MELEE&&w.getOffhandItem().isEmpty()&&stack.is(Items.SHIELD)&&ResidentChoices.matches(choice(ResidentChoices.OFF),stack))w.setItemSlot(EquipmentSlot.OFFHAND,c.removeItem(i,1));
            if(activeRole==RANGED&&ammo<16&&stack.is(Items.ARROW))ammo+=c.removeItem(i,16-ammo).getCount();
        }
        c.setChanged();tried.add(supply);supply=null;gearAt=now+8;w.stopPath();
        if(destination!=null&&!blocked){reached=false;deadline=moveAt=0;}
        return rearm;
    }
    private boolean position(ServerLevel l,Worker w,SettlementData.Village v,long now){
        if(destination==null||reached||blocked)return false;
        var end=Vec3.atBottomCenterOf(destination);
        if(w.distanceToSqr(end)<1.44){w.stopPath();via=null;reached=true;return false;}
        if(deadline==0)deadline=now+Math.min(1100,300+(long)(w.distanceToSqr(end)>625?400:10*Math.sqrt(w.distanceToSqr(end))));
        if(now>=deadline){w.stopPath();blocked=true;return false;}
        if(progress==null||progress.distanceToSqr(w.position())>.21){progress=w.position();stalledAt=now;}
        if(via!=null&&w.distanceToSqr(Vec3.atBottomCenterOf(via))<1.6){via=null;w.stopPath();moveAt=now;}
        if(now-stalledAt>=26){
            // A second resident can cross the same vanilla path. Walk around it and then continue to the assigned tile.
            var here=w.blockPosition();
            int x=Integer.signum(destination.getX()-here.getX()), z=Integer.signum(destination.getZ()-here.getZ());
            if(x==0&&z==0)x=1;
            int side=(detours++%2==0?1:-1);
            via=null;w.stopPath();
            for(int step=2;step<=3;step++){
                var candidate=here.offset(-z*step*side,0,x*step*side);
                if(!safeTile(l,v,candidate))continue;
                var path=w.getNavigation().createPath(candidate,0);
                if(path!=null&&path.canReach()&&w.getNavigation().moveTo(path,running?1.38:.92)){via=candidate;break;}
            }
            moveAt=now+8;stalledAt=now;
        }else if(now>=moveAt&&w.getNavigation().isDone()){
            moveAt=now+9;
            var at=via==null?destination:via;
            var path=safeTile(l,v,at)?w.getNavigation().createPath(at,0):null;
            if(path!=null&&path.canReach())w.getNavigation().moveTo(path,running?1.38:.92);
            else via=null;
        }
        w.workState(running?"war_run":"war_march");return true;
    }
    void tick(ServerLevel l,Worker w,SettlementData.Village v,long now){
        enter(w);
        if(rearm){
            if(gear(l,w,v,now))return;
            rearm=false;
            if(destination!=null&&!blocked){reached=false;deadline=moveAt=0;}
        }
        if(position(l,w,v,now))return;
        if(designated!=null){
            if(targetSince==0)targetSince=now;
            var target=l.getEntity(designated);
            if(target instanceof Mob marked&&validTarget(l,v,marked)&&w.distanceToSqr(marked)<=2500&&now-targetSince<800){
                if(enemy!=marked){enemy=marked;w.stopPath();moveAt=0;drawAt=0;w.stopUsingItem();}
            }else if(target==null&&now-targetSince<=40){enemy=null;}
            else {
                designated=null;enemy=null;targetSince=0;w.stopPath();moveAt=0;drawAt=0;w.stopUsingItem();
            }
        }
        if(enemy!=null&&designated==null&&!eligible(w,v,enemy)){enemy=null;w.stopPath();moveAt=0;drawAt=0;w.stopUsingItem();}
        if(enemy==null&&designated==null&&now>=searchAt){
            searchAt=now+12;
            enemy=l.getEntitiesOfClass(Mob.class,w.getBoundingBox().inflate(19,5,19),e->eligible(w,v,e)).stream()
                .min(Comparator.comparingDouble(w::distanceToSqr)).orElse(null);
        }
        if(enemy==null){
            if(destination!=null){
                if(!blocked&&gear(l,w,v,now))return;
                if(reached&&w.distanceToSqr(Vec3.atBottomCenterOf(destination))>=1.44){
                    reached=false;deadline=moveAt=0;via=null;progress=null;stalledAt=0;detours=0;
                }
                if(position(l,w,v,now))return;
                w.workState(blocked?"war_no_path":"war_position");return;
            }
            if(gear(l,w,v,now))return;
            if(followTick(l,w,v,now))return;
            w.workState("war_guard");
            if(now>=moveAt){
                moveAt=now+40;
                if(w.distanceToSqr(v.bell.getX()+.5,v.bell.getY()+.5,v.bell.getZ()+.5)>16){
                    if(w.getNavigation().isDone()||w.travelExpired(now))w.stopPath();
                    w.stationWalk(l,v.bell,now);
                }
            }
            return;
        }
        if(supply!=null){supply=null;w.stopPath();}
        w.workState("war_fighting");w.getLookControl().setLookAt(enemy,30,30);
        double d=w.distanceToSqr(enemy);
        boolean sight=w.hasLineOfSight(enemy);
        if(activeRole==RANGED&&ammo>0&&ranged(w.getMainHandItem())&&sight&&d<=196){
            w.getNavigation().stop();
            if(drawAt==0&&now>=attackAt){drawAt=now+(w.getMainHandItem().getItem() instanceof CrossbowItem?27:18);w.startUsingItem(InteractionHand.MAIN_HAND);}
            if(drawAt!=0&&now>=drawAt)shoot(l,w,now);
        }else if(d<5&&sight){
            w.getNavigation().stop();
            if(drawAt!=0){drawAt=0;w.stopUsingItem();}
            if(now>=attackAt){
                attackAt=now+19;w.stopUsingItem();w.swing(InteractionHand.MAIN_HAND);
                var held=w.getMainHandItem();float damage=held.getItem() instanceof SwordItem sw?sw.getDamage()+1:held.getItem() instanceof AxeItem ax?ax.getAttackDamage()+1:4;
                if(enemy.hurt(DamageSource.mobAttack(w),damage)&&melee(held))
                    held.hurtAndBreak(1,w,e->e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
            }else if(now+7<attackAt&&w.getOffhandItem().is(Items.SHIELD)&&!w.isUsingItem())w.startUsingItem(InteractionHand.OFF_HAND);
        }else if(now>=moveAt){
            moveAt=now+10;w.stopUsingItem();drawAt=0;
            // Keep a posted worker from chasing past its assignment; it still swings or shoots from its station.
            if(destination==null||destination.distSqr(enemy.blockPosition())<36)
                w.getNavigation().moveTo(enemy,1.08);
        }
    }
    private void shoot(ServerLevel l,Worker w,long now){
        drawAt=0;attackAt=now+18;w.stopUsingItem();
        var arrow=((ArrowItem)Items.ARROW).createArrow(l,new ItemStack(Items.ARROW),w);
        double x=enemy.getX()-w.getX(),z=enemy.getZ()-w.getZ();
        double y=enemy.getY(.4)-arrow.getY();
        arrow.shoot(x,y+Math.sqrt(x*x+z*z)*.17,z,1.55f,Math.max(1.5f,3.0f-.30f*w.professions.level(WorkPriorities.Kind.TRAIN)));
        if(l.addFreshEntity(arrow)){
            ammo--;w.swing(InteractionHand.MAIN_HAND);
            w.getMainHandItem().hurtAndBreak(1,w,e->e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
        }
    }
    private boolean eligible(Worker w,SettlementData.Village v,Mob e){
        return w.level instanceof ServerLevel l&&validTarget(l,v,e)&&w.distanceToSqr(e)<625
            &&(destination==null||destination.distSqr(e.blockPosition())<(activeRole==RANGED?196:36));
    }

}
