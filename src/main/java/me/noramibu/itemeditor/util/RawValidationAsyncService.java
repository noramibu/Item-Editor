package me.noramibu.itemeditor.util;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import me.noramibu.itemeditor.editor.ValidationMessage;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.item.ItemStack;

public final class RawValidationAsyncService {

    private static final ExecutorService PARSE_EXECUTOR = AsyncDispatchUtil.newSingleThreadExecutor("itemeditor-raw-validate-parse");
    private static final ExecutorService HEAVY_EXECUTOR = AsyncDispatchUtil.newSingleThreadExecutor("itemeditor-raw-validate-heavy");

    private final AtomicLong requestVersion = new AtomicLong();

    public void requestTwoPhase(String rawText, ItemStack originalStack, RegistryAccess registryAccess, long parseIdleDelayMs, long heavyIdleDelayMs,
            BooleanSupplier canDeliver, Function<RawItemDataUtil.ParseResult, List<ValidationMessage>> onParseResult, Consumer<Result> onHeavyResult) {
        long requestId = this.requestVersion.incrementAndGet();
        long startedAt = System.nanoTime();
        CompletableFuture<RawItemDataUtil.ParseResult> parseFuture = CompletableFuture
                .supplyAsync(() -> this.computeParseWithIdle(requestId, rawText, registryAccess, parseIdleDelayMs), PARSE_EXECUTOR);
        AsyncDispatchUtil.enqueueIfLatest(parseFuture, this.requestVersion, requestId, canDeliver, parsed -> {
            List<ValidationMessage> previewMessages = onParseResult.apply(parsed);
            if (!parsed.success()) {
                return;
            }

            CompletableFuture<Result> heavyFuture = CompletableFuture.supplyAsync(() -> {
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
                long remainingDelay = heavyIdleDelayMs - elapsed;
                return this.computeHeavyWithIdle(requestId, originalStack, registryAccess, remainingDelay, parsed.stack(), previewMessages);
            }, HEAVY_EXECUTOR);
            AsyncDispatchUtil.enqueueIfLatest(heavyFuture, this.requestVersion, requestId, canDeliver, AsyncDispatchUtil.nullSafeConsumer(onHeavyResult));
        });
    }

    private RawItemDataUtil.ParseResult computeParseWithIdle(long requestId, String rawText, RegistryAccess registryAccess, long idleDelayMs) {
        if (this.cancelledBeforeIdle(requestId, idleDelayMs, 40L)) {
            return null;
        }
        return RawItemDataUtil.parse(rawText, registryAccess);
    }

    private Result computeHeavyWithIdle(long requestId, ItemStack originalStack, RegistryAccess registryAccess, long idleDelayMs, ItemStack parsedStack,
            List<ValidationMessage> previewMessages) {
        if (this.cancelledBeforeIdle(requestId, idleDelayMs, 50L)) {
            return null;
        }

        List<ValidationMessage> validationMessages = previewMessages == null ? RawItemDataUtil.validatePreviewStack(parsedStack) : previewMessages;
        for (var message : validationMessages) {
            if (message.severity() == ValidationMessage.Severity.ERROR) {
                return new Result(message.message(), null, 0);
            }
        }

        ItemStack safeOriginal = originalStack == null ? ItemStack.EMPTY : originalStack.copy();
        ItemComponentDiffUtil.Result diff = ItemComponentDiffUtil.diff(safeOriginal, parsedStack, registryAccess);
        return new Result(null, diff.error(), diff.entries().size());
    }

    private boolean cancelledBeforeIdle(long requestId, long idleDelayMs, long maxSleepMs) {
        if (requestId != this.requestVersion.get()) {
            return true;
        }
        long remaining = Math.max(0L, idleDelayMs);
        while (remaining > 0L) {
            if (requestId != this.requestVersion.get()) {
                return true;
            }
            long sleep = Math.min(remaining, maxSleepMs);
            try {
                Thread.sleep(sleep);
            } catch (InterruptedException interruptedException) {
                Thread.currentThread().interrupt();
                return true;
            }
            remaining -= sleep;
        }
        return requestId != this.requestVersion.get();
    }

    public record Result(String validationError, String diffError, int diffEntries) {}
}
