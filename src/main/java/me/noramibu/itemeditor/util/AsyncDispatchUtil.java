package me.noramibu.itemeditor.util;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;

public final class AsyncDispatchUtil {

    private AsyncDispatchUtil() {}

    public static Throwable unwrapCompletion(Throwable failure) {
        return failure instanceof CompletionException completion && completion.getCause() != null ? completion.getCause() : failure;
    }

    public static ThreadFactory daemonThreadFactory(String threadName) {
        return runnable -> Thread.ofPlatform().name(threadName).daemon().unstarted(runnable);
    }

    public static ExecutorService newSingleThreadExecutor(String threadName) {
        return Executors.newSingleThreadExecutor(daemonThreadFactory(threadName));
    }

    public static <T> Consumer<T> nullSafeConsumer(Consumer<T> consumer) {
        return consumer == null ? ignored -> {} : consumer;
    }

    public static <T> void deliverIfLatest(CompletableFuture<T> future, AtomicLong requestVersion, long requestId, Consumer<T> onResult) {
        future.thenAccept(result -> dispatchIfLatest(requestVersion, requestId, () -> true, () -> onResult.accept(result)));
    }

    static <T> void enqueueIfLatest(CompletableFuture<T> future, AtomicLong requestVersion, long requestId, BooleanSupplier canDeliver, Consumer<T> onResult) {
        future.thenAccept(result -> {
            if (result != null && requestId == requestVersion.get()) {
                dispatchIfLatest(Minecraft.getInstance()::schedule, requestVersion, requestId, canDeliver, () -> onResult.accept(result));
            }
        });
    }

    public static void dispatchIfLatest(AtomicLong requestVersion, long requestId, BooleanSupplier canDeliver, Runnable delivery) {
        if (requestId == requestVersion.get()) {
            dispatchIfLatest(Minecraft.getInstance(), requestVersion, requestId, canDeliver, delivery);
        }
    }

    static void dispatchIfLatest(Executor executor, AtomicLong requestVersion, long requestId, BooleanSupplier canDeliver, Runnable delivery) {
        if (requestId != requestVersion.get()) {
            return;
        }
        executor.execute(() -> {
            if (requestId == requestVersion.get() && canDeliver.getAsBoolean()) {
                delivery.run();
            }
        });
    }

    public static <T> void requestLatest(AtomicLong requestVersion, Executor executor, Supplier<T> supplier, Consumer<T> onResult) {
        long requestId = requestVersion.incrementAndGet();
        CompletableFuture<T> future = CompletableFuture.supplyAsync(supplier, executor);
        deliverIfLatest(future, requestVersion, requestId, onResult);
    }
}
