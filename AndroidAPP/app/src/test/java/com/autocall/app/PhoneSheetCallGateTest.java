package com.autocall.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class PhoneSheetCallGateTest {
    @Test
    public void suppressesSameSheetAfterServiceRecreationUntilDismissed() {
        PhoneSheetCallGate gate = new PhoneSheetCallGate("13800138000");

        assertFalse(gate.shouldHandle("13800138000"));
        gate.clear();
        assertTrue(gate.shouldHandle("13800138000"));
    }

    @Test
    public void allowsAnotherNumberAndRemembersDirectCallForItsSheet() {
        PhoneSheetCallGate gate = new PhoneSheetCallGate(null);

        assertTrue(gate.shouldHandle("13800138000"));
        assertFalse(gate.shouldHandle("13800138000"));
        assertTrue(gate.shouldHandle("13912345678"));
        assertTrue(gate.shouldHandle("13700000000"));
        assertFalse(gate.shouldHandle("13700000000"));
        assertEquals("13700000000", gate.handledPhone());
        gate.clear();
        assertNull(gate.handledPhone());
    }
}
