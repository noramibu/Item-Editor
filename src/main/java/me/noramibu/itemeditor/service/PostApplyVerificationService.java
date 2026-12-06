package me.noramibu.itemeditor.service;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import me.noramibu.itemeditor.util.ItemComponentDiffUtil;
import me.noramibu.itemeditor.util.ItemEditorText;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class PostApplyVerificationService {

    private static final int DEFAULT_VERIFY_DELAY_TICKS = 12;
    private static final Logger LOGGER = LoggerFactory.getLogger(PostApplyVerificationService.class);
    private static final List<PendingVerification> PENDING = new ArrayList<>();
    private static boolean initialized;

    private PostApplyVerificationService() {}

    public static void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;
        ClientTickEvents.END_CLIENT_TICK.register(PostApplyVerificationService::tick);
    }

    public static void scheduleWarning(ItemStack expectedStack, int slot, Consumer<String> onWarning) {
        PENDING.add(new PendingVerification(expectedStack.copy(), slot, onWarning));
    }

    private static void tick(Minecraft client) {
        if (PENDING.isEmpty()) {
            return;
        }

        Iterator<PendingVerification> iterator = PENDING.iterator();
        while (iterator.hasNext()) {
            PendingVerification pending = iterator.next();
            pending.ticksRemaining -= 1;
            if (pending.ticksRemaining > 0) {
                continue;
            }

            String warning = verify(client, pending);
            if (!warning.isBlank()) {
                pending.onWarning.accept(warning);
            }
            iterator.remove();
        }
    }

    private static String verify(Minecraft client, PendingVerification pending) {
        if (client.player == null) {
            return ItemEditorText.str("apply.verify.error");
        }

        ItemStack current = client.player.getInventory().getItem(pending.slot);
        if (ItemStack.matches(current, pending.expectedStack)) {
            return "";
        }

        RegistryAccess registryAccess = client.level != null ? client.level.registryAccess() : RegistryAccess.EMPTY;
        ItemComponentDiffUtil.Result diff = ItemComponentDiffUtil.diff(pending.expectedStack, current.copy(), registryAccess);
        if (diff.error() != null) {
            LOGGER.warn("[Item Editor] Post-apply verification failed to compute diff for slot {}: {}", pending.slot, diff.error());
            return ItemEditorText.str("apply.verify.error");
        }

        logDetailedDiff(pending, diff);

        return ItemEditorText.str("apply.verify.warning", diff.entries().isEmpty() ? "field unknown" : "field " + diff.entries().getFirst().key());
    }

    private static void logDetailedDiff(PendingVerification pending, ItemComponentDiffUtil.Result diff) {
        LOGGER.warn("[Item Editor] Post-apply verification mismatch: slot={}, differences={}", pending.slot, diff.entries().size());
        for (ItemComponentDiffUtil.Entry entry : diff.entries()) {
            LOGGER.warn("[Item Editor] - key='{}', type={}, expectedLength={}, serverLength={}\n   expected:\n{}\n   server:\n{}", entry.key(), entry.type(),
                    entry.originalValue().length(), entry.previewValue().length(), printable(entry.originalValue()), printable(entry.previewValue()));
        }
    }

    private static String printable(String value) {
        if (value.isBlank()) {
            return "<empty>";
        }
        return value;
    }

    private static final class PendingVerification {
        private final ItemStack expectedStack;
        private final int slot;
        private int ticksRemaining = DEFAULT_VERIFY_DELAY_TICKS;
        private final Consumer<String> onWarning;

        private PendingVerification(ItemStack expectedStack, int slot, Consumer<String> onWarning) {
            this.expectedStack = expectedStack;
            this.slot = slot;
            this.onWarning = onWarning;
        }
    }
}
