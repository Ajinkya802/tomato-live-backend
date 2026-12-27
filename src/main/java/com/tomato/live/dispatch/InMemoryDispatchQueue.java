package com.tomato.live.dispatch;

import com.tomato.live.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Bounded async dispatch queue with per-order deduplication so duplicate triggers
 * never stampede the worker pool for the same order.
 */
@Component
public class InMemoryDispatchQueue implements DispatchQueue {

    private static final Logger log = LoggerFactory.getLogger(InMemoryDispatchQueue.class);

    private final LinkedBlockingQueue<DispatchTask> queue;
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    public InMemoryDispatchQueue(AppProperties properties) {
        int cap = Math.max(100, properties.getDispatch().getQueueCapacity());
        this.queue = new LinkedBlockingQueue<>(cap);
    }

    @Override
    public boolean enqueue(DispatchTask task) {
        if (!inFlight.add(task.orderId())) {
            return false; // Already queued or being processed
        }
        boolean offered = queue.offer(task);
        if (!offered) {
            inFlight.remove(task.orderId());
            log.warn("Dispatch queue full; could not enqueue order {}", task.orderId());
        }
        return offered;
    }

    @Override
    public DispatchTask poll(long timeout, TimeUnit unit) throws InterruptedException {
        return queue.poll(timeout, unit);
    }

    @Override
    public void markDone(String orderId) {
        inFlight.remove(orderId);
    }

    @Override
    public int size() {
        return queue.size();
    }
}
