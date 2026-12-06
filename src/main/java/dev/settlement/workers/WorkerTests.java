package dev.settlement.workers;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class WorkerTests {
    static void check(GameTestHelper t,boolean ok,String message){if(!ok)t.fail(message);}
    record Setup(SettlementData data,SettlementData.Village village,UUID owner){}
    static Setup setup(GameTestHelper t,int saplings){
        var l=t.getLevel();
        for(int x=0;x<=10;x++) for(int z=0;z<=10;z++)t.setBlock(new BlockPos(x,0,z),Blocks.DIRT);
        BlockPos bell=t.absolutePos(new BlockPos(5,1,1)), chest=t.absolutePos(new BlockPos(5,1,3));
        l.setBlockAndUpdate(bell,Blocks.BELL.defaultBlockState());
        l.setBlockAndUpdate(chest,Blocks.CHEST.defaultBlockState());
        var data=SettlementData.get(l);
        data.villages.values().removeIf(v->v.bell.equals(bell));
        UUID owner=UUID.randomUUID();
        data.create(owner,bell);var v=data.get(owner);
        v.stock=chest;
        check(t,data.setForest(owner,t.absolutePos(new BlockPos(2,1,5)),t.absolutePos(new BlockPos(8,1,8))),"Could not set forest");
        if(saplings>0) Worker.stock(l,v).setItem(0,new ItemStack(Items.BIRCH_SAPLING,saplings));
        return new Setup(data,v,owner);
    }
    static BlockPos tree(GameTestHelper t,int x,int z){
        BlockPos p=new BlockPos(x,1,z);
        t.setBlock(p,Blocks.BIRCH_LOG);t.setBlock(p.above(),Blocks.BIRCH_LOG);t.setBlock(p.above(2),Blocks.BIRCH_LOG);t.setBlock(p.above(3),Blocks.BIRCH_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE,1));
        return t.absolutePos(p);
    }
    static Worker worker(GameTestHelper t,Setup s,int x,int z){
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(x,1,z));w.setOwner(s.owner);s.data.add(s.owner,w.getUUID());return w;
    }
    static int stockCount(GameTestHelper t,Setup s,Item item){
        var c=Worker.stock(t.getLevel(),s.village);int n=0;
        for(int i=0;i<c.getContainerSize();i++)if(c.getItem(i).is(item))n+=c.getItem(i).getCount();
        return n;
    }
    @GameTest(template="settlement_test",timeoutTicks=670)
    public static void twoWorkersSeparateTrees(GameTestHelper t){
        var s=setup(t,2);
        var left=tree(t,3,7);var right=tree(t,7,7);var outside=tree(t,9,9);
        var a=worker(t,s,3,2);var b=worker(t,s,7,2);
        t.runAfterDelay(25,()->{
            var aa=s.data.reserved.get(left.asLong());var bb=s.data.reserved.get(right.asLong());
            check(t,aa!=null&&bb!=null&&!aa.equals(bb),"Did not claim different trees: "+aa+" / "+bb+" states "+a.status()+" / "+b.status()+" at "+a.blockPosition()+"/"+b.blockPosition()+" ground "+a.isOnGround()+"/"+b.isOnGround()+" to "+left+"/"+right);
        });
        t.succeedWhen(()->{
            check(t,t.getLevel().getBlockState(left).is(Blocks.BIRCH_SAPLING),"Left tree not replanted: "+a.status()+" root="+t.getLevel().getBlockState(left)+" loc="+a.blockPosition()+" alive="+a.isAlive());
            check(t,t.getLevel().getBlockState(right).is(Blocks.BIRCH_SAPLING),"Right tree not replanted: "+b.status()+" root="+t.getLevel().getBlockState(right)+" loc="+b.blockPosition()+" alive="+b.isAlive());
            check(t,stockCount(t,s,Items.BIRCH_LOG)==6,"Expected six logs on stockpile: "+stockCount(t,s,Items.BIRCH_LOG));
            check(t,stockCount(t,s,Items.BIRCH_SAPLING)==0,"Extra saplings taken or generated");
            check(t,t.getLevel().getBlockState(outside).is(Blocks.BIRCH_LOG),"Outside tree touched");
        });
    }
    @GameTest(template="settlement_test",timeoutTicks=130)
    public static void noSeedLeavesTreeAlone(GameTestHelper t){
        var s=setup(t,0);var root=tree(t,4,7);var w=worker(t,s,4,3);
        t.runAfterDelay(100,()->{
            check(t,t.getLevel().getBlockState(root).is(Blocks.BIRCH_LOG),"Felled tree without its sapling");
            check(t,"no_seed".equals(w.status()),"Missing sapling not reported: "+w.status());
            t.succeed();
        });
    }
    @GameTest(template="settlement_test")
    public static void layoutRoundTrip(GameTestHelper t){
        var s=setup(t,4);var w=worker(t,s,3,3);
        var v=SettlementData.load(s.data.save(new net.minecraft.nbt.CompoundTag())).get(s.owner);
        check(t,v.bell.equals(s.village.bell)&&v.stock.equals(s.village.stock)&&v.low.equals(s.village.low)&&v.high.equals(s.village.high),"Layout lost");
        check(t,v.workerNumbers.get(w.getUUID())==1,"Worker number lost");
        check(t,v.contains(new BlockPos(v.minX()+127,1,v.minZ()+127))&&!v.contains(new BlockPos(v.minX()+128,1,v.minZ()+127)),"8x8 chunk boundary");
        t.succeed();
    }
    @GameTest(template="settlement_test",timeoutTicks=430)
    public static void missingStockDoesNotLoseLogs(GameTestHelper t){
        var s=setup(t,1);var root=tree(t,5,7);var w=worker(t,s,4,3);
        t.startSequence().thenWaitUntil(()->check(t,t.getLevel().getBlockState(root).is(Blocks.BIRCH_SAPLING),"Waiting for tree to be replanted: "+w.status()))
            .thenExecute(()->{
                var c=Worker.stock(t.getLevel(),s.village);
                for(int i=0;i<c.getContainerSize();i++)c.setItem(i,new ItemStack(Items.COBBLESTONE,64));
            }).thenWaitUntil(()->check(t,"stock_full".equals(w.status()),"Waiting for full stockpile report: "+w.status()))
            .thenExecute(()->Worker.stock(t.getLevel(),s.village).setItem(4,ItemStack.EMPTY))
            .thenWaitUntil(()->check(t,stockCount(t,s,Items.BIRCH_LOG)==3,"Logs lost after stock was full"))
            .thenSucceed();
    }
    static String activeBlock(net.minecraft.server.level.ServerLevel l,Setup s,BlockPos at,int kind){
        var error=Blueprints.draft(l,s.data,s.village,at,kind);
        return error==null?Blueprints.activate(l,s.data,s.village,s.village.buildSerial):error;
    }
    static java.util.List<BlockPos> floor(BlockPos at){
        var list=new java.util.ArrayList<BlockPos>();
        for(int x=0;x<3;x++)for(int z=0;z<3;z++)list.add(at.offset(x,0,z));
        return list;
    }
    @GameTest(template="settlement_test",timeoutTicks=560)
    public static void timberBlueprintWithTwoBuilders(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        s.village.low=null;s.village.high=null;
        var at=t.absolutePos(new BlockPos(4,1,7));
        var hold=Worker.stock(l,s.village);
        hold.setItem(0,new ItemStack(Items.OAK_PLANKS,9));
        for(var cell:floor(at))check(t,Blueprints.draft(l,s.data,s.village,cell,0)==null,"Draft floor");
        check(t,Blueprints.activate(l,s.data,s.village,s.village.buildSerial)==null,"Confirm floor");
        var a=worker(t,s,3,3);var b=worker(t,s,7,3);
        final boolean[] parallel={false};
        t.startSequence().thenWaitUntil(()->{
            parallel[0]=parallel[0]||s.data.buildClaims.values().stream().filter(id->id.equals(a.getUUID())||id.equals(b.getUUID())).distinct().count()==2;
            check(t,s.village.projects.isEmpty(),"Builders still working: "+a.status()+"/"+a.blockPosition()+" "+b.status()+"/"+b.blockPosition()+" stock="+stockCount(t,s,Items.OAK_PLANKS)+" plans="+Blueprints.views(l,s.data,s.village));
        }).thenExecute(()->{
            check(t,parallel[0],"Didn't see two unique reservations");
            for(var q:floor(at))check(t,l.getBlockState(q).is(Blocks.OAK_PLANKS),"Missing floor "+q);
            check(t,stockCount(t,s,Items.OAK_PLANKS)==0,"Incorrect resource accounting");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=380)
    public static void blueprintWaitsAndResumes(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        s.village.low=null;s.village.high=null;
        var at=t.absolutePos(new BlockPos(5,1,7));
        check(t,activeBlock(l,s,at,6)==null,"Queue stone bricks");
        var w=worker(t,s,4,4);
        t.startSequence().thenIdle(35).thenExecute(()->{
            var view=Blueprints.views(l,s.data,s.village).get(0);
            check(t,l.getBlockState(at).isAir()&&view.reason()==1&&view.shortages().get(0).count()==1,"Missing resource state");
            check(t,activeBlock(l,s,at,6).equals("overlap"),"Duplicate reservation accepted");
            var village=SettlementData.load(s.data.save(new net.minecraft.nbt.CompoundTag())).get(s.owner);
            check(t,village.projects.values().iterator().next().cells.get(at)==6,"Blueprint didn't survive save");
            Worker.stock(l,s.village).setItem(0,new ItemStack(Items.STONE_BRICKS));
        }).thenWaitUntil(()->check(t,l.getBlockState(at).is(Blocks.STONE_BRICKS),"Project didn't resume: "+w.status()))
            .thenExecute(()->check(t,stockCount(t,s,Items.STONE_BRICKS)==0&&s.village.projects.isEmpty(),"Incorrect finishing state"))
            .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=380)
    public static void cancelRefundsInTransit(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        s.village.low=null;s.village.high=null;
        var at=t.absolutePos(new BlockPos(7,1,8));
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.OAK_PLANKS));
        check(t,activeBlock(l,s,at,0)==null,"Queue simple block");
        var w=worker(t,s,5,4);
        t.startSequence().thenWaitUntil(()->check(t,w.hasBuildItem(),"Worker hasn't collected its block"))
            .thenExecute(()->{s.village.projects.clear();s.data.setDirty();})
            .thenWaitUntil(()->check(t,stockCount(t,s,Items.OAK_PLANKS)==1,"Cancelled blueprint didn't return material"))
            .thenExecute(()->check(t,l.getBlockState(at).isAir()&&!s.data.buildClaims.containsKey(at.asLong()),"Cancelled cell modified"))
            .thenSucceed();
    }
    @GameTest(template="settlement_test")
    public static void manualFootprintAndSlice(GameTestHelper t){
        var at=t.absolutePos(new BlockPos(5,1,5));
        var ground=Blueprints.footprint(java.util.List.of(at,at.above(3),at.east(2),at.east(2).above()));
        check(t,ground.size()==2&&ground.contains(at)&&ground.contains(at.east(2))&&!ground.contains(at.east()),"Wrong footprint: "+ground);
        var layer=new SliceState.Slice(at.getX(),at.getZ(),at.getY()+1);
        check(t,!layer.hides(at.above())&&layer.hides(at.above(2))&&!layer.hides(at.west().above(5)),"Scoped slice boundaries incorrect");
        t.succeed();
    }


    static Setup workshop(GameTestHelper t){
        var s=setup(t,0);
        s.village.low=null;s.village.high=null;
        t.setBlock(new BlockPos(5,1,8),Blocks.CRAFTING_TABLE);
        s.village.table=t.absolutePos(new BlockPos(5,1,8));
        return s;
    }
    @GameTest(template="settlement_test",timeoutTicks=550)
    public static void oneCrafterWalksAndUsesTable(GameTestHelper t){
        var s=workshop(t);var l=t.getLevel();
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.OAK_PLANKS,16));
        check(t,Crafting.add(l,s.data,s.village,Items.CHEST,2,false)==null,"Failed to queue");
        var a=worker(t,s,4,2);var b=worker(t,s,7,2);
        final int[] swings={0};
        t.startSequence().thenWaitUntil(()->{
            int making=0;
            for(var w:java.util.List.of(a,b))if(w.status().equals("craft_make")){
                making++;
                check(t,w.adjacent(s.village.table,false),"Crafting started away from table");
                if(stockCount(t,s,Items.CHEST)==0)swings[0]++;
            }
            check(t,making<=1,"Two active crafters");
            check(t,s.village.crafts.isEmpty()&&stockCount(t,s,Items.CHEST)==2,"Waiting for two products on shelf: "+a.status()+"/"+b.status()+" count "+stockCount(t,s,Items.CHEST));
        }).thenExecute(()->{
            check(t,swings[0]>10,"No time spent visibly crafting");
            check(t,stockCount(t,s,Items.OAK_PLANKS)==0,"Wrong material count");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=420)
    public static void interruptedCraftReturnsIngredients(GameTestHelper t){
        var s=workshop(t);var l=t.getLevel();
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.OAK_LOG));
        check(t,Crafting.add(l,s.data,s.village,Items.OAK_PLANKS,4,false)==null,"Queue planks");
        var w=worker(t,s,4,3);
        t.startSequence().thenWaitUntil(()->check(t,w.status().equals("craft_walk"),"Waiting for pickup"))
            .thenExecute(()->l.removeBlock(s.village.table,false))
            .thenWaitUntil(()->check(t,stockCount(t,s,Items.OAK_LOG)==1&&s.village.crafter==null,"Input was not refunded"))
            .thenExecute(()->check(t,s.village.crafts.size()==1&&stockCount(t,s,Items.OAK_PLANKS)==0,"Produced without table"))
            .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=650)
    public static void craftQueueFeedsBlueprint(GameTestHelper t){
        var s=workshop(t);var l=t.getLevel();
        var at=t.absolutePos(new BlockPos(7,1,5));
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.OAK_LOG));
        check(t,activeBlock(l,s,at,0)==null,"Queue one missing plank");
        var def=Blueprints.views(l,s.data,s.village).get(0).shortages().get(0);
        var item=Blueprints.BLOCKS[def.type()].asItem();
        check(t,Crafting.add(l,s.data,s.village,item,def.count(),true)==null,"Queue supply");
        check(t,Crafting.add(l,s.data,s.village,item,def.count(),true)==null&&s.village.crafts.values().iterator().next().left==1,"Double enqueue for same shortage");
        var restored=SettlementData.load(s.data.save(new net.minecraft.nbt.CompoundTag())).get(s.owner);
        check(t,restored.table.equals(s.village.table)&&restored.crafts.values().iterator().next().item==item,"Lost queue during save");
        var w=worker(t,s,4,4);
        t.startSequence().thenWaitUntil(()->check(t,l.getBlockState(at).is(Blocks.OAK_PLANKS),"Waiting for crafted parts: "+w.status()))
            .thenExecute(()->check(t,stockCount(t,s,Items.OAK_PLANKS)==3&&stockCount(t,s,Items.OAK_LOG)==0,"Recipe batch, placement or surplus incorrect"))
            .thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=470)
    public static void missingOrderDoesNotBlockTheQueue(GameTestHelper t){
        var s=workshop(t);var l=t.getLevel();
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.OAK_LOG));
        check(t,Crafting.add(l,s.data,s.village,Items.DIAMOND_PICKAXE,1,false)==null,"Queue unavailable item");
        check(t,Crafting.add(l,s.data,s.village,Items.OAK_PLANKS,4,false)==null,"Queue available item");
        var w=worker(t,s,4,3);
        t.succeedWhen(()->{
            check(t,stockCount(t,s,Items.OAK_PLANKS)==4&&stockCount(t,s,Items.DIAMOND_PICKAXE)==0,"Later order did not complete: "+w.status());
            check(t,s.village.crafts.size()==1&&s.village.crafts.values().iterator().next().item==Items.DIAMOND_PICKAXE,"Missing order should wait");
        });
    }

    @GameTest(template="settlement_test",timeoutTicks=580)
    public static void buildAndCraftFindSecondaryStock(GameTestHelper t){
        var s=workshop(t);var l=t.getLevel();
        var b=new BlockPos(8,1,3);t.setBlock(b,Blocks.CHEST);var at=t.absolutePos(b);
        check(t,Stocks.admit(l,s.data,s.owner,s.village,java.util.List.of(at),false),"Extra stock not accepted");
        var original=s.village.stock;
        var other=Stocks.at(l,s.village,at);other.setItem(0,new ItemStack(Items.OAK_LOG));
        check(t,Worker.stock(l,s.village)!=null&&s.village.stock.equals(original),"Original stock lost");
        var target=t.absolutePos(new BlockPos(6,1,7));
        check(t,activeBlock(l,s,target,0)==null,"Blueprint");
        check(t,Crafting.add(l,s.data,s.village,Items.OAK_PLANKS,1,false)==null,"Order");
        var w=worker(t,s,4,3);
        t.succeedWhen(()->{
            check(t,l.getBlockState(target).is(Blocks.OAK_PLANKS),"Blueprint never received crafted goods: "+w.status());
            check(t,Stocks.count(l,s.village,Items.OAK_LOG)==0&&Stocks.count(l,s.village,Items.OAK_PLANKS)==3,"Supplies lost or duplicated");
            check(t,Stocks.positions(SettlementData.load(s.data.save(new net.minecraft.nbt.CompoundTag())).get(s.owner)).size()==2,"Extra stock lost on save");
        });
    }
    @GameTest(template="settlement_test")
    public static void groupStockRejectsInvalidBatchAndDeduplicatesDoubleChest(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        var a=t.absolutePos(new BlockPos(7,1,5));
        var b=a.east();
        var f=net.minecraft.core.Direction.NORTH;
        l.setBlockAndUpdate(a,Blocks.CHEST.defaultBlockState().setValue(net.minecraft.world.level.block.ChestBlock.FACING,f)
            .setValue(net.minecraft.world.level.block.ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.LEFT));
        l.setBlockAndUpdate(b,Blocks.CHEST.defaultBlockState().setValue(net.minecraft.world.level.block.ChestBlock.FACING,f)
            .setValue(net.minecraft.world.level.block.ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.RIGHT));
        check(t,!Stocks.admit(l,s.data,s.owner,s.village,java.util.List.of(a,a.above(2)),false)&&Stocks.positions(s.village).size()==1,"Invalid batch changed stock");
        check(t,Stocks.admit(l,s.data,s.owner,s.village,java.util.List.of(a,b),false)&&Stocks.positions(s.village).size()==2,"Double chest counted twice");
        check(t,Stocks.admit(l,s.data,s.owner,s.village,java.util.List.of(b),true)&&Stocks.positions(s.village).size()==1,"Cannot unassign via other half");
        t.succeed();
    }

    @GameTest(batch="isolated_blueprint",template="settlement_test",timeoutTicks=460)
    public static void draftSurvivesSaveAndWaitsForBuild(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        s.village.low=null;s.village.high=null;
        var at=t.absolutePos(new BlockPos(5,1,7));var erase=at.east();
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.OAK_PLANKS,2));
        var w=worker(t,s,4,4);
        check(t,"bad_plan".equals(Blueprints.draft(l,s.data,s.village,at,Integer.MAX_VALUE)),"Preset injection accepted");
        check(t,Blueprints.draft(l,s.data,s.village,at,0)==null&&Blueprints.draft(l,s.data,s.village,erase,0)==null,"Manual draft");
        int id=s.village.buildSerial;
        var save=s.data.save(new net.minecraft.nbt.CompoundTag());
        var restored=SettlementData.load(save).get(s.owner).projects.get(id);
        check(t,restored!=null&&!restored.active&&restored.cells.size()==2,"Draft lost on save");
        var legacy=restored.save();legacy.remove("Active");
        check(t,Blueprints.Project.load(legacy).active,"Legacy project no longer active");
        t.startSequence().thenIdle(74).thenExecute(()->{
            check(t,l.getBlockState(at).isAir()&&l.getBlockState(erase).isAir()&&stockCount(t,s,Items.OAK_PLANKS)==2
                &&!s.data.buildClaims.containsKey(at.asLong())&&!w.hasBuildItem(),"Unauthorized draft: blocks="+l.getBlockState(at)+"/"+l.getBlockState(erase)+" stock="+stockCount(t,s,Items.OAK_PLANKS)+" claim="+s.data.buildClaims.get(at.asLong())+" held="+w.hasBuildItem());
            check(t,Blueprints.erase(s.data,s.village,id,erase),"Could not edit draft");
            check(t,Blueprints.activate(l,s.data,s.village,id)==null,"Build confirmation");
            check(t,!Blueprints.erase(s.data,s.village,id,at),"Edited active project");
        }).thenWaitUntil(()->check(t,l.getBlockState(at).is(Blocks.OAK_PLANKS),"Activated draft did not get built"))
            .thenExecute(()->check(t,l.getBlockState(erase).isAir()&&stockCount(t,s,Items.OAK_PLANKS)==1,"Wrong material or erased block built")).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=200)
    public static void nearbyWorkersDoNotTalkTogether(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        var one=worker(t,s,3,4);var two=worker(t,s,4,4);
        check(t,Worker.speechScene("build_place").equals("build"),"Wrong speech context");
        check(t,one.trySpeech(l,l.getGameTime(),"build1")&&!two.trySpeech(l,l.getGameTime(),"idle1"),"Overlapping speech");
        t.runAfterDelay(77,()->{
            check(t,one.speech().isEmpty()&&two.trySpeech(l,l.getGameTime(),"idle2"),"Speech did not clear");
            t.succeed();
        });
    }

    static Fields.Plot demoField(GameTestHelper t,Setup s,Fields.Crop crop){
        var left=t.absolutePos(new BlockPos(3,0,7));var right=t.absolutePos(new BlockPos(7,0,7));
        var f=Fields.of(left,right,crop);
        check(t,s.data.setField(s.owner,f),"Could not mark field");
        t.setBlock(new BlockPos(5,0,8),Blocks.WATER);
        for(int x=2;x<=8;x++)t.setBlock(new BlockPos(x,1,9),Blocks.GLOWSTONE);
        return f;
    }
    @GameTest(template="settlement_test",timeoutTicks=590)
    public static void farmersReserveDifferentBedsAndStoreHarvest(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var f=demoField(t,s,Fields.Crop.WHEAT);
        s.village.priorities.set(WorkPriorities.Kind.FARM.ordinal(),1);
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.WHEAT_SEEDS,8));
        var a=f.low();var b=f.high();
        var protectedOutside=a.west();
        var farmland=Blocks.FARMLAND.defaultBlockState().setValue(net.minecraft.world.level.block.FarmBlock.MOISTURE,7);
        final Worker[] workers=new Worker[2];
        final boolean[] independent={false};
        t.startSequence().thenIdle(15).thenExecute(()->{
            for(var p:java.util.List.of(a,b,protectedOutside)){
                check(t,l.getRawBrightness(p.above(),0)>=8||l.canSeeSky(p.above()),"Test bed lacks light: "+p);
                l.setBlockAndUpdate(p,farmland);
                l.setBlockAndUpdate(p.above(),Blocks.WHEAT.defaultBlockState().setValue(net.minecraft.world.level.block.CropBlock.AGE,7));
            }
        }).thenIdle(8).thenExecute(()->{
            for(var p:java.util.List.of(a,b,protectedOutside)){
                var state=l.getBlockState(p.above());
                check(t,state.is(Blocks.WHEAT)&&Fields.Crop.WHEAT.block.isMaxAge(state),"Mature test crop did not survive fixture preparation: "+p+" "+state);
            }
            workers[0]=worker(t,s,3,4);workers[1]=worker(t,s,7,4);
        }).thenWaitUntil(()->{
            var x=s.data.fieldClaims.get(a.asLong());var y=s.data.fieldClaims.get(b.asLong());
            independent[0]|=x!=null&&y!=null&&!x.equals(y);
            check(t,stockCount(t,s,Items.WHEAT)>=2&&BlockPos.betweenClosedStream(f.low(),f.high()).anyMatch(p->!p.equals(a)&&!p.equals(b)&&l.getBlockState(p.above()).is(Blocks.WHEAT)),
                "Waiting for harvest and sow: "+workers[0].status()+"/"+workers[1].status()+" wheat "+stockCount(t,s,Items.WHEAT));
        }).thenExecute(()->{
            check(t,independent[0],"Workers never claimed different ripe beds");
            check(t,BlockPos.betweenClosedStream(f.low(),f.high()).anyMatch(p->!p.equals(a)&&!p.equals(b)&&l.getBlockState(p).is(Blocks.FARMLAND)),"Unprepared bed was not tilled");
            check(t,Fields.Crop.WHEAT.block.isMaxAge(l.getBlockState(protectedOutside.above())),"Outside crop changed");
        }).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=440)
    public static void prioritiesCanDisableFieldAndAreSaved(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var f=demoField(t,s,Fields.Crop.CARROT);
        int farm=WorkPriorities.Kind.FARM.ordinal(),craft=WorkPriorities.Kind.CRAFT.ordinal();
        s.village.priorities.set(farm,0);s.village.priorities.set(craft,1);
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.CARROT,3));
        var w=worker(t,s,4,5);
        var restored=SettlementData.load(s.data.save(new net.minecraft.nbt.CompoundTag())).get(s.owner);
        check(t,restored.field.equals(f)&&!restored.priorities.ranking().contains(WorkPriorities.Kind.FARM)
            &&restored.priorities.get(WorkPriorities.Kind.CRAFT)==1,"Field or priorities not saved");
        t.startSequence().thenIdle(70).thenExecute(()->{
            check(t,BlockPos.betweenClosedStream(f.low(),f.high()).noneMatch(p->s.data.fieldClaims.containsKey(p.asLong()))&&stockCount(t,s,Items.CARROT)==3&&l.getBlockState(f.low().above()).isAir(),"Disabled farm started");
            s.village.priorities.set(farm,1);
            check(t,s.village.priorities.ranking().get(0)==WorkPriorities.Kind.FARM,"High priority not first");
        }).thenWaitUntil(()->check(t,BlockPos.betweenClosedStream(f.low(),f.high()).anyMatch(p->l.getBlockState(p.above()).is(Blocks.CARROTS)),
            "Enabled field did not get planted: "+w.status())).thenSucceed();
    }
    @GameTest(template="settlement_test",timeoutTicks=420)
    public static void unavailableHighPriorityYieldsToConstruction(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();demoField(t,s,Fields.Crop.POTATO);
        s.village.priorities.set(WorkPriorities.Kind.FARM.ordinal(),1);
        s.village.priorities.set(WorkPriorities.Kind.BUILD.ordinal(),5);
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.OAK_PLANKS));
        var q=t.absolutePos(new BlockPos(5,1,5));
        check(t,activeBlock(l,s,q,0)==null,"Plan construction");
        var w=worker(t,s,5,4);
        t.succeedWhen(()->check(t,l.getBlockState(q).is(Blocks.OAK_PLANKS),"Unavailable farm blocked available work: "+w.status()));
    }
    @GameTest(template="settlement_test",timeoutTicks=440)
    public static void quarryClaimsTwoCellsAndStocksRealDrops(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        var left=new BlockPos(3,1,6);var right=new BlockPos(7,1,6);
        t.setBlock(left,Blocks.STONE);t.setBlock(right,Blocks.STONE);
        var outside=left.offset(-1,0,0);t.setBlock(outside,Blocks.STONE);
        var forbidden=left.offset(1,0,0);t.setBlock(forbidden,Blocks.CHEST);
        check(t,s.data.setMine(s.owner,MineJob.Area.of(t.absolutePos(left),t.absolutePos(right))),"Mine creation");
        Worker.stock(l,s.village).setItem(0,new ItemStack(Items.IRON_PICKAXE));
        Worker.stock(l,s.village).setItem(1,new ItemStack(Items.IRON_PICKAXE));
        var a=worker(t,s,3,4);var b=worker(t,s,7,4);
        t.runAfterDelay(10,()->{
            var x=s.data.mineClaims.get(t.absolutePos(left).asLong());var y=s.data.mineClaims.get(t.absolutePos(right).asLong());
            check(t,x!=null&&y!=null&&!x.equals(y),"Different mining claims: "+a.status()+" / "+b.status());
        });
        t.succeedWhen(()->{
            check(t,stockCount(t,s,Items.COBBLESTONE)==2,"Expected 2 cobblestone in stock: "+a.status()+" / "+b.status());
            check(t,l.getBlockState(t.absolutePos(outside)).is(Blocks.STONE),"Mined outside boundary");
            check(t,l.getBlockState(t.absolutePos(forbidden)).is(Blocks.CHEST),"Mined a chest");
        });
    }

    @GameTest(template="settlement_test",timeoutTicks=400)
    public static void retiredRouteCargoDepositsAfterPhysicalTrip(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();var box=Worker.stock(l,s.village);
        var w=worker(t,s,7,8);var n=new net.minecraft.nbt.CompoundTag();w.addAdditionalSaveData(n);
        var legacyRoute=new net.minecraft.nbt.CompoundTag();
        legacyRoute.putLong("From",s.village.stock.asLong());legacyRoute.putLong("To",s.village.bell.asLong());
        n.put("HaulOrder",legacyRoute);n.put("HaulParcel",new ItemStack(Items.APPLE,6).save(new net.minecraft.nbt.CompoundTag()));
        w.readAdditionalSaveData(n);
        check(t,Blueprints.count(box,Items.APPLE)==0&&w.carried()==6,"Legacy route duplicated/dropped cargo or deposited without walking");
        t.startSequence().thenWaitUntil(()->check(t,Blueprints.count(box,Items.APPLE)==6,"No normal stock delivery: "+w.status()))
            .thenExecute(()->check(t,w.carried()==0,"Migrated parcel was retained after delivery")).thenSucceed();
    }

    @GameTest(template="settlement_test")
    public static void mixedLegacyParcelSurvivesConsecutiveSaves(GameTestHelper t){
        var s=setup(t,0);var w=worker(t,s,5,2);
        var buffer=new HaulJob(w);var n=new net.minecraft.nbt.CompoundTag();
        var list=new net.minecraft.nbt.ListTag();
        list.add(new ItemStack(Items.OAK_PLANKS,32).save(new net.minecraft.nbt.CompoundTag()));
        list.add(new ItemStack(Items.APPLE,8).save(new net.minecraft.nbt.CompoundTag()));
        n.put("HaulMixedParcel",list);buffer.load(n);
        var rewritten=new net.minecraft.nbt.CompoundTag();buffer.save(rewritten);buffer.load(rewritten);
        check(t,buffer.carried()==40&&buffer.cargo().size()==2&&!rewritten.contains("HaulOrder"),"Mixed cargo lost or route kept");
        t.succeed();
    }

    @GameTest(template="settlement_test",timeoutTicks=80)
    public static void economySettingsSurviveReload(GameTestHelper t){
        var s=setup(t,0);var pos=s.village.bell;
        check(t,s.data.setMine(s.owner,MineJob.Area.of(pos,pos.offset(3,3,3))),"Mine setup");
        s.village.routine=true;
        s.village.priorities.load(new int[]{3, 0, 1, 2});
        var v=SettlementData.load(s.data.save(new net.minecraft.nbt.CompoundTag())).get(s.owner);
        check(t,v.mine.equals(s.village.mine)&&v.routine,"Economy config lost");
        check(t,v.priorities.get(WorkPriorities.Kind.BUILD)==0&&v.priorities.get(WorkPriorities.Kind.MINE)==WorkPriorities.NORMAL,"Priority settings lost");
        t.succeed();
    }

    @GameTest(template="settlement_test",timeoutTicks=160)
    public static void routineNightAndFeeding(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        var w=worker(t,s,5,2);w.setNoAi(true);var routine=new Routine(w);
        t.runAfterDelay(12,()->{
            var n=new net.minecraft.nbt.CompoundTag();n.putLong("FedUntil",1);routine.load(n);
            check(t,routine.idle(l,s.village,l.getGameTime(),14000)&&"routine_night".equals(w.status()),"Night should override civilian jobs");
            check(t,w.groundSleeping()&&!w.isSleeping()&&w.getSleepingPos().isEmpty(),"No-bed worker did not lie down on the ground: "+w.position()+" ground="+w.isOnGround()+" bed="+routine.bedTarget()+" pose="+w.getPose());
            check(t,!routine.idle(l,s.village,l.getGameTime(),1000),"A worker with no food should be allowed to work hungry");
            check(t,!w.groundSleeping(),"No-bed worker did not get up at dawn");
            check(t,routine.hungry(l.getGameTime()),"Hunger not reported");
            var c=Worker.stock(l,s.village);c.setItem(2,new ItemStack(Items.BREAD,2));c.setItem(1,new ItemStack(Items.ROTTEN_FLESH));
            var retryRoutine=newRoutineForTest(w,n);
            check(t,retryRoutine.idle(l,s.village,l.getGameTime(),1000)&&"routine_eat".equals(w.status()),"Meal not eaten: "+w.status());
            check(t,Blueprints.count(c,Items.BREAD)==1&&Blueprints.count(c,Items.ROTTEN_FLESH)==1,"Food consumed incorrectly");
            check(t,!retryRoutine.hungry(l.getGameTime()),"Still hungry after a meal");
            t.succeed();
        });
    }
    private static Routine newRoutineForTest(Worker w,net.minecraft.nbt.CompoundTag n){var r=new Routine(w);r.load(n);return r;}
    @GameTest(template="settlement_test",timeoutTicks=250)
    public static void workerFindsBedAndWakes(GameTestHelper t){
        var s=setup(t,0);var l=t.getLevel();
        var w=t.spawn(SettlementMod.WORKER.get(),new BlockPos(4,1,4));var routine=new Routine(w);
        var at=t.absolutePos(new BlockPos(6,1,4));
        var base=Blocks.RED_BED.defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.FACING,net.minecraft.core.Direction.EAST);
        l.setBlock(at,base.setValue(net.minecraft.world.level.block.BedBlock.PART,net.minecraft.world.level.block.state.properties.BedPart.HEAD),18);
        l.setBlock(at.west(),base.setValue(net.minecraft.world.level.block.BedBlock.PART,net.minecraft.world.level.block.state.properties.BedPart.FOOT),18);
        t.startSequence().thenIdle(12).thenWaitUntil(()->{
            routine.idle(l,s.village,l.getGameTime(),14500);
            check(t,w.isSleeping(),"No bed reached: "+w.status()+" "+w.blockPosition()+" / "+at);
        }).thenExecute(()->{
            check(t,l.getBlockState(at).getValue(net.minecraft.world.level.block.BedBlock.OCCUPIED),"Bed not occupied");
            routine.idle(l,s.village,l.getGameTime(),1000);
            check(t,!w.isSleeping()&&!l.getBlockState(at).getValue(net.minecraft.world.level.block.BedBlock.OCCUPIED),"Bed did not clear after waking");
        }).thenSucceed();
    }
}
