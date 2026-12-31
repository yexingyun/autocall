package com.autocall.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AutomaticCallGateTest {
    @Test public void suppressesRepeatedNumberButAllowsAnotherAndExpires() {
        AutomaticCallGate gate = new AutomaticCallGate();
        assertTrue(gate.canCall("13800138000", 100));
        gate.recordCall("13800138000", 100);
        assertFalse(gate.canCall("13800138000", 101));
        assertTrue(gate.canCall("13900139000", 101));
        assertTrue(gate.canCall("13800138000", 60100));
    }

    @Test public void checkingWithoutRecordingDoesNotSuppressRetry() {
        AutomaticCallGate gate = new AutomaticCallGate();
        assertTrue(gate.canCall("13800138000", 100));
        assertTrue(gate.canCall("13800138000", 101));
    }
}
