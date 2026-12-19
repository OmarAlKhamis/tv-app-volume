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
    public void neverMorePressesThanTheDistance() {
        assertEquals(23, Policy.maxPresses(37, 60));
        assertEquals(30, Policy.maxPresses(60, 30));
        assertEquals(0, Policy.maxPresses(40, 40));
    }

    private static Policy.Step after(boolean up, int before, int now, int target, int presses, long waited) {
        return Policy.afterPress(up, before, now, target, presses, 30, waited, 1500);
    }

    @Test
    public void confirmedPressLeadsToTheNext() {
        assertEquals(Policy.Step.PRESS, after(true, 37, 38, 60, 1, 400));
        assertEquals(Policy.Step.PRESS, after(false, 60, 59, 30, 1, 400));
    }

    @Test
    public void unconfirmedPressWaitsThenStops() {
        assertEquals(Policy.Step.WAIT, after(true, 37, 37, 60, 1, 400));
        // A stale level (the TV out of step with the speaker) never moves: stop, do not keep pressing.
        assertEquals(Policy.Step.STOP, after(true, 37, 37, 60, 1, 1500));
    }

    @Test
    public void movingTheOtherWayStops() {
        assertEquals(Policy.Step.STOP, after(true, 37, 35, 60, 1, 300));
        assertEquals(Policy.Step.STOP, after(false, 60, 62, 30, 1, 300));
    }

    @Test
    public void reachingOrPassingTheTargetStops() {
        assertEquals(Policy.Step.STOP, after(true, 59, 60, 60, 23, 300));
        assertEquals(Policy.Step.STOP, after(true, 58, 61, 60, 5, 300));
        assertEquals(Policy.Step.STOP, after(false, 32, 29, 30, 5, 300));
    }

    @Test
    public void pressBudgetStops() {
        assertEquals(Policy.Step.STOP, Policy.afterPress(true, 40, 41, 60, 3, 3, 300, 1500));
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
