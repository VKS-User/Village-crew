package dev.settlement.workers;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.VillagerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.*;

/** Vanilla armor shapes on the settlement villager; only received pieces are rendered. */
final class WorkerUniformLayer extends RenderLayer<Villager,VillagerModel<Villager>> {
    private static final EquipmentSlot[] SLOTS={EquipmentSlot.LEGS,EquipmentSlot.FEET,EquipmentSlot.CHEST,EquipmentSlot.HEAD};

    private final HumanoidModel<Villager> inner,outer;
    WorkerUniformLayer(WorkerRenderer parent, EntityRendererProvider.Context c){
        super(parent);
        inner=new HumanoidModel<>(c.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR));
        outer=new HumanoidModel<>(c.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR));
    }
    @Override public void render(PoseStack pose,MultiBufferSource out,int light,Villager entity,
                                 float walk,float stride,float partial,float age,float yaw,float pitch){
        if(!(entity instanceof Worker w)||w.isInvisible())return;
        var source=getParentModel();
        for(var slot:SLOTS){
            var stack=w.getItemBySlot(slot);
            if(!(stack.getItem() instanceof ArmorItem armor)||armor.getSlot()!=slot)continue;
            boolean legs=slot==EquipmentSlot.LEGS;
            var model=legs?inner:outer;model.setAllVisible(false);model.young=w.isBaby();
            model.head.copyFrom(source.getHead());model.body.copyFrom(source.root().getChild("body"));
            model.leftLeg.copyFrom(source.root().getChild("left_leg"));model.rightLeg.copyFrom(source.root().getChild("right_leg"));
            switch(slot){
                case HEAD -> model.head.visible=true;
                case CHEST -> model.body.visible=true;
                case LEGS -> {model.body.visible=true;model.leftLeg.visible=true;model.rightLeg.visible=true;}
                case FEET -> {model.leftLeg.visible=true;model.rightLeg.visible=true;}
                default -> {}
            }
            int layer=legs?2:1;
            var name=armor.getMaterial().getName();
            int split=name.indexOf(':');
            var domain=split<0?"minecraft":name.substring(0,split);var actual=split<0?name:name.substring(split+1);
            if(armor instanceof DyeableLeatherItem dye){
                int c=dye.getColor(stack);draw(pose,out,light,model,domain,actual,layer,false,stack.hasFoil(),
                    (c>>16&255)/255f,(c>>8&255)/255f,(c&255)/255f);
                draw(pose,out,light,model,domain,actual,layer,true,stack.hasFoil(),1,1,1);
            }else draw(pose,out,light,model,domain,actual,layer,false,stack.hasFoil(),1,1,1);
        }
    }
    private static void draw(PoseStack pose,MultiBufferSource out,int light,HumanoidModel<Villager> model,String domain,String name,int layer,
                             boolean overlay,boolean foil,float r,float g,float b){
        var texture=new ResourceLocation(domain,"textures/models/armor/"+name+"_layer_"+layer+(overlay?"_overlay":"")+".png");
        var vertices=ItemRenderer.getArmorFoilBuffer(out,RenderType.armorCutoutNoCull(texture),false,foil);
        model.renderToBuffer(pose,vertices,light,OverlayTexture.NO_OVERLAY,r,g,b,1);
    }
}
