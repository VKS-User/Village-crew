package dev.settlement.workers;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Matrix4f;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;

final class WorkerRenderer extends VillagerRenderer {
    private static final ResourceLocation PIXEL=new ResourceLocation(SettlementMod.ID,"textures/white_pixel.png");
    WorkerRenderer(EntityRendererProvider.Context c){super(c);addLayer(new WorkerUniformLayer(this,c));}
    @Override public void render(Villager entity,float yaw,float partial,PoseStack pose,MultiBufferSource out,int light){
        super.render(entity,yaw,partial,pose,out,light);
        if(!(entity instanceof Worker w)||!w.isAlive()||w.isInvisible()||SliceState.hides(w.blockPosition()))return;
        boolean war=w.combatVisible(), talking=!w.speech().isEmpty();
        if(!war&&!talking)return;
        var mc=Minecraft.getInstance();var from=mc.gameRenderer.getMainCamera().getPosition();
        var at=w.getPosition(partial).add(0,w.getBbHeight()+.44,0);
        double d=from.distanceTo(at);
        if(d>(SliceState.camera?48:27))return;
        var hit=w.level.clip(new ClipContext(from,at,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,w));
        if(hit.getType()!=HitResult.Type.MISS)return;
        pose.pushPose();pose.translate(0,w.getBbHeight()+.44,0);
        pose.mulPose(entityRenderDispatcher.cameraOrientation());
        float s=SliceState.camera?(float)Math.max(.029,Math.min(.064,d*.0016)):.025f;
        pose.scale(-s,-s,s);
        if(war){
            var vertices=out.getBuffer(RenderType.text(PIXEL));
            var m=pose.last().pose();float health=Mth.clamp(w.getHealth()/Math.max(1,w.getMaxHealth()),0,1);
            rect(vertices,m,-16,-1,16,5,0,19,24,27,224);
            rect(vertices,m,-15,0,-15+30*health,4,.02f,218,54,67,255);
        }
        if(talking){
            var font=getFont();var line=Component.translatable("settlementworkers.speech."+w.speech());
            var ordered=line.getVisualOrderText();float x=-font.width(ordered)*.5f;
            font.drawInBatch(ordered,x,war?-13:0,0xffeee5d4,false,pose.last().pose(),out,false,0xe226302b,0xf000f0);
        }
        pose.popPose();
    }
    private static void rect(VertexConsumer out,Matrix4f pose,float x0,float y0,float x1,float y1,float z,int r,int g,int b,int a){
        out.vertex(pose,x0,y1,z).color(r,g,b,a).uv(0,1).uv2(0xf000f0).endVertex();
        out.vertex(pose,x1,y1,z).color(r,g,b,a).uv(1,1).uv2(0xf000f0).endVertex();
        out.vertex(pose,x1,y0,z).color(r,g,b,a).uv(1,0).uv2(0xf000f0).endVertex();
        out.vertex(pose,x0,y0,z).color(r,g,b,a).uv(0,0).uv2(0xf000f0).endVertex();
    }
}
