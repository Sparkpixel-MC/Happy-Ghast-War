package top.sparkpixel.hgw.game.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Staged border shrink plan (rule 4.2: initial radius 200 → target 50, 6 stages, total 12 minutes; rule 4.3: advance broadcast).
 * <p>
 * Each stage first waits {@code waitSeconds} (during which the HUD shows the "time until next border rise" countdown),
 * then shrinks linearly to that stage's target radius over {@code shrinkSeconds}. Pure logic, no Bukkit dependency.
 * <p>
 * Driver: the main thread calls {@link #tickSecond()} once per second.
 */
public final class ShrinkPlan {

    public enum Event {
        /** No event to broadcast this second */
        NONE,
        /** Shrinking starts this second */
        SHRINK_START,
        /** Shrinking completes this second */
        SHRINK_END,
        /** The last stage completed (which also means shrinking completed) */
        PLAN_DONE
    }

    /** Stage definition (immutable) */
    public record Stage(int index, long waitSeconds, long shrinkSeconds, double fromRadius, double toRadius) {
        public long totalSeconds() {
            return waitSeconds + shrinkSeconds;
        }
    }

    /** Fraction of a single stage's duration spent waiting; the rest is shrink time */
    public static final double DEFAULT_WAIT_FRACTION = 0.5;

    private final List<Stage> stages;
    private final long totalSeconds;
    private long elapsedSeconds;
    private boolean doneFired;

    private ShrinkPlan(List<Stage> stages) {
        this.stages = List.copyOf(stages);
        this.totalSeconds = stages.stream().mapToLong(Stage::totalSeconds).sum();
    }

    /**
     * Build a plan.
     *
     * @param initialRadius initial radius
     * @param targetRadius  target radius (must be less than the initial radius)
     * @param stageCount    number of stages (at least 1)
     * @param totalSeconds  total duration (at least {@code stageCount * 2} seconds, guaranteeing at least 1 second of wait + 1 second of shrink per stage)
     * @param waitFraction  wait fraction per stage (0,1)
     */
    public static ShrinkPlan of(double initialRadius, double targetRadius, int stageCount, long totalSeconds, double waitFraction) {
        int stages = Math.max(1, stageCount);
        long total = Math.max(stages * 2L, totalSeconds);
        double fraction = Math.min(0.99, Math.max(0.01, waitFraction));
        double initial = Math.max(0, initialRadius);
        double target = Math.max(0, Math.min(initial, targetRadius));
        List<Stage> list = new ArrayList<>(stages);
        long base = total / stages;
        long remainder = total % stages;
        for (int i = 0; i < stages; i++) {
            long length = base + (i < remainder ? 1 : 0);
            long wait = Math.max(1, Math.round(length * fraction));
            long shrink = Math.max(1, length - wait);
            if (wait + shrink > length) {
                wait = length - 1;
            }
            double from = initial - (initial - target) * i / stages;
            double to = initial - (initial - target) * (i + 1) / stages;
            list.add(new Stage(i, wait, shrink, from, to));
        }
        return new ShrinkPlan(list);
    }

    public static ShrinkPlan of(double initialRadius, double targetRadius, int stageCount, long totalSeconds) {
        return of(initialRadius, targetRadius, stageCount, totalSeconds, DEFAULT_WAIT_FRACTION);
    }

    public List<Stage> stages() {
        return stages;
    }

    public long totalSeconds() {
        return totalSeconds;
    }

    public long elapsedSeconds() {
        return elapsedSeconds;
    }

    public boolean isDone() {
        return elapsedSeconds >= totalSeconds;
    }

    /** Index of the current stage; 0 before starting, the last stage once finished */
    public int stageIndex() {
        if (isDone()) {
            return stages.size() - 1;
        }
        long acc = 0;
        for (int i = 0; i < stages.size(); i++) {
            acc += stages.get(i).totalSeconds();
            if (elapsedSeconds < acc) {
                return i;
            }
        }
        return stages.size() - 1;
    }

    /** Whether currently in the shrink segment */
    public boolean isShrinking() {
        return localShrinkSecond() > 0;
    }

    /** Seconds until the next shrink starts; returns -1 while shrinking or after finishing */
    public long nextShrinkInSeconds() {
        if (isDone() || isShrinking()) {
            return -1;
        }
        Stage stage = stages.get(stageIndex());
        long local = localSecond();
        return stage.waitSeconds() - local;
    }

    /** Seconds until the whole plan ends */
    public long remainingSeconds() {
        return Math.max(0, totalSeconds - elapsedSeconds);
    }

    /** Out-of-border damage multiplier: increases with each stage (rule 4.2 "gradually increases") */
    public double damageMultiplier(double stepPerStage) {
        return 1.0 + stageIndex() * Math.max(0, stepPerStage);
    }

    /**
     * Advance one second and return the event that occurred during "the second that just passed".
     * Each stage: reports {@link #SHRINK_START} once after the wait segment ends, and {@link #SHRINK_END} on the stage's last second;
     * the last second of the whole plan reports {@link #PLAN_DONE} instead of that stage's {@link #SHRINK_END}.
     */
    public ShrinkPlan.Event tickSecond() {
        if (isDone()) {
            doneFired = true;
            return Event.NONE;
        }
        elapsedSeconds++;
        if (isDone()) {
            doneFired = true;
            return Event.PLAN_DONE;
        }
        // Events are computed for the stage containing "the second that just passed"; stageIndex() describes the stage of the next second,
        // so the two differ at stage boundaries, and mixing them directly would make SHRINK_END never fire.
        long acc = 0;
        for (Stage stage : stages) {
            long end = acc + stage.totalSeconds();
            if (elapsedSeconds <= end) {
                long local = elapsedSeconds - acc; // 1 .. stage length
                if (local == stage.waitSeconds() + 1) {
                    return Event.SHRINK_START;
                }
                if (local == stage.totalSeconds()) {
                    return Event.SHRINK_END;
                }
                return Event.NONE;
            }
            acc = end;
        }
        return Event.NONE;
    }

    /** Radius at the current moment (advancing per second, linear interpolation) */
    public double currentRadius() {
        if (isDone()) {
            return stages.get(stages.size() - 1).toRadius();
        }
        Stage stage = stages.get(stageIndex());
        long shrinkSecond = localShrinkSecond();
        if (shrinkSecond <= 0) {
            return stage.fromRadius();
        }
        double progress = Math.min(1.0, (double) shrinkSecond / stage.shrinkSeconds());
        return stage.fromRadius() + (stage.toRadius() - stage.fromRadius()) * progress;
    }

    /** Seconds elapsed within the current stage (starting from 1) */
    private long localSecond() {
        long before = 0;
        int idx = stageIndex();
        for (int i = 0; i < idx; i++) {
            before += stages.get(i).totalSeconds();
        }
        return elapsedSeconds - before;
    }

    /** Which second of the shrink segment we are in during the current stage; 0 during the wait segment */
    private long localShrinkSecond() {
        long local = localSecond();
        Stage stage = stages.get(stageIndex());
        return local <= stage.waitSeconds() ? 0 : local - stage.waitSeconds();
    }

    /** Diagnostics only: whether PLAN_DONE has already been reported via tickSecond */
    public boolean isDoneFired() {
        return doneFired;
    }
}
