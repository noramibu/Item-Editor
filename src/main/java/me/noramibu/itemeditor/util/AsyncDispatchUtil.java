package me.noramibu.itemeditor.util;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicLong;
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
        future.thenAccept(result -> {
            if (requestId != requestVersion.get()) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.execute(() -> {
                if (requestId != requestVersion.get()) {
                    return;
                }
                onResult.accept(result);
            });
        });
    }

    public static <T> void requestLatest(AtomicLong requestVersion, Executor executor, Supplier<T> supplier, Consumer<T> onResult) {
        long requestId = requestVersion.incrementAndGet();
        CompletableFuture<T> future = CompletableFuture.supplyAsync(supplier, executor);
        deliverIfLatest(future, requestVersion, requestId, onResult);
    }
}
