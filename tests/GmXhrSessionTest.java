package com.whale.studyhelper;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * GmXhrSession 纯 JVM 单元测试：验证 Epoch 隔离、取消、先取消后绑定与销毁收口。
 */
public class GmXhrSessionTest {
    private static int passed = 0;

    private static void check(String name, boolean cond) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
    }

    public static void main(String[] args) throws Exception {
        testEpochAdvancementAndStaleRejection();
        testCancelInFlightTriggersAbortAndPreventsCallback();
        testBindAfterCancelAbortsImmediately();
        testDuplicateReqIdRejectedWithinSameEpochButAllowedInNextEpoch();
        testShutdownCancelsAllAndRejectsNewSubmits();
        System.out.println("GmXhrSessionTest: ALL " + passed + " assertions PASSED");
    }

    private static void testEpochAdvancementAndStaleRejection() {
        GmXhrSession s = new GmXhrSession(2);
        try {
            long e1 = s.advanceEpoch();
            check("e1 > 0", e1 == 1L);
            check("e1 is current", s.isCurrent(e1));

            long e2 = s.advanceEpoch();
            check("e2 monotonic", e2 == 2L);
            check("e1 stale after advance", !s.isCurrent(e1));
            check("e2 current", s.isCurrent(e2));

            AtomicBoolean rejected = new AtomicBoolean(false);
            boolean accepted = s.submit(e1, "gm1", new GmXhrSession.RequestRunner() {
                @Override
                public void run(GmXhrSession.CallHandle handle) {
                    throw new AssertionError("stale epoch should never run");
                }
            }, new Runnable() {
                @Override
                public void run() {
                    rejected.set(true);
                }
            });
            check("stale submit rejected", !accepted && rejected.get());
            check("inFlight stays 0", s.inFlightCount() == 0);
        } finally {
            s.shutdown();
        }
    }

    private static void testCancelInFlightTriggersAbortAndPreventsCallback() throws Exception {
        GmXhrSession s = new GmXhrSession(2);
        try {
            final long e1 = s.advanceEpoch();
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch aborted = new CountDownLatch(1);
            final AtomicInteger delivered = new AtomicInteger(0);

            boolean ok = s.submit(e1, "gm1", new GmXhrSession.RequestRunner() {
                @Override
                public void run(GmXhrSession.CallHandle handle) throws Exception {
                    boolean bound = handle.bindAbortAction(new Runnable() {
                        @Override
                        public void run() {
                            aborted.countDown();
                        }
                    });
                    if (!bound) return;
                    entered.countDown();
                    try {
                        aborted.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        // 预期被取消中断
                    }
                    if (s.isCurrent(e1) && !handle.isCancelled()) {
                        delivered.incrementAndGet();
                    }
                }
            }, null);

            check("e1 request accepted", ok);
            check("worker entered", entered.await(3, TimeUnit.SECONDS));

            // 模拟切页/二次注入推进 epoch
            long e2 = s.advanceEpoch();
            check("advanced to e2", e2 == 2L);
            check("abort action invoked for e1", aborted.await(3, TimeUnit.SECONDS));
            Thread.sleep(60);
            check("stale callback never delivered", delivered.get() == 0);
            check("inFlight cleaned", s.inFlightCount() == 0);
        } finally {
            s.shutdown();
        }
    }

    private static void testBindAfterCancelAbortsImmediately() throws Exception {
        GmXhrSession s = new GmXhrSession(2);
        try {
            final long e1 = s.advanceEpoch();
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch allowBind = new CountDownLatch(1);
            final CountDownLatch finished = new CountDownLatch(1);
            final AtomicInteger abortCount = new AtomicInteger(0);
            final AtomicBoolean bindReturned = new AtomicBoolean(true);

            s.submit(e1, "gm2", new GmXhrSession.RequestRunner() {
                @Override
                public void run(GmXhrSession.CallHandle handle) throws Exception {
                    entered.countDown();
                    try {
                        allowBind.await(3, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        // 忽略中断继续模拟慢创建连接后才 bind 的竞态
                    }
                    boolean b = handle.bindAbortAction(new Runnable() {
                        @Override
                        public void run() {
                            abortCount.incrementAndGet();
                        }
                    });
                    bindReturned.set(b);
                    finished.countDown();
                }
            }, null);

            check("entered before cancel", entered.await(3, TimeUnit.SECONDS));
            s.advanceEpoch();
            allowBind.countDown();
            check("worker finished", finished.await(3, TimeUnit.SECONDS));
            check("bind after cancel returns false", !bindReturned.get());
            check("abort called exactly once", abortCount.get() == 1);
        } finally {
            s.shutdown();
        }
    }

    private static void testDuplicateReqIdRejectedWithinSameEpochButAllowedInNextEpoch() throws Exception {
        GmXhrSession s = new GmXhrSession(2);
        try {
            final long e1 = s.advanceEpoch();
            final CountDownLatch hold = new CountDownLatch(1);
            final CountDownLatch started = new CountDownLatch(1);

            boolean first = s.submit(e1, "gm1", new GmXhrSession.RequestRunner() {
                @Override
                public void run(GmXhrSession.CallHandle handle) throws Exception {
                    started.countDown();
                    try { hold.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                }
            }, null);
            check("first e1 gm1 accepted", first);
            check("first started", started.await(3, TimeUnit.SECONDS));

            boolean dup = s.submit(e1, "gm1", new GmXhrSession.RequestRunner() {
                @Override
                public void run(GmXhrSession.CallHandle handle) {}
            }, null);
            check("duplicate same epoch gm1 rejected", !dup);

            long e2 = s.advanceEpoch();
            final CountDownLatch e2Done = new CountDownLatch(1);
            boolean nextEpochSameId = s.submit(e2, "gm1", new GmXhrSession.RequestRunner() {
                @Override
                public void run(GmXhrSession.CallHandle handle) {
                    e2Done.countDown();
                }
            }, null);
            check("next epoch gm1 accepted", nextEpochSameId);
            check("next epoch gm1 ran", e2Done.await(3, TimeUnit.SECONDS));
            hold.countDown();
        } finally {
            s.shutdown();
        }
    }

    private static void testShutdownCancelsAllAndRejectsNewSubmits() throws Exception {
        GmXhrSession s = new GmXhrSession(2);
        long e1 = s.advanceEpoch();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch aborted = new CountDownLatch(1);

        s.submit(e1, "gm9", new GmXhrSession.RequestRunner() {
            @Override
            public void run(GmXhrSession.CallHandle handle) throws Exception {
                if (!handle.bindAbortAction(new Runnable() {
                    @Override
                    public void run() {
                        aborted.countDown();
                    }
                })) return;
                entered.countDown();
                try { aborted.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            }
        }, null);

        check("entered before shutdown", entered.await(3, TimeUnit.SECONDS));
        s.shutdown();
        check("session closed", s.isClosed());
        check("advanceEpoch returns -1 after shutdown", s.advanceEpoch() == -1L);
        check("abort fired on shutdown", aborted.await(3, TimeUnit.SECONDS));
        check("submit rejected after shutdown", !s.submit(e1, "gm10", new GmXhrSession.RequestRunner() {
            @Override
            public void run(GmXhrSession.CallHandle handle) {}
        }, null));
    }
}
