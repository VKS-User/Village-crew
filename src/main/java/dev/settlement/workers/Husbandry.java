package dev.settlement.workers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.ForgeEventFactory;

/** One transient pair reservation per worker, with the physical feed persisted separately. */
final class Husbandry {
    private static final int CAP = 24, SEARCH_LIMIT = 32;

    enum Species {
        COW(EntityType.COW),MOOSHROOM(EntityType.MOOSHROOM),SHEEP(EntityType.SHEEP),PIG(EntityType.PIG),
        CHICKEN(EntityType.CHICKEN),RABBIT(EntityType.RABBIT),GOAT(EntityType.GOAT);
        final EntityType<?> type;
        Species(EntityType<?> type){this.type=type;}
        static Species of(Animal a){for(var s:values())if(s.type==a.getType())return s;return null;}
    }
    record Paddock(BlockPos low,BlockPos high,Map<Species,Integer> limits) {
        Paddock(BlockPos low,BlockPos high){this(low,high,Map.of());}
        Paddock{limits=Map.copyOf(limits);}
        int keep(Species k){return limits.getOrDefault(k,0);}
        Paddock withKeep(Species k,int count){
            if(count<0||count>CAP)return this;
            var map=new java.util.EnumMap<Species,Integer>(Species.class);map.putAll(limits);
            if(count==0)map.remove(k);else map.put(k,count);
            return new Paddock(low,high,map);
        }
        static Paddock of(BlockPos a, BlockPos b) {
            if (Math.abs((long)a.getX() - b.getX()) >= 16 || Math.abs((long)a.getZ() - b.getZ()) >= 16
                || Math.abs((long)a.getY() - b.getY()) > 2) return null;
            return new Paddock(new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ())),
                new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ())));
        }
        boolean contains(BlockPos p) {
            return p.getX() >= low.getX() && p.getX() <= high.getX() && p.getZ() >= low.getZ() && p.getZ() <= high.getZ()
                && p.getY() >= low.getY() && p.getY() <= high.getY() + 3;
        }
        boolean overlaps(Paddock p) { return box().intersects(p.box()); }
        AABB box() { return new AABB(low, high.offset(1, 4, 1)); }
        CompoundTag save() {
            var n = new CompoundTag();
            n.putLong("Low", low.asLong());
            n.putLong("High", high.asLong());
            var caps=new CompoundTag();limits.forEach((k,v)->caps.putInt(k.name(),v));n.put("Keep",caps);return n;
        }
        static Paddock load(CompoundTag n) {
            if(!n.contains("Low",Tag.TAG_LONG)||!n.contains("High",Tag.TAG_LONG))return null;
            var zone=of(BlockPos.of(n.getLong("Low")),BlockPos.of(n.getLong("High")));
            if(zone!=null){var caps=n.getCompound("Keep");for(var k:Species.values())zone=zone.withKeep(k,caps.getInt(k.name()));}
            return zone;
        }
    }

    private final Worker worker;
    private final AnimalCare care;
    private final Map<UUID,Long> blocked = new HashMap<>();
    private Paddock plot;
    private UUID first, second;
    private BlockPos source;
    private ItemStack feed = ItemStack.EMPTY;
    private boolean fedFirst;
    private long expire, finish, repath, nextSearch;

    Husbandry(Worker worker) { this.worker = worker;this.care=new AnimalCare(worker); }
    boolean active() { return first != null||care.active(); }
    int carried(){return feed.getCount();}
    void refundInactive(){
        if(first!=null||feed.isEmpty())return;
        var left=feed;feed=ItemStack.EMPTY;worker.stash(left);
    }

    private static boolean farmAnimal(Animal a) {
        var t = a.getType();
        return t == EntityType.COW || t == EntityType.MOOSHROOM || t == EntityType.SHEEP || t == EntityType.PIG
            || t == EntityType.CHICKEN || t == EntityType.RABBIT || t == EntityType.GOAT;
    }

    private static boolean ready(ServerLevel l, Paddock p, Animal a) {
        return a.isAlive() && a.getAge() == 0 && a.canFallInLove() && farmAnimal(a)
            && p.contains(a.blockPosition()) && l.getWorldBorder().isWithinBounds(a.blockPosition());
    }

    private static ItemStack suitable(Container c, Animal a, Animal b) {
        for (int i = 0; i < c.getContainerSize(); i++) {
            var item = c.getItem(i);
            if (item.isEmpty() || !a.isFood(item) || !b.isFood(item)) continue;
            int units = item.getCount();
            for (int j = i + 1; units < 2 && j < c.getContainerSize(); j++) {
                var other = c.getItem(j);
                if (ItemStack.isSameItemSameTags(item, other)) units += other.getCount();
            }
            if (units >= 2) return item.copy();
        }
        return ItemStack.EMPTY;
    }

    boolean start(ServerLevel l, SettlementData d, SettlementData.Village v, long now) {
        var pens=WorkZones.pens(v);
        if(pens.isEmpty()||now<nextSearch||active())return false;
        nextSearch=now+30;
        int from=Math.floorMod(penCursor++,pens.size());
        for(int i=0;i<pens.size();i++)if(tryPen(l,d,v,now,pens.get((i+from)%pens.size())))return true;
        return false;
    }
    private int penCursor;
    private boolean tryPen(ServerLevel l, SettlementData d, SettlementData.Village v,long now,Paddock area){
        if (!ForgeEventFactory.getMobGriefingEvent(l, worker)) {
            worker.workState("animal_protected");
            return false;
        }
        blocked.values().removeIf(t -> t <= now);
        var herd = l.getEntitiesOfClass(Animal.class, area.box(), a -> farmAnimal(a) && area.contains(a.blockPosition()));
        if(care.start(l,d,v,area,herd,now))return true;
        long jobsHere = herd.stream().filter(a -> d.animalClaims.containsKey(a.getUUID())).count();
        if (herd.size() + (jobsHere + 1) / 2 >= CAP) { worker.workState("animal_full"); return false; }
        var available = new ArrayList<Animal>();
        for (var a : herd) if (ready(l, area, a) && !d.animalClaims.containsKey(a.getUUID()) && !blocked.containsKey(a.getUUID())) available.add(a);
        available.sort(Comparator.comparingDouble(worker::distanceToSqr));
        boolean pairFound = false;
        var withoutFeed = new HashSet<EntityType<?>>();
        int scanned = 0;
        for (int i = 0; i < available.size() && scanned < SEARCH_LIMIT; i++) {
            var firstAnimal = available.get(i);
            if (withoutFeed.contains(firstAnimal.getType())) continue;
            // Each fenced animal can only belong to one worker's two-unit feeding job.
            for (int j = i + 1; j < available.size() && scanned < SEARCH_LIMIT; j++) {
                var secondAnimal = available.get(j);
                if (firstAnimal.getType() != secondAnimal.getType() || firstAnimal.distanceToSqr(secondAnimal) > 36) continue;
                scanned++;
                pairFound = true;
                var depot = Stocks.pick(l, v, worker.blockPosition(), c -> !suitable(c, firstAnimal, secondAnimal).isEmpty(), java.util.Set.of());
                if (depot == null) { withoutFeed.add(firstAnimal.getType()); break; }
                var c = Stocks.at(l, v, depot);
                if (c == null) continue;
                if (suitable(c, firstAnimal, secondAnimal).isEmpty()) continue;
                first = firstAnimal.getUUID(); second = secondAnimal.getUUID();
                d.animalClaims.put(first, worker.getUUID());
                d.animalClaims.put(second, worker.getUUID());
                plot = area; source = depot; expire = now + 160;
                worker.stopPath(); worker.workState("animal_get_feed");
                return true;
            }
        }
        worker.workState(pairFound ? "animal_feed_missing" : "animal_wait");
        return false;
    }

    void tick(ServerLevel l, SettlementData d, SettlementData.Village v, long now) {
        if(care.active()){care.tick(l,d,v,now);return;}
        if (!active()) return;
        var a = l.getEntity(first) instanceof Animal animal ? animal : null;
        var b = l.getEntity(second) instanceof Animal animal ? animal : null;
        if (!WorkZones.penActive(v,plot) || b == null || a == null
            || !worker.getUUID().equals(d.animalClaims.get(first)) || !worker.getUUID().equals(d.animalClaims.get(second))
            || !ready(l, plot, b) || !fedFirst && !ready(l, plot, a)
            || fedFirst && (!a.isAlive() || !plot.contains(a.blockPosition()) || !a.isInLove())
            || a.distanceToSqr(b) > 64) {
            fail(d, now, "animal_wait"); return;
        }
        if (source != null) {
            var c = Stocks.at(l, v, source);
            if (c == null || !Stocks.registered(l, v, source) || suitable(c, a, b).isEmpty()) {
                fail(d, now, "animal_feed_missing"); return;
            }
            if (!reachDepot(l, now)) {
                if (now >= expire || worker.travelExpired(now)) fail(d, now, "animal_path");
                return;
            }
            if(worker.carryRoom()<2){fail(d,now,"stock_full");return;}
            var selected = suitable(c, a, b);
            feed = selected.copy(); feed.setCount(0);
            for (int i = 0; i < c.getContainerSize() && feed.getCount() < 2; i++) {
                if (ItemStack.isSameItemSameTags(selected, c.getItem(i))) {
                    var taken = c.removeItem(i, 2 - feed.getCount());
                    feed.grow(taken.getCount());
                }
            }
            c.setChanged();
            if (feed.getCount() != 2 || !a.isFood(feed) || !b.isFood(feed)) {
                fail(d, now, "animal_feed_missing"); return;
            }
            source = null; expire = now + 160; repath = 0;
            worker.stopPath(); worker.workState("animal_feed");
            return;
        }
        var target = fedFirst ? b : a;
        if (!target.isFood(feed) || feed.isEmpty() || now >= expire) { fail(d, now, "animal_path"); return; }
        if (!canTouch(l, target)) {
            finish = 0;
            if (now >= repath) {
                var path = worker.getNavigation().createPath(target, 1);
                if (path != null && path.canReach()) worker.getNavigation().moveTo(path, .93);
                repath = now + 14;
            }
            return;
        }
        worker.getNavigation().stop();
        worker.getLookControl().setLookAt(target);
        if (finish == 0) { finish = now + worker.workTicks(WorkPriorities.Kind.HUSBANDRY,12); worker.swing(InteractionHand.MAIN_HAND); return; }
        if (now < finish) return;
        // Honor Forge's interaction protections, without using a player's permission or hand inventory.
        if (!ForgeEventFactory.getMobGriefingEvent(l, worker)
            || ForgeHooks.onInteractEntity(FakePlayerFactory.getMinecraft(l), target, InteractionHand.MAIN_HAND) != null) {
            fail(d, now, "animal_protected"); return;
        }
        target.setInLove(FakePlayerFactory.getMinecraft(l));
        feed.shrink(1);
        if (!fedFirst) {
            fedFirst = true; finish = repath = 0; expire = now + 160;
        } else {
            worker.earn(WorkPriorities.Kind.HUSBANDRY);clear(d); worker.workState("waiting"); worker.defer(now + 12);
            nextSearch = now + 90;
        }
    }

    private boolean canTouch(ServerLevel l, Animal a) {
        if (worker.distanceToSqr(a) > 7.3) return false;
        var point = a.position().add(0, .45 * a.getBbHeight(), 0);
        return l.clip(new ClipContext(worker.getEyePosition(), point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, worker)).getType() == HitResult.Type.MISS;
    }

    private boolean reachDepot(ServerLevel l, long now) {
        return worker.reach(l, source, now, false);
    }

    private void fail(SettlementData d, long now, String status) {
        if (first != null) blocked.put(first, now + 100);
        if (second != null) blocked.put(second, now + 100);
        clear(d); worker.workState(status); worker.defer(now + 12); nextSearch = now + 45;
    }

    void clear(SettlementData d) {
        care.clear(d);
        boolean wasActive = active();
        if (first != null) d.animalClaims.remove(first, worker.getUUID());
        if (second != null) d.animalClaims.remove(second, worker.getUUID());
        if (!feed.isEmpty()) { var saved=feed;feed=ItemStack.EMPTY;worker.stash(saved); }
        first = second = null; source = null; plot = null;
        finish = expire = repath = 0; fedFirst = false;
        if (wasActive) worker.stopPath();
    }

    void save(CompoundTag n) {care.save(n); if (!feed.isEmpty()) n.put("HusbandryFeed", feed.save(new CompoundTag())); }
    void load(CompoundTag n) {care.load(n);
        // Claims are intentionally not persisted. A reloaded worker returns in-transit feed as cargo.
        feed = ItemStack.of(n.getCompound("HusbandryFeed"));
    }
    void drop() { care.drop();if (!feed.isEmpty()) worker.spawnAtLocation(feed); feed = ItemStack.EMPTY; }
}
