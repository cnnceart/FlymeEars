package io.github.cnnceart.flymeears.ipc;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class BrokerClientHelpersTest {
    @Test
    public void cursorSpansMultipleBatchesAndSnapsBackAfterGap() {
        BrokerEventCursor cursor = new BrokerEventCursor();
        cursor.reset(3);
        assertEquals(3, cursor.position());
        assertTrue(cursor.advance(8, false));
        assertEquals(8, cursor.position());
        assertFalse(cursor.advance(8, false));
        assertFalse(cursor.advance(7, false));
        assertEquals(8, cursor.position());
        assertFalse(cursor.advance(2, true));
        assertEquals(2, cursor.position());
        assertTrue(cursor.advance(5, true));
        assertEquals(5, cursor.position());
    }

    @Test
    public void burstNotificationsShareOneExecutorTaskAndKeepFollowUpWork() {
        Queue<Runnable> queue = new ArrayDeque<>();
        Executor directQueue = queue::add;
        AtomicInteger runs = new AtomicInteger();
        CoalescingDrain[] holder = new CoalescingDrain[1];
        holder[0] = new CoalescingDrain(directQueue, () -> {
            if (runs.incrementAndGet() == 1) {
                holder[0].request();
                holder[0].request();
                holder[0].request();
            }
        });

        for (int index = 0; index < 20; index++) holder[0].request();
        assertEquals(1, queue.size());
        queue.remove().run();
        assertEquals(2, runs.get());
        assertTrue(queue.isEmpty());

        holder[0].request();
        holder[0].request();
        assertEquals(1, queue.size());
        queue.remove().run();
        assertEquals(3, runs.get());
        assertTrue(queue.isEmpty());
    }
}
