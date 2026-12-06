package dev.settlement.workers;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

final class RescueGuard extends Pillager {
    RescueGuard(EntityType<? extends Pillager> type,Level level){super(type,level);}
    @Override public boolean canJoinRaid(){return false;}
    @Override public boolean canJoinPatrol(){return false;}
    @Override protected void registerGoals(){
        goalSelector.addGoal(0,new FloatGoal(this));
        goalSelector.addGoal(1,new RangedCrossbowAttackGoal<>(this,1,10));
        goalSelector.addGoal(8,new LookAtPlayerGoal(this,Player.class,8));
        goalSelector.addGoal(9,new RandomLookAroundGoal(this));
        targetSelector.addGoal(1,new NearestAttackableTargetGoal<>(this,Player.class,6,true,false,
            entity->entity instanceof Player p&&!p.isCreative()&&!p.isSpectator()&&RescueCamps.guardsCanTarget(this,p)));
    }
}
