package io.github.omaralkhamis.appvolume;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PolicyTest {
    private static Policy.Rule remember(int last) {
        return new Policy.Rule(Policy.Mode.REMEMBER, 50, last);
    }

    private static Policy.Rule fixed(int level) {
        return new Policy.Rule(Policy.Mode.FIXED, level, -1);
    }

    private static final Policy.Rule OFF = new Policy.Rule(Policy.Mode.OFF, 50, -1);

    @Test
    public void fixedAppGetsItsLevel() {
        Policy.Decision d = Policy.onSwitch(OFF, fixed(60), 30);
        assertEquals(60, d.setLevel);
        assertEquals(-1, d.rememberForPrevious);
    }

    @Test
    public void leavingARememberAppStoresTheVolumeItWasLeftAt() {
        Policy.Decision d = Policy.onSwitch(remember(20), fixed(30), 45);
        assertEquals(45, d.rememberForPrevious);
        assertEquals(30, d.setLevel);
    }

    @Test
    public void rememberAppGoesBackToItsLastLevel() {
        Policy.Decision d = Policy.onSwitch(OFF, remember(35), 60);
        assertEquals(35, d.setLevel);
    }

    @Test
    public void rememberAppSeenForTheFirstTimeLeavesTheVolume() {
        Policy.Decision d = Policy.onSwitch(OFF, remember(-1), 60);
        assertEquals(-1, d.setLevel);
    }

    @Test
    public void offAppLeavesTheVolume() {
        Policy.Decision d = Policy.onSwitch(fixed(60), OFF, 60);
        assertEquals(-1, d.setLevel);
        assertEquals(-1, d.rememberForPrevious);
    }

    @Test
    public void noChangeWhenAlreadyAtTheLevel() {
        assertEquals(-1, Policy.onSwitch(null, fixed(40), 40).setLevel);
    }

    @Test
    public void firstSwitchHasNothingToRemember() {
        assertEquals(-1, Policy.onSwitch(null, fixed(40), 10).rememberForPrevious);
    }

    @Test
    public void levelsAreClamped() {
        assertEquals(100, Policy.onSwitch(null, fixed(150), 10).setLevel);
        assertEquals(0, Policy.onSwitch(remember(1), fixed(-5), -3).rememberForPrevious);
    }

    @Test
    public void appsYouSetComeFirstThenMediaThenTheRest() {
        assertEquals(0, Policy.group(true, true));
        assertEquals(0, Policy.group(true, false));
        assertEquals(1, Policy.group(false, true));
        assertEquals(2, Policy.group(false, false));
    }

    @Test
    public void firstPressGoesAloneThenBatchesNeverPastTheTarget() {
        assertEquals(1, Policy.nextBatch(true, 38, 60));
        assertEquals(4, Policy.nextBatch(false, 39, 60));
        assertEquals(2, Policy.nextBatch(false, 58, 60));
        assertEquals(3, Policy.nextBatch(false, 38, 35));
        assertEquals(0, Policy.nextBatch(false, 60, 60));
    }

    private static Policy.Step batch(boolean up, int start, int now, int sent, int target, long waited) {
        return Policy.afterBatch(up, start, now, sent, target, waited, 2700);
    }

    @Test
    public void fullyConfirmedBatchLeadsToTheNext() {
        assertEquals(Policy.Step.PRESS, batch(true, 39, 43, 4, 60, 1200));
        assertEquals(Policy.Step.PRESS, batch(false, 60, 56, 4, 35, 1200));
        assertEquals(Policy.Step.PRESS, batch(true, 38, 39, 1, 60, 500));
    }

    @Test
    public void partlyConfirmedBatchWaitsThenStops() {
        assertEquals(Policy.Step.WAIT, batch(true, 39, 41, 4, 60, 600));
        assertEquals(Policy.Step.STOP, batch(true, 39, 41, 4, 60, 2700));
        // A stale level never moves: the first press is never confirmed, nothing more is sent.
        assertEquals(Policy.Step.WAIT, batch(false, 100, 100, 1, 60, 1000));
        assertEquals(Policy.Step.STOP, batch(false, 100, 100, 1, 60, 2700));
    }

    @Test
    public void movingTheOtherWayOrFurtherThanPressedStops() {
        assertEquals(Policy.Step.STOP, batch(true, 39, 37, 4, 60, 300));
        assertEquals(Policy.Step.STOP, batch(false, 60, 61, 4, 35, 300));
        assertEquals(Policy.Step.STOP, batch(true, 39, 45, 4, 60, 900));
    }

    @Test
    public void reachingTheTargetStops() {
        assertEquals(Policy.Step.STOP, batch(true, 56, 60, 4, 60, 1200));
        assertEquals(Policy.Step.STOP, batch(false, 37, 35, 2, 35, 800));
    }
    @Test
    public void percentAndStepsConvertBothWays() {
        assertEquals(60, Policy.toStep(60, 100));
        assertEquals(9, Policy.toStep(60, 15));
        assertEquals(60, Policy.toPercent(9, 15));
        assertEquals(0, Policy.toStep(50, 0));
        assertEquals(100, Policy.toPercent(15, 15));
    }
}
