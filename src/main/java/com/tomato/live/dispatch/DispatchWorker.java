package com.tomato.live.dispatch;

import com.tomato.live.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Background worker pool draining DispatchQueue asynchronously outside HTTP request threads.
 */
@Component
public class DispatchWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final DispatchQueue queue;
    private final DispatchService dispatchService;
    private final int workerCount;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ExecutorService executor;

    public DispatchWorker(DispatchQueue queue, DispatchService dispatchService, AppProperties properties) {
        this.queue = queue;
        this.dispatchService = dispatchService;
        this.workerCount = Math.max(1, properties.getDispatch().getWorkers());
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) return;
        AtomicInteger idx = new AtomicInteger(1);
        executor = Executors.newFixedThreadPool(workerCount, r -> {
            Thread t = new Thread(r, "dispatch-worker-" + idx.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
        for (int i = 0; i < workerCount; i++) {
            executor.submit(this::runLoop);
        }
        log.info("Started {} async dispatch workers", workerCount);
    }

    private void runLoop() {
        while (running.get()) {
            DispatchTask task = null;
            try {
                task = queue.poll(500, TimeUnit.MILLISECONDS);
                if (task == null) continue;
                dispatchService.dispatchOrder(task.orderId());
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ex) {
                if (task != null) {
                    log.warn("Dispatch worker error for order {}: {}", task.orderId(), ex.getMessage());
                }
            } finally {
                if (task != null) {
                    queue.markDone(task.orderId());
                }
            }
        }
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) return;
        if (executor != null) {
            executor.shutdownNow();
            try {
                executor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        log.info("Stopped async dispatch workers");
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }
}
