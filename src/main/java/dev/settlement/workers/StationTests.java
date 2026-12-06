package dev.settlement.workers;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.*;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class StationTests {
    @GameTest(template="settlement_test",timeoutTicks=690)
    public static void distinctCatalogsAndStationJobs(GameTestHelper t){
        var s=workshop(t);var v=s.village();var l=t.getLevel();var d=s.data();
        var cook=new BlockPos(3,1,7);var forge=new BlockPos(7,1,7);
        t.setBlock(cook,Blocks.FURNACE);t.setBlock(forge,Blocks.ANVIL);
        cook=t.absolutePos(cook);forge=t.absolutePos(forge);
        var cp=cook;var fp=forge;
        var furnace=Crafting.Station.FURNACE;var anvil=Crafting.Station.ANVIL;
        check(t,Crafting.catalog(l,furnace).contains(Items.COOKED_BEEF)&&!Crafting.catalog(l,furnace).contains(Items.IRON_SWORD),"Invalid furnace catalog");
        check(t,Crafting.catalog(l,anvil).contains(Items.IRON_SWORD)&&!Crafting.catalog(l,Crafting.Station.TABLE).contains(Items.IRON_SWORD),"Weapons not reserved for anvil");
        var stock=Worker.stock(l,v);
        stock.setItem(0,new ItemStack(Items.BEEF));stock.setItem(1,new ItemStack(Items.CHARCOAL));
        stock.setItem(2,new ItemStack(Items.IRON_INGOT,2));stock.setItem(3,new ItemStack(Items.STICK));
        check(t,"craft_invalid".equals(Crafting.add(l,d,v,Items.IRON_SWORD,1,false,cp,furnace)),"Wrong station accepted");
        check(t,Crafting.add(l,d,v,Items.COOKED_BEEF,1,false,cp,furnace)==null,"Could not order food");
        check(t,Crafting.add(l,d,v,Items.IRON_SWORD,1,false,fp,anvil)==null,"Could not order weapon");
        var saved=SettlementData.load(d.save(new CompoundTag())).get(s.owner());
        check(t,saved.crafts.values().stream().anyMatch(x->cp.equals(x.station)&&x.kind==furnace),"Station lost after reload");
        var a=worker(t,s,3,2);var b=worker(t,s,7,2);
        for(var kind:WorkPriorities.COLUMNS)v.priorities.set(kind.ordinal(),0);
        v.priority(a.getUUID(),WorkPriorities.Kind.COOK.ordinal(),1);
        v.priority(b.getUUID(),WorkPriorities.Kind.SMITH.ordinal(),1);
        check(t,saved.crafts.values().stream().anyMatch(x->x.discipline()==WorkPriorities.Kind.COOK),"Cooking discipline not derived after save");
        check(t,saved.crafts.values().stream().anyMatch(x->x.discipline()==WorkPriorities.Kind.SMITH),"Smithing discipline not derived after save");
        final int[] firing={0,0};
        t.startSequence().thenWaitUntil(()->{
            int busy=0;
            for(var w:java.util.List.of(a,b))if(w.status().equals(furnace.workState())||w.status().equals(anvil.workState())){
                busy++;
                if(stockCount(t,s,Items.COOKED_BEEF)==0){check(t,w==a&&w.adjacent(cp,false),"Cooking job ignored rank or furnace");firing[0]++;}
                else {check(t,w==b&&w.adjacent(fp,false),"Smithing job ignored rank or anvil");firing[1]++;}
            }
            check(t,busy<=1,"Multiple crafters");
            check(t,v.crafts.isEmpty()&&stockCount(t,s,Items.COOKED_BEEF)==1&&stockCount(t,s,Items.IRON_SWORD)==1,"Waiting for outputs "+a.status()+"/"+b.status());
        }).thenExecute(()->{
            check(t,firing[0]>=100&&firing[1]>=20,"Did not wait for station work");
            check(t,stockCount(t,s,Items.BEEF)==0&&stockCount(t,s,Items.CHARCOAL)==0&&stockCount(t,s,Items.STICK)==0&&stockCount(t,s,Items.IRON_INGOT)==0,"Ingredients/fuel not accounted for");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test")
    public static void perResidentPrioritySurvivesReload(GameTestHelper t){
        var s=setup(t,0);var a=worker(t,s,3,2);var b=worker(t,s,7,2);
        var kind=WorkPriorities.Kind.FOREST;
        s.village().priorities.set(kind.ordinal(),1);
        s.village().priority(a.getUUID(),kind.ordinal(),3);
        var loaded=SettlementData.load(s.data().save(new CompoundTag())).get(s.owner());
        check(t,loaded.prioritiesFor(a.getUUID()).get(kind)==3&&loaded.prioritiesFor(b.getUUID()).get(kind)==1,"Priority did not remain individual or old default was lost");
        t.succeed();
    }
    @GameTest(template="settlement_test",timeoutTicks=400)
    public static void expandedCatalogDraftUsesMaterials(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        var at=t.absolutePos(new BlockPos(3,1,6));int kind=Blueprints.type(Blocks.RED_CONCRETE);
        check(t,kind>=Blueprints.BLOCKS.length,"Expanded building block missing");
        check(t,Blueprints.draft(l,s.data(),v,at,kind)==null,"Cannot draw expanded block");
        check(t,Blueprints.draft(l,s.data(),v,at.above(),Blueprints.type(Blocks.BEDROCK))!=null,"Invalid material accepted");
        var saved=SettlementData.load(s.data().save(new CompoundTag())).get(s.owner());
        check(t,saved.projects.values().iterator().next().cells.get(at)==kind,"Saved registry block not restored");
        var w=worker(t,s,3,2);
        t.startSequence().thenIdle(30).thenExecute(()->{
            check(t,l.getBlockState(at).isAir(),"Draft placed a real block");
            Worker.stock(l,v).setItem(0,new ItemStack(Items.RED_CONCRETE));
            var id=v.projects.values().iterator().next().id;
            check(t,Blueprints.activate(l,s.data(),v,id)==null,"Cannot activate draft");
        }).thenWaitUntil(()->check(t,l.getBlockState(at).is(Blocks.RED_CONCRETE),"Expanded block not built: "+w.status()))
          .thenExecute(()->check(t,stockCount(t,s,Items.RED_CONCRETE)==0,"Construction didn't consume material")).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=280)
    public static void removeFieldCancelsWorkerWithoutTouchingCrops(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();v.low=null;v.high=null;
        BlockPos at=new BlockPos(4,1,7);var soil=t.absolutePos(at);
        var ripe=Blocks.WHEAT.defaultBlockState().setValue(net.minecraft.world.level.block.CropBlock.AGE,7);
        l.setBlockAndUpdate(soil,Blocks.FARMLAND.defaultBlockState().setValue(net.minecraft.world.level.block.FarmBlock.MOISTURE,7));
        l.setBlockAndUpdate(soil.above(),ripe);
        t.setBlock(at.east(),Blocks.WATER);
        check(t,s.data().setField(s.owner(),Fields.of(soil,soil,Fields.CROPS[0])),"Could not mark field");
        var w=worker(t,s,4,2);
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals("farm_harvest"),"Worker did not start field task"))
            .thenExecute(()->check(t,s.data().setField(s.owner(),null),"Could not remove zone"))
            .thenIdle(35).thenExecute(()->{
                check(t,l.getBlockState(soil).is(Blocks.FARMLAND)&&l.getBlockState(soil.above()).equals(ripe),"Removing field altered world blocks");
                check(t,!s.data().fieldClaims.containsKey(soil.asLong()),"Task claim still active");
            }).thenSucceed();
    }
    @GameTest(template="settlement_test")
    public static void testPlanDoesNotGrantFreeMaterialsOffline(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var v=s.village();
        var at=t.absolutePos(new BlockPos(4,1,7));
        check(t,Blueprints.draft(l,s.data(),v,at,0)==null,"Cannot draw test project");
        var q=v.projects.values().iterator().next();
        check(t,Blueprints.activate(l,s.data(),v,q.id)==null,"Cannot activate test project");
        v.testMode=true;
        check(t,!Blueprints.free(l,s.owner(),q)&&Blueprints.views(l,s.data(),v).get(0).shortages().size()==1,"Offline owner was allowed to build without materials");
        t.succeed();
    }
}
