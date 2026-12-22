package xyz.doikki.videoplayer.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PlaybackBufferBudgetTest {
    private static final long MB = 1024L * 1024L;

    @Test
    public void respectsHeapMemoryClassLowRamAndOverflowBounds() {
        assertEquals(32L * MB, PlaybackBufferBudget.calculate(512 * MB, 128, false));
        assertEquals(32L * MB, PlaybackBufferBudget.calculate(512 * MB, 512, true));
        assertEquals(128L * MB, PlaybackBufferBudget.calculate(512 * MB, 512, false));
        assertEquals(16L * MB, PlaybackBufferBudget.calculate(64 * MB, 256, false));
        assertEquals(48L * MB, PlaybackBufferBudget.calculate(256 * MB, 192, false));
        assertEquals(128L * MB, PlaybackBufferBudget.calculate(32768 * MB, 32768, false));
        for (int heap : new int[] {32, 64, 128, 256, 512, 1024}) {
            for (int normal : new int[] {32, 64, 128, 256, 512}) {
                int budget = PlaybackBufferBudget.calculate(heap * MB, normal, false);
                assertTrue("Unsafe budget: " + heap + "/" + normal,
                        budget > 0 && budget <= Math.min(heap, normal) * MB / 4 && budget <= 128 * MB);
            }
        }
    }
}