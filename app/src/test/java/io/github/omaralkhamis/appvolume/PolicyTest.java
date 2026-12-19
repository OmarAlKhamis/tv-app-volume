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

    private static int p(boolean up, int origin, int now, int target, int sent, long since) {
        return Policy.presses(up, origin, now, target, sent, since, 1500, 0);
    }

    @Test
    public void firstPressGoesAloneUntilConfirmed() {
        assertEquals(1, p(true, 38, 38, 60, 0, 0));
        assertEquals(0, p(true, 38, 38, 60, 1, 300));
        // A stale level never moves: the one press is never confirmed and nothing more is sent.
        assertEquals(Policy.STOP, p(false, 100, 100, 60, 1, 1500));
    }

    @Test
    public void thenSendsEverythingLeftAtOnce() {
        assertEquals(21, p(true, 38, 39, 60, 1, 0));   // first confirmed: the other 21 at once
        assertEquals(0, p(true, 38, 39, 60, 22, 200)); // all sent: wait
        assertEquals(24, p(false, 60, 59, 35, 1, 0));  // down the same
    }

    @Test
    public void neverMoreInAllThanTheDistance() {
        assertEquals(2, p(true, 38, 57, 60, 20, 0));  // 22 to go in all: only 2 left
        assertEquals(0, p(true, 38, 58, 60, 22, 0));
        assertEquals(1, p(true, 59, 59, 60, 0, 0));
    }

    @Test
    public void unconfirmedTooLongStops() {
        assertEquals(0, p(true, 38, 59, 60, 22, 1400));
        assertEquals(Policy.STOP, p(true, 38, 59, 60, 22, 1500));
        // A queue of 21 gets longer: 1500 + 20 x 250.
        assertEquals(0, Policy.presses(true, 38, 39, 60, 22, 6250, 1500, 250));
        assertEquals(Policy.STOP, Policy.presses(true, 38, 39, 60, 22, 6500, 1500, 250));
    }

    @Test
    public void otherWayFurtherThanPressedOrTargetReachedStops() {
        assertEquals(Policy.STOP, p(true, 38, 37, 60, 5, 0));
        assertEquals(Policy.STOP, p(false, 60, 61, 35, 5, 0));
        assertEquals(Policy.STOP, p(true, 38, 45, 60, 5, 0));
        assertEquals(Policy.STOP, p(true, 38, 60, 60, 22, 0));
        assertEquals(Policy.STOP, p(false, 60, 35, 35, 25, 0));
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
