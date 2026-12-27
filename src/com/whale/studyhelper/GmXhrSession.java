package com.whale.studyhelper;

import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 单 Service 独占的极简 XHR 会话管理器（零第三方依赖、纯 Java 可单测）。
 *
 * 职责：
 * 1. 维护单调递增的 page/inject epoch，用于彻底隔离跨页与二次注入回调；
 * 2. 用有界后台线程池替代无界裸线程；
 * 3. 在切页、二次注入或 Service 销毁时，非阻塞取消旧 epoch 的在途请求并异步断开连接。
 */
final class GmXhrSession {
    interface RequestRunner {
        void run(CallHandle handle) throws Throwable;
    }

    static final class CallHandle {
        private final long epoch;
        private final GmXhrSession owner;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile Future<?> future;
        private Runnable abortAction;
        private boolean aborted;

        CallHandle(long epoch, GmXhrSession owner) {
            this.epoch = epoch;
            this.owner = owner;
        }

        long epoch() {
            return epoch;
        }

        boolean isCancelled() {
            return cancelled.get() || !owner.isCurrent(epoch);
        }

        void attachFuture(Future<?> f) {
            this.future = f;
            if (isCancelled() && f != null) {
                f.cancel(true);
            }
        }

        /** 绑定正在进行的 HttpURLConnection；若此时已取消则立即断开并返回 false。 */
        boolean bindConnection(final HttpURLConnection conn) {
            if (conn == null) return !isCancelled();
            return bindAbortAction(new Runnable() {
                @Override
                public void run() {
                    try { conn.disconnect(); } catch (Throwable ignored) {}
                }
            });
        }

        /** 绑定自定义中止动作（方便纯 JVM 单元测试）；若已取消则立即执行并返回 false。 */
        boolean bindAbortAction(Runnable action) {
            boolean runNow = false;
            synchronized (this) {
                if (cancelled.get() || !owner.isCurrent(epoch)) {
                    aborted = true;
                    runNow = (action != null);
                } else {
                    abortAction = action;
                }
            }
            if (runNow) {
                try { action.run(); } catch (Throwable ignored) {}
                return false;
            }
            return true;
        }

        void clearAbortAction() {
            synchronized (this) {
                abortAction = null;
            }
        }

        void markCancelledAndInterrupt() {
            cancelled.set(true);
            Future<?> f = this.future;
            if (f != null) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
        }

        void runAbortOnce() {
            Runnable action;
            synchronized (this) {
                if (aborted) return;
                aborted = true;
                action = abortAction;
                abortAction = null;
            }
            if (action != null) {
                try { action.run(); } catch (Throwable ignored) {}
            }
        }
    }

    private static final int DEFAULT_WORKERS = 4;

    private final AtomicLong currentEpoch = new AtomicLong(0L);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final ConcurrentHashMap<String, CallHandle> inFlight = new ConcurrentHashMap<>();
    private final ExecutorService workerPool;
    private final ExecutorService cancelPool;

    GmXhrSession() {
        this(DEFAULT_WORKERS);
    }

    GmXhrSession(int workerThreads) {
        int n = Math.max(1, workerThreads);
        final AtomicInteger workerSeq = new AtomicInteger(1);
        this.workerPool = Executors.newFixedThreadPool(n, new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "whale-gm-xhr-" + workerSeq.getAndIncrement());
                t.setDaemon(true);
                return t;
            }
        });
        this.cancelPool = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "whale-gm-cancel");
                t.setDaemon(true);
                return t;
            }
        });
    }

    long currentEpoch() {
        return currentEpoch.get();
    }

    boolean isClosed() {
        return closed.get();
    }

    boolean isCurrent(long epoch) {
        return !closed.get() && epoch > 0L && currentEpoch.get() == epoch;
    }

    int inFlightCount() {
        return inFlight.size();
    }

    /** 推进到新 epoch，并异步中止所有旧 epoch 的在途请求（不阻塞调用线程）。 */
    long advanceEpoch() {
        if (closed.get()) return -1L;
        long next = currentEpoch.incrementAndGet();
        cancelStaleCalls(next);
        return next;
    }

    /** 提交属于 expectedEpoch 的请求；若 epoch 已过期或会话已关闭则直接拒绝。 */
    boolean submit(final long expectedEpoch, final String reqId,
                   final RequestRunner runner, final Runnable onRejected) {
        if (runner == null || reqId == null || !isCurrent(expectedEpoch)) {
            runSafe(onRejected);
            return false;
        }
        final String key = expectedEpoch + ":" + reqId;
        final CallHandle handle = new CallHandle(expectedEpoch, this);
        if (inFlight.putIfAbsent(key, handle) != null) {
            runSafe(onRejected);
            return false;
        }
        // 二次检查，防止与 advanceEpoch/shutdown 并发交错
        if (!isCurrent(expectedEpoch)) {
            inFlight.remove(key, handle);
            handle.markCancelledAndInterrupt();
            runSafe(onRejected);
            return false;
        }
        try {
            Future<?> future = workerPool.submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (handle.isCancelled()) return;
                        runner.run(handle);
                    } catch (Throwable ignored) {
                        // 由 runner 内部负责把业务异常转成错误回调；此处兜底防线程池未捕获异常噪音
                    } finally {
                        inFlight.remove(key, handle);
                        if (handle.isCancelled()) {
                            handle.runAbortOnce();
                        } else {
                            handle.clearAbortAction();
                        }
                    }
                }
            });
            handle.attachFuture(future);
            if (!isCurrent(expectedEpoch)) {
                handle.markCancelledAndInterrupt();
                scheduleAbort(handle);
            }
            return true;
        } catch (RejectedExecutionException e) {
            inFlight.remove(key, handle);
            handle.markCancelledAndInterrupt();
            runSafe(onRejected);
            return false;
        }
    }

    /** 销毁会话：关闭入口、中止全部在途连接并关闭线程池。 */
    void shutdown() {
        if (!closed.compareAndSet(false, true)) return;
        currentEpoch.incrementAndGet();
        List<CallHandle> all = drainStaleCalls(Long.MAX_VALUE);
        for (CallHandle h : all) {
            h.markCancelledAndInterrupt();
        }
        workerPool.shutdownNow();
        if (!all.isEmpty()) {
            try {
                cancelPool.execute(new Runnable() {
                    @Override
                    public void run() {
                        for (CallHandle h : all) h.runAbortOnce();
                    }
                });
            } catch (Throwable ignored) {
                for (CallHandle h : all) h.runAbortOnce();
            }
        }
        cancelPool.shutdown();
    }

    private void cancelStaleCalls(long validEpoch) {
        final List<CallHandle> stale = drainStaleCalls(validEpoch);
        if (stale.isEmpty()) return;
        for (CallHandle h : stale) {
            h.markCancelledAndInterrupt();
        }
        try {
            cancelPool.execute(new Runnable() {
                @Override
                public void run() {
                    for (CallHandle h : stale) h.runAbortOnce();
                }
            });
        } catch (Throwable ignored) {
            for (CallHandle h : stale) h.runAbortOnce();
        }
    }

    private void scheduleAbort(final CallHandle handle) {
        try {
            cancelPool.execute(new Runnable() {
                @Override
                public void run() {
                    handle.runAbortOnce();
                }
            });
        } catch (Throwable ignored) {
            handle.runAbortOnce();
        }
    }

    private List<CallHandle> drainStaleCalls(long validEpoch) {
        List<CallHandle> stale = new ArrayList<>();
        Iterator<Map.Entry<String, CallHandle>> it = inFlight.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, CallHandle> e = it.next();
            CallHandle h = e.getValue();
            if (h != null && h.epoch() < validEpoch) {
                if (inFlight.remove(e.getKey(), h)) {
                    stale.add(h);
                }
            }
        }
        return stale;
    }

    private static void runSafe(Runnable r) {
        if (r != null) {
            try { r.run(); } catch (Throwable ignored) {}
        }
    }
}
