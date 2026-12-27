package com.tomato.live.dispatch;

import java.util.concurrent.TimeUnit;

public interface DispatchQueue {
    boolean enqueue(DispatchTask task);
    DispatchTask poll(long timeout, TimeUnit unit) throws InterruptedException;
    void markDone(String orderId);
    int size();
}
