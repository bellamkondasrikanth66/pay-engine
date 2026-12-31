package com.payengine.reconciliation.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import com.payengine.workspace.WorkspaceContext;

/** Releases all tasks at the same moment and collects their results. They work for the development workspace. */
public final class Concurrently {

    private Concurrently() {
    }

    public static <T> List<T> run(int tasks, IntFunction<T> task) throws Exception {
        CyclicBarrier start = new CyclicBarrier(tasks);
        ExecutorService executor = Executors.newFixedThreadPool(tasks);
        try {
            List<Callable<T>> calls = new ArrayList<>();
            for (int i = 0; i < tasks; i++) {
                int index = i;
                calls.add(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    try (WorkspaceContext.Scope scope = WorkspaceContext.use(WorkspaceContext.DEVELOPMENT)) {
                        return task.apply(index);
                    }
                });
            }
            List<T> results = new ArrayList<>();
            for (Future<T> result : executor.invokeAll(calls, 60, TimeUnit.SECONDS)) {
                results.add(result.get());
            }
            return results;
        }
        finally {
            executor.shutdownNow();
        }
    }
}
