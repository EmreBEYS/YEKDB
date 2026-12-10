package com.yekdb.concurrency;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LockModeIntentionCompatibilityTest {

    @Test
    void shouldApplyMultigranularityCompatibilityMatrixSymmetrically() {
        boolean[][] expected = {
                {true, true, true, true, false},
                {true, true, false, false, false},
                {true, false, true, false, false},
                {true, false, false, false, false},
                {false, false, false, false, false}
        };
        LockMode[] modes = LockMode.values();

        for (int left = 0; left < modes.length; left++) {
            for (int right = 0; right < modes.length; right++) {
                assertEquals(
                        expected[left][right],
                        modes[left].isCompatibleWith(modes[right]),
                        modes[left] + " vs " + modes[right]
                );
                assertEquals(
                        modes[left].isCompatibleWith(modes[right]),
                        modes[right].isCompatibleWith(modes[left])
                );
            }
        }
    }
}
