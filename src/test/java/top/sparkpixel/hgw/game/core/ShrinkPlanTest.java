package top.sparkpixel.hgw.game.core;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Shrink plan (V1 pure-logic test). Default values from rule §4.2: initial radius 200, target radius 50, 6 stages in total, 12 minutes overall.
 */
class ShrinkPlanTest {

    private static ShrinkPlan defaultPlan() {
        return ShrinkPlan.of(200, 50, 6, 720);
    }

    @Test
    void defaultPlanMatchesTheRuleNumbers() {
        ShrinkPlan plan = defaultPlan();
        assertEquals(6, plan.stages().size(), "6 阶段");
        assertEquals(720, plan.totalSeconds(), "12 分钟");
        assertEquals(200, plan.stages().getFirst().fromRadius(), 1e-9);
        assertEquals(50, plan.stages().getLast().toRadius(), 1e-9);
        assertEquals(120, plan.stages().getFirst().totalSeconds(), "每阶段 120 秒");
        assertEquals(60, plan.stages().getFirst().waitSeconds(), "等待与收缩各占一半");
        assertEquals(60, plan.stages().getFirst().shrinkSeconds());
    }

    @Test
    void radiiStepDownEvenlyAndNeverIncrease() {
        ShrinkPlan plan = defaultPlan();
        double previous = Double.MAX_VALUE;
        for (ShrinkPlan.Stage stage : plan.stages()) {
            assertEquals(previous == Double.MAX_VALUE ? 200 : previous, stage.fromRadius(), 1e-9, "stages are contiguous");
            assertTrue(stage.toRadius() < stage.fromRadius(), "each stage shrinks");
            previous = stage.toRadius();
        }
        assertEquals(25, 200 - 175, 1e-9, "每阶段收缩 25 格");
    }

    @Test
    void eachStageReportsExactlyOneStartAndOneEnd() {
        ShrinkPlan plan = defaultPlan();
        int starts = 0;
        int ends = 0;
        int done = 0;
        for (long second = 1; second <= plan.totalSeconds(); second++) {
            ShrinkPlan.Event event = plan.tickSecond();
            switch (event) {
                case SHRINK_START -> starts++;
                case SHRINK_END -> ends++;
                case PLAN_DONE -> done++;
                case NONE -> { }
            }
        }
        assertEquals(6, starts);
        // The first five stages each report SHRINK_END once; the last second of the final stage is replaced by PLAN_DONE
        assertEquals(5, ends);
        assertEquals(1, done);
        assertTrue(plan.isDone());

        // Advancing after completion reports no further events
        for (int i = 0; i < 100; i++) {
            assertEquals(ShrinkPlan.Event.NONE, plan.tickSecond());
        }
        assertTrue(plan.isDoneFired());
    }

    @Test
    void startAndEndFallOnTheRightSeconds() {
        ShrinkPlan plan = defaultPlan();
        ShrinkPlan.Event event = ShrinkPlan.Event.NONE;
        long atStart = -1;
        long atEnd = -1;
        for (long second = 1; second <= 120; second++) {
            event = plan.tickSecond();
            if (event == ShrinkPlan.Event.SHRINK_START) {
                atStart = second;
            }
            if (event == ShrinkPlan.Event.SHRINK_END) {
                atEnd = second;
            }
        }
        assertEquals(61, atStart, "第 60 秒等待结束后开始收缩");
        assertEquals(120, atEnd);
        assertEquals(ShrinkPlan.Event.SHRINK_END, event);
    }

    @Test
    void countdownMatchesTheHudExample() {
        ShrinkPlan plan = defaultPlan();
        assertEquals(60, plan.nextShrinkInSeconds(), "开局时距第一次收缩 60 秒");
        for (int i = 0; i < 39; i++) {
            plan.tickSecond();
        }
        assertEquals(21, plan.nextShrinkInSeconds(), "第 39 秒时距下一次边界上升 21 秒（HUD: 0:21）");
        assertFalse(plan.isShrinking());

        plan.tickSecond(); // Keep advancing to the shrink segment before the 61st second
        for (int i = 0; i < 21; i++) {
            plan.tickSecond();
        }
        assertTrue(plan.isShrinking(), "第 60 秒之后进入收缩段");
        assertEquals(-1, plan.nextShrinkInSeconds(), "收缩期间没有“下一次”倒计时");

        // Advance to second 120 (end of the first stage): the second stage's waiting segment restarts a 60-second countdown
        for (int i = 0; i < 59; i++) {
            plan.tickSecond();
        }
        assertEquals(120, plan.elapsedSeconds());
        assertEquals(60, plan.nextShrinkInSeconds(), "第二阶段的等待段重新开始倒计时");
        assertEquals(1, plan.stageIndex());
    }

    @Test
    void currentRadiusIsLinearAndReachesTheTarget() {
        ShrinkPlan plan = defaultPlan();
        double previous = Double.MAX_VALUE;
        for (long second = 0; second < plan.totalSeconds(); second++) {
            double radius = plan.currentRadius();
            assertTrue(radius <= previous + 1e-9, "半径单调不增");
            previous = radius;
            plan.tickSecond();
        }
        assertEquals(50, plan.currentRadius(), 1e-9, "结束时到达目标半径");

        ShrinkPlan fresh = defaultPlan();
        for (int i = 0; i < 90; i++) {
            fresh.tickSecond();
        }
        assertEquals(187.5, fresh.currentRadius(), 1e-9, "第 90 秒 = 第一阶段收缩到一半");
    }

    @Test
    void damageEscalatesStageByStage() {
        ShrinkPlan plan = defaultPlan();
        double first = plan.damageMultiplier(0.5);
        assertEquals(1.0, first, 1e-9);
        for (int stage = 1; stage < 6; stage++) {
            for (long s = 0; s < plan.stages().get(stage - 1).totalSeconds(); s++) {
                plan.tickSecond();
            }
            assertEquals(1.0 + 0.5 * stage, plan.damageMultiplier(0.5), 1e-9, "规则 4.2：圈外伤害逐步提高");
        }
    }

    @Test
    void unevenTotalsAreSpreadWithoutLosingSeconds() {
        ShrinkPlan plan = ShrinkPlan.of(200, 50, 3, 100);
        assertEquals(100, plan.totalSeconds());
        assertEquals(34, plan.stages().get(0).totalSeconds());
        assertEquals(33, plan.stages().get(1).totalSeconds());
        assertEquals(33, plan.stages().get(2).totalSeconds());
        EnumSet<ShrinkPlan.Event> seen = EnumSet.noneOf(ShrinkPlan.Event.class);
        for (long s = 1; s <= 100; s++) {
            seen.add(plan.tickSecond());
        }
        assertTrue(seen.contains(ShrinkPlan.Event.SHRINK_START));
        assertTrue(seen.contains(ShrinkPlan.Event.PLAN_DONE));
    }

    @Test
    void invalidInputIsClampedInsteadOfThrowing() {
        ShrinkPlan tiny = ShrinkPlan.of(100, 10, 6, 1);
        assertEquals(12, tiny.totalSeconds(), "每个阶段至少 1 秒等待 + 1 秒收缩");
        for (ShrinkPlan.Stage stage : tiny.stages()) {
            assertTrue(stage.waitSeconds() >= 1);
            assertTrue(stage.shrinkSeconds() >= 1);
        }

        ShrinkPlan backwards = ShrinkPlan.of(50, 200, 2, 60);
        assertEquals(50, backwards.stages().getFirst().toRadius(), 1e-9, "目标半径不得大于初始半径");

        ShrinkPlan one = ShrinkPlan.of(200, 50, 0, 60);
        assertEquals(1, one.stages().size(), "至少一个阶段");

        ShrinkPlan extreme = ShrinkPlan.of(200, 50, 2, 60, 5);
        for (ShrinkPlan.Stage stage : extreme.stages()) {
            assertTrue(stage.shrinkSeconds() >= 1, "等待占比被限制在 (0,1) 内");
        }
        assertEquals(60, extreme.totalSeconds());
    }
}
