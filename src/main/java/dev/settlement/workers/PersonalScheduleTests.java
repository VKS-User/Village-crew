package dev.settlement.workers;

import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import static dev.settlement.workers.WorkerTests.check;

@GameTestHolder(SettlementMod.ID)
@PrefixGameTestTemplate(false)
public final class PersonalScheduleTests {
    @GameTest(template="settlement_test")
    public static void personalTimetablePersistsAndMigratesFromVillageHours(GameTestHelper t){
        UUID a=UUID.randomUUID(),b=UUID.randomUUID(),legacy=UUID.randomUUID();
        var global=new Routine.Schedule();
        var schedules=new PerResidentSchedule();
        check(t,schedules.snapshot(a,global).length==24&&schedules.mode(a,global,13000)==Routine.SLEEP,"Legacy resident did not inherit village timetable");
        check(t,schedules.paint(a,global,16,14,Routine.SPECIALTY),"Rejected reversed paint gesture");
        check(t,schedules.snapshot(a,global)[17]==Routine.SLEEP&&schedules.snapshot(a,global)[14]==Routine.SPECIALTY,"Paint did not match inclusive range");
        check(t,!schedules.paint(a,global,0,24,Routine.WORK)&&!schedules.paint(a,global,0,23,9),"Invalid paint rejected partially");
        check(t,schedules.copy(a,b,global),"Could not copy effective working day");
        global.set(13,Routine.FREE);
        schedules.paint(a,global,15,15,Routine.ANY);
        check(t,schedules.paint(a,global,16,16,-1),"Could not revert an override");
        var restored=new PerResidentSchedule();
        restored.load(schedules.save());
        check(t,restored.mode(a,global,13000)==Routine.FREE&&restored.mode(b,global,13000)==Routine.SLEEP,"Copy mutated the source or lost inherited hours");
        check(t,restored.mode(a,global,39000)==Routine.ANY&&restored.mode(b,global,15000)==Routine.SPECIALTY
            &&restored.mode(a,global,-8000)==Routine.SLEEP,"Personal schedule did not persist or wrap into day");
        check(t,restored.mode(legacy,global,13000)==Routine.FREE,"Saving overrides changed an unrelated resident");
        t.succeed();
    }
}
