/*
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER.
 *
 * Copyright (c) 2026 Payara Foundation and/or its affiliates. All rights reserved.
 *
 * The contents of this file are subject to the terms of either the GNU
 * General Public License Version 2 only ("GPL") or the Common Development
 * and Distribution License("CDDL") (collectively, the "License").  You
 * may not use this file except in compliance with the License.  You can
 * obtain a copy of the License at
 * https://github.com/payara/Payara/blob/main/LICENSE.txt
 * See the License for the specific
 * language governing permissions and limitations under the License.
 *
 * When distributing the software, include this License Header Notice in each
 * file and include the License file at legal/OPEN-SOURCE-LICENSE.txt.
 *
 * GPL Classpath Exception:
 * The Payara Foundation designates this particular file as subject to the "Classpath"
 * exception as provided by the Payara Foundation in the GPL Version 2 section of the License
 * file that accompanied this code.
 *
 * Modifications:
 * If applicable, add the following below the License Header, with the fields
 * enclosed by brackets [] replaced by your own identifying information:
 * "Portions Copyright [year] [name of copyright owner]"
 *
 * Contributor(s):
 * If you wish your version of this file to be governed by only the CDDL or
 * only the GPL Version 2, indicate your decision by adding "[Contributor]
 * elects to include this software in this distribution under the [CDDL or GPL
 * Version 2] license."  If you don't indicate a single choice of license, a
 * recipient has the option to distribute your version of this file under
 * either the CDDL, the GPL Version 2 or to extend the choice of license to
 * its licensees as provided above.  However, if you add GPL Version 2 code
 * and therefore, elected the GPL Version 2 license, then the option applies
 * only if the new code is made subject to such option by the copyright
 * holder.
 */

package org.glassfish.flashlight.dispatch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import org.glassfish.flashlight.dispatch.AbstractProbeDispatchTest.L;
import org.glassfish.flashlight.dispatch.AbstractProbeDispatchTest.Sink_Dispatch;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Walks the listener chain from several threads while other threads add and remove
 * listeners, and checks the guarantees of the dispatcher: no loss, no duplicates, a walk
 * that started after an add returned sees the listener, a walk that started after a remove
 * returned does not visit it, and the final set is exactly the stable listener.
 *
 * <p>The test cannot prove that the target field is volatile: the counters it uses to order
 * walks and mutations are volatile themselves and give happens-before edges. That visibility
 * rests on code review and on the D3 memo, not on this test.
 */
public class DispatcherConcurrencyTest {

    private static final int WALKERS = 8;
    private static final int POOL_SIZE = 4;
    private static final long RUN_NANOS = 2_000_000_000L;

    private final Sink_Dispatch set = new Sink_Dispatch();
    private final L stable = new L();
    private final L removable = new L();
    private final L[] pool = new L[POOL_SIZE];
    private final Queue<String> failures = new ConcurrentLinkedQueue<>();
    private final AtomicLong walks = new AtomicLong();
    private final AtomicLong absentChecks = new AtomicLong();
    private final AtomicLong removableSeen = new AtomicLong();

    // written by one thread, in four phases per round: 4k the removable listener is absent
    // (its last remove returned), 4k+1 add started, 4k+2 add returned, 4k+3 remove started
    private final AtomicLong removableState = new AtomicLong();
    private final AtomicLong presentChecks = new AtomicLong();
    private volatile boolean stop;

    @Test
    public void walksAreConsistentWhileListenersChange() throws Exception {
        for (int i = 0; i < POOL_SIZE; i++) {
            pool[i] = new L();
        }
        set.add(stable);

        List<Thread> threads = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < WALKERS; i++) {
            threads.add(thread("walker-" + i, start, this::walkLoop));
        }
        threads.add(thread("mutator-removable", start, this::removableLoop));
        threads.add(thread("mutator-pool", start, this::poolLoop));
        for (Thread t : threads) {
            t.start();
        }
        start.countDown();
        long deadline = System.nanoTime() + RUN_NANOS;
        while (System.nanoTime() < deadline && failures.isEmpty()) {
            Thread.sleep(20);
        }
        stop = true;
        for (Thread t : threads) {
            t.join(5000);
            assertTrue(t.getName() + " did not finish", !t.isAlive());
        }

        assertTrue("failures: " + failures, failures.isEmpty());
        assertTrue("walks: " + walks.get(), walks.get() > 1000);
        assertTrue("no walk was checked after a completed remove", absentChecks.get() > 0);
        assertTrue("the removable listener was never seen", removableSeen.get() > 0);
        assertEquals("the final walk is exactly the stable listener", Arrays.asList(stable), walk(set));
        assertTrue("no walk was checked after a completed add", presentChecks.get() > 0);
    }

    @Test
    public void listenerAddedByAnotherThreadIsSeenByALaterReader() throws Exception {
        for (int round = 0; round < 200; round++) {
            Sink_Dispatch local = new Sink_Dispatch();
            L added = new L();
            CountDownLatch addReturned = new CountDownLatch(1);
            Thread writer = new Thread(() -> {
                local.add(added);
                addReturned.countDown();
            }, "writer");
            writer.setDaemon(true);
            writer.start();
            assertTrue(addReturned.await(2, TimeUnit.SECONDS));
            long deadline = System.nanoTime() + 2_000_000_000L;
            boolean seen = false;
            while (!seen && System.nanoTime() < deadline) {
                seen = countOf(walk(local), added) == 1;
            }
            assertTrue("round " + round + ": the listener added before the reader started was not seen", seen);
            writer.join(2000);
        }
    }

    private Thread thread(String name, CountDownLatch start, Runnable body) {
        Thread t = new Thread(() -> {
            try {
                start.await();
                body.run();
            } catch (Throwable e) {
                failures.add(name + ": " + e);
            }
        }, name);
        t.setDaemon(true);
        return t;
    }

    private void walkLoop() {
        while (!stop) {
            long stateBefore = removableState.get();
            List<Object> seen = walk(set);
            boolean sawStable = false;
            boolean sawRemovable = false;
            for (int n = 0; n < seen.size(); n++) {
                Object l = seen.get(n);
                for (int i = 0; i < n; i++) {
                    if (seen.get(i) == l) {
                        failures.add("duplicate visit of a listener in one walk");
                        return;
                    }
                }
                if (n == 0 && l != stable) {
                    failures.add("the stable listener is not first");
                    return;
                }
                sawStable |= l == stable;
                sawRemovable |= l == removable;
            }
            long stateAfter = removableState.get();
            if (!sawStable) {
                failures.add("the stable listener was lost in a walk");
                return;
            }
            if (stateBefore == stateAfter) {
                long phase = stateBefore & 3;
                if (phase == 0) {
                    absentChecks.incrementAndGet();
                    if (sawRemovable) {
                        failures.add("a walk started after remove returned visited the removed listener");
                        return;
                    }
                } else if (phase == 2) {
                    presentChecks.incrementAndGet();
                    if (!sawRemovable) {
                        failures.add("a walk started after add returned did not see the listener");
                        return;
                    }
                }
            }
            if (sawRemovable) {
                removableSeen.incrementAndGet();
            }
            walks.incrementAndGet();
        }
    }

    private void removableLoop() {
        while (!stop) {
            removableState.incrementAndGet();
            set.add(removable);
            removableState.incrementAndGet();
            LockSupport.parkNanos(200_000);
            removableState.incrementAndGet();
            set.remove(removable);
            removableState.incrementAndGet();
            LockSupport.parkNanos(200_000);
        }
    }

    private void poolLoop() {
        int round = 0;
        while (!stop) {
            for (L l : pool) {
                set.add(l);
                set.add(l);
            }
            if ((round++ & 3) == 0) {
                LockSupport.parkNanos(50_000);
            }
            for (int i = POOL_SIZE - 1; i >= 0; i--) {
                set.remove(pool[i]);
            }
        }
    }

    private static List<Object> walk(Sink_Dispatch dispatcher) {
        List<Object> seen = new ArrayList<>();
        dispatcher.on(seen);
        return seen;
    }

    private static int countOf(List<Object> walked, Object l) {
        int count = 0;
        for (Object seen : walked) {
            if (seen == l) {
                count++;
            }
        }
        return count;
    }
}
