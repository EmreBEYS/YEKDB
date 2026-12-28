package com.yekdb.benchmark;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ReleaseGateTest {
    @Test void latencyBoundary() {
        ReleaseGate.compare(125, 100);
        for (double value : new double[]{125.01, 0, -1, Double.NaN, Double.POSITIVE_INFINITY})
            assertThrows(AssertionError.class, () -> ReleaseGate.compare(value, 100));
    }

    @Test void actualDiskAndProcess(@TempDir Path root) throws Exception {
        ReleaseGate.buffer(root);
        ReleaseGate.crash(root);
    }
}
