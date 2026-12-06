package com.nearo.app.util;

import org.junit.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;

public class ExecutorsTest {

    @Test
    public void namedExecutors_runTasksOnExpectedThreads() throws Exception {
        Executors executors = new Executors();
        try {
            String bleThread = executors.ble().submit(() -> Thread.currentThread().getName())
                    .get(2, TimeUnit.SECONDS);
            String msgThread = executors.msg().submit(() -> Thread.currentThread().getName())
                    .get(2, TimeUnit.SECONDS);
            String dbThread = executors.db().submit(() -> Thread.currentThread().getName())
                    .get(2, TimeUnit.SECONDS);

            assertEquals("nearo-ble", bleThread);
            assertEquals("nearo-msg", msgThread);
            assertEquals("nearo-db", dbThread);
        } finally {
            executors.shutdown();
        }
    }
}
