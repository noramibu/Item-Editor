package me.noramibu.itemeditor.storage;

import static me.noramibu.itemeditor.storage.StorageNbtSizeUtil.nbtByteSize;
import static me.noramibu.itemeditor.storage.model.SavedIndexEntryUtil.copy;
import static me.noramibu.itemeditor.util.AsyncDispatchUtil.unwrapCompletion;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import me.noramibu.itemeditor.storage.SavedChunkCodec.DecodeKey;
import me.noramibu.itemeditor.storage.model.SavedIndexFileModel;
import me.noramibu.itemeditor.storage.model.SavedIndexItemEntry;
import me.noramibu.itemeditor.storage.model.SavedPageEntry;
import me.noramibu.itemeditor.storage.io.AtomicFileUtil;
import me.noramibu.itemeditor.storage.search.StorageSearchEngine;
import me.noramibu.itemeditor.storage.search.StorageSearchParser;
import me.noramibu.itemeditor.storage.search.StorageSearchQuery;
import me.noramibu.itemeditor.util.AsyncDispatchUtil;
import me.noramibu.itemeditor.util.TextComponentUtil;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SavedItemStorageService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SavedItemStorageService.class);
    private static final String CHUNK_PREFIX = "chunk-";
    private static final String DEFAULT_PAGE_NAME = "";
    private static final int COMPLETE_PAGE_LIST_LIMIT = 64;
    private static final int FIRST_PAGES_SHOWN = 16;
    private static final int PAGE_WINDOW_RADIUS = 8;
    private static final int MIN_ITEM_CACHE_SIZE = 128;
    private static final int MAX_ITEM_CACHE_SIZE = 1024;
    private static final int MIN_CHUNK_CACHE_SIZE = 24;
    private static final int MAX_CHUNK_CACHE_SIZE = 128;
    private static final int MIN_DECODE_MEMO_CACHE_SIZE = 64;
    private static final int MAX_DECODE_MEMO_CACHE_SIZE = 512;
    private static final int HOT_PAGE_CACHE_SIZE = 3;
    private static final int MAX_DECODE_THREADS = 4;
    private static final int AVAILABLE_CPUS = Math.max(1, Runtime.getRuntime().availableProcessors());
    private static final long MAX_MEMORY_MB = Runtime.getRuntime().maxMemory() / (1024L * 1024L);
    private static final long PREFETCH_DEBOUNCE_MS = 250L;

    private final StorageDataFoundation foundation;
    private final Map<String, SavedChunkCodec.SavedChunkData> chunkCache;
    private final ThreadLocal<Map<String, SavedChunkCodec.SavedChunkData>> writeChunks = new ThreadLocal<>();
    private final StorageMemoryCache<String, StoredItem> itemCache;
    private RegistryAccess decodedRegistryAccess;
    private final SavedItemRuntimeCaches runtimeCaches;
    private final StorageItemBackupService backupService;
    private final ReentrantReadWriteLock indexLock = new ReentrantReadWriteLock();
    private final ReentrantReadWriteLock chunkLock = new ReentrantReadWriteLock();
    private final ReentrantReadWriteLock itemCacheLock = new ReentrantReadWriteLock();
    private final Object prefetchStateLock = new Object();
    private final AtomicLong decodedCacheGeneration = new AtomicLong();
    private final ExecutorService decodeExecutor;
    private final ExecutorService prefetchExecutor = AsyncDispatchUtil.newSingleThreadExecutor("itemeditor-storage-prefetch");
    private final ExecutorService readExecutor = AsyncDispatchUtil.newSingleThreadExecutor("itemeditor-storage-reads");
    private final ExecutorService writeExecutor = AsyncDispatchUtil.newSingleThreadExecutor("itemeditor-storage-writes");
    private final Object writeQueueLock = new Object();
    private CompletableFuture<Void> writeQueue = CompletableFuture.completedFuture(null);
    private Throwable queuedWriteFailure;
    private final Object pendingMutationLock = new Object();
    private final Map<Integer, Map<Integer, PendingSlotMutation>> pendingMutationsByPage = new HashMap<>();
    private final Map<TransferReceipt, Boolean> pendingTransfers = new ConcurrentHashMap<>();
    private long pendingMutationSequence;
    private final Map<String, CarriedRecovery> carriedRecoveries = new ConcurrentHashMap<>();
    private int lastPrefetchedPage = -1;
    private long lastPrefetchAt;
    private long prefetchGeneration;
    private SavedIndexFileModel indexCache;
    private long indexRevision = Long.MIN_VALUE;
    private long indexObservationEpoch = Long.MIN_VALUE;
    private DuplicateLookup duplicateLookup;
    private SavedIndexFileModel resultCacheIndex;
    private final StorageMemoryCache<ResultCacheKey, List<SavedIndexItemEntry>> resultCache = new StorageMemoryCache<>(4, StorageMemoryCache.budget(8));
    private boolean indexDirty;
    private PageStats pageStatsCache = new PageStats(0, 0, 0);
    private final Map<Integer, Integer> pageOccupancy = new HashMap<>();
    private int maxTrackedPage;

    public SavedItemStorageService(StorageDataFoundation foundation) {
        this.foundation = foundation;
        this.chunkCache = new StorageMemoryCache<>(computeAdaptiveCacheSize(MIN_CHUNK_CACHE_SIZE, MAX_CHUNK_CACHE_SIZE, 32, 4), StorageMemoryCache.budget(32),
                SavedItemStorageService::chunkMemoryBytes);
        this.itemCache = new StorageMemoryCache<>(computeAdaptiveCacheSize(MIN_ITEM_CACHE_SIZE, MAX_ITEM_CACHE_SIZE, 256, 32), StorageMemoryCache.budget(16));
        this.runtimeCaches = new SavedItemRuntimeCaches(computeAdaptiveCacheSize(MIN_DECODE_MEMO_CACHE_SIZE, MAX_DECODE_MEMO_CACHE_SIZE, 128, 16),
                HOT_PAGE_CACHE_SIZE);
        this.backupService = new StorageItemBackupService(foundation.paths().storageBackupsDirectory());
        this.decodeExecutor = Executors.newFixedThreadPool(computeDecodeThreadCount(), AsyncDispatchUtil.daemonThreadFactory("itemeditor-storage-decode"));
    }

    public Map<String, ItemStack> loadItems(List<SavedIndexItemEntry> entries, RegistryAccess registryAccess) {
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return availableStacks(this.loadStoredItems(entries, access, this.captureRegistryContext(access)));
    }

    private Map<String, StoredItem> loadStoredItems(List<SavedIndexItemEntry> entries, RegistryAccess registryAccess, long generation) {
        Map<String, StoredItem> loaded = new HashMap<>();
        if (entries == null || entries.isEmpty()) return loaded;
        List<DecodeRequest> requests = new ArrayList<>();
        Map<String, SavedChunkCodec.SavedChunkData> chunks = new HashMap<>();
        Map<String, String> chunkErrors = new HashMap<>();
        for (SavedIndexItemEntry entry : entries) {
            if (entry == null || entry.id == null || entry.id.isBlank()) continue;
            StoredItem cached = withLock(this.itemCacheLock.writeLock(), () -> {
                StoredItem item = generation == this.decodedCacheGeneration.get() ? this.itemCache.get(entry.id) : null;
                return item == null ? null : item.copy();
            });
            if (cached != null) {
                loaded.put(entry.id, cached);
                continue;
            }
            SavedChunkCodec.SavedChunkData chunk;
            try {
                chunk = entry.chunkId == null || entry.chunkId.isBlank() || chunkErrors.containsKey(entry.chunkId)
                        ? null
                        : chunks.computeIfAbsent(entry.chunkId, this::readChunk);
            } catch (RuntimeException exception) {
                chunkErrors.put(entry.chunkId, exception.getMessage());
                chunk = null;
            }
            SavedChunkCodec.SavedChunkEntry saved = chunk == null ? null : chunk.entries().get(entry.slotInChunk);
            if (saved == null || !Objects.equals(entry.id, saved.id())) {
                loaded.put(entry.id, StoredItem.unavailable(entry.itemRegistryKey, chunkErrors.getOrDefault(entry.chunkId, "Saved item data is missing")));
                continue;
            }
            requests.add(new DecodeRequest(entry.id, new DecodeKey(saved.itemTag().copy(), Math.max(0, entry.dataVersion))));
        }
        loaded.putAll(this.decodeRequestsParallel(requests, registryAccess, generation));
        this.withItemCacheWrite(() -> {
            if (generation == this.decodedCacheGeneration.get()) {
                for (SavedIndexItemEntry entry : entries) {
                    if (entry == null) continue;
                    StoredItem item = loaded.get(entry.id);
                    if (item != null) this.itemCache.put(entry.id, item.copy(), StorageMemoryCache.itemBytes(entry.nbtBytes));
                }
            }
        });
        return loaded;
    }

    public long decodedCacheGeneration() {
        return this.decodedCacheGeneration.get();
    }

    public void retryUnavailableItems() {
        this.withChunkWrite(this.chunkCache::clear);
        this.invalidateDecodedItemCaches();
    }

    private long captureRegistryContext(RegistryAccess access) {
        return withLock(this.itemCacheLock.writeLock(), () -> {
            if (this.decodedRegistryAccess != access) {
                this.decodedRegistryAccess = access;
                this.invalidateDecodedItemCaches();
            }
            return this.decodedCacheGeneration.get();
        });
    }

    public void invalidateDecodedItemCaches() {
        this.withItemCacheWrite(() -> {
            this.decodedCacheGeneration.incrementAndGet();
            this.itemCache.clear();
            this.runtimeCaches.invalidateDecodedItems();
        });
        synchronized (this.prefetchStateLock) {
            this.prefetchGeneration++;
            this.lastPrefetchedPage = -1;
            this.lastPrefetchAt = 0L;
        }
    }

    private static Map<String, ItemStack> availableStacks(Map<String, StoredItem> items) {
        Map<String, ItemStack> stacks = new HashMap<>();
        items.forEach((id, item) -> {
            if (item.available()) stacks.put(id, item.preview().copy());
        });
        return stacks;
    }

    public CompletableFuture<CompoundTag> rawItemAsync(String itemId) {
        return this.readIndexAsync(() -> this.rawItem(this.findEntry(this.indexCache.items, itemId)));
    }

    public CompletableFuture<Path> exportRawItemAsync(String itemId) {
        return this.readIndexAsync(() -> {
            SavedIndexItemEntry entry = this.findEntry(this.indexCache.items, itemId);
            return this.backupItem(entry, this.rawItem(entry), "user_export");
        });
    }

    private CompoundTag rawItem(SavedIndexItemEntry entry) {
        if (entry == null || entry.chunkId == null || entry.chunkId.isBlank()) {
            throw new IllegalStateException("Saved item data is missing");
        }
        SavedChunkCodec.SavedChunkEntry item = this.readChunk(entry.chunkId).entries().get(entry.slotInChunk);
        if (item == null || !Objects.equals(item.id(), entry.id)) {
            throw new IllegalStateException("Saved item data is missing");
        }
        return item.itemTag().copy();
    }

    private Path backupItem(SavedIndexItemEntry entry, CompoundTag raw, String reason) {
        Path path = this.backupService.backup(new StorageItemBackupService.BackupEvent("item", reason, "storage", entry.page, entry.slotInPage + 1,
                entry.chunkId, entry.slotInChunk, entry.id, entry.dataVersion, StorageMetadataUtil.currentDataVersion(), "", "", -1, -1, ""), raw);
        if (path == null) throw new IllegalStateException("Could not back up the saved item");
        return path;
    }

    public CompletableFuture<ItemLocation> enqueueSaveRawRepair(String itemId, int dataVersion, CompoundTag original, CompoundTag edited, boolean replace) {
        return this.enqueueSaveRawRepair(itemId, dataVersion, original, edited, replace, RegistryAccess.EMPTY);
    }

    public CompletableFuture<ItemLocation> enqueueSaveRawRepair(String itemId, int dataVersion, CompoundTag original, CompoundTag edited, boolean replace,
            RegistryAccess registryAccess) {
        CompoundTag expected = original.copy();
        CompoundTag repair = edited.copy();
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            SavedIndexItemEntry source = this.findEntry(this.indexCache.items, itemId);
            CompoundTag current = this.rawItem(source);
            if (source.dataVersion != dataVersion || !current.equals(expected)) {
                throw new IllegalStateException("The stored item changed. Reopen it before saving.");
            }
            String registryKey = repair.getStringOr("id", "");
            int count = repair.getIntOr("count", 1);
            if (registryKey.isBlank() || count <= 0) {
                throw new IllegalArgumentException("An item needs an id and a positive count.");
            }
            SavedPageEntry page = this.pageById(this.indexCache, source.pageId);
            if (page == null) throw new IllegalStateException("Original storage page is missing.");
            int slot = replace ? source.slotInChunk : this.occupiedSlots(page).nextClearBit(0);
            if (!isValidSlot(slot)) {
                page = this.ensurePersistentPageByNumber(this.indexCache, this.maxKnownPage(this.indexCache) + 1);
                slot = 0;
            }
            if (replace) this.backupItem(source, current, "raw_repair_replace");
            long now = System.currentTimeMillis();
            SavedIndexItemEntry saved = copy(source);
            saved.id = replace ? source.id : UUID.randomUUID().toString();
            saved.pageId = page.id;
            saved.chunkId = page.chunkId;
            saved.page = page.order + 1;
            saved.slotInChunk = slot;
            saved.slotInPage = slot;
            saved.savedAt = replace ? source.savedAt : now;
            saved.updatedAt = now;
            saved.itemRegistryKey = registryKey;
            saved.stackCount = count;
            saved.nbtBytes = nbtByteSize(repair);
            updateContentHashes(saved, repair);
            this.updateSearchMetadata(saved, StorageItemDecoder.decode(repair, dataVersion, access, true).preview());
            SavedChunkCodec.SavedChunkData chunk = this.readChunk(page.chunkId);
            chunk.entries().put(slot, new SavedChunkCodec.SavedChunkEntry(saved.id, saved.savedAt, now, repair));
            this.writeChunk(chunk);
            if (replace) this.replaceEntry(this.indexCache.items, saved);
            else this.indexCache.items.add(saved);
            this.onPagesChanged();
            return new ItemLocation(saved.id, page.id, saved.page, slot);
        });
    }

    public StoredItem validateItem(String itemId, RegistryAccess access) {
        return this.withIndexRead(() -> {
            SavedIndexItemEntry entry = this.findEntry(this.indexCache.items, itemId);
            if (entry == null) return StoredItem.unavailable("minecraft:barrier", "Saved item no longer exists");
            try {
                return StorageItemDecoder.decode(this.rawItem(entry), entry.dataVersion, access, false);
            } catch (RuntimeException exception) {
                return StoredItem.unavailable(entry.itemRegistryKey, exception.getMessage());
            }
        });
    }

    public CompletableFuture<StoredItem> validateItemAsync(String itemId, RegistryAccess access) {
        RegistryAccess registries = access == null ? RegistryAccess.EMPTY : access;
        return this.readIndexAsync(() -> this.validateItem(itemId, registries));
    }

    private PageResult page(SavedIndexFileModel index, int requestedPage, StorageSortMode sortMode, boolean reverseSort) {
        if (sortMode != StorageSortMode.REGULAR) {
            return this.pagedResult(this.orderedEntries(index, "", new StorageSearchQuery(), sortMode, reverseSort), requestedPage, false);
        }

        int requested = Math.max(1, requestedPage);
        SavedPageEntry pageEntry = this.pageByNumberOrVirtual(index, requested);
        int maxPage = Math.max(requested, this.maxKnownPage(index));
        int page = pageEntry.order + 1;

        List<SavedIndexItemEntry> pageEntries = new ArrayList<>();
        for (SavedIndexItemEntry entry : index.items) {
            if (entry == null) {
                continue;
            }
            if (pageEntry.id.equals(entry.pageId)) {
                pageEntries.add(copy(entry));
            }
        }
        pageEntries.sort(Comparator.comparingInt((SavedIndexItemEntry entry) -> entry.slotInPage));
        return new PageResult(pageEntries, page, maxPage, false, index.items.size(), pageEntry.id, pageEntry.chunkId, pageEntry.name, pageEntry.namePlain);
    }

    private PageResult search(SavedIndexFileModel index, String rawQuery, StorageSearchQuery query, int requestedPage, StorageSortMode sortMode,
            boolean reverseSort) {
        List<SavedIndexItemEntry> matches = this.orderedEntries(index, rawQuery, query, sortMode, reverseSort);
        return this.pagedResult(matches, requestedPage, true);
    }

    private List<SavedIndexItemEntry> orderedEntries(SavedIndexFileModel index, String rawQuery, StorageSearchQuery query, StorageSortMode sortMode,
            boolean reverseSort) {
        if (this.resultCacheIndex != index) {
            this.resultCache.clear();
            this.resultCacheIndex = index;
        }
        ResultCacheKey key = new ResultCacheKey(rawQuery, sortMode, reverseSort);
        boolean cacheable = query.beforeDurationsMs.isEmpty() && query.afterDurationsMs.isEmpty();
        List<SavedIndexItemEntry> matches = cacheable ? this.resultCache.get(key) : null;
        if (matches == null) {
            matches = StorageSearchEngine.filterAndSortReferences(index.items, query, sortMode, reverseSort, System.currentTimeMillis());
            if (cacheable) this.resultCache.put(key, matches, 256L + rawQuery.length() * 2L + matches.size() * 16L);
        }
        return matches;
    }

    private record ResultCacheKey(String query, StorageSortMode mode, boolean reverse) {}

    public PageStats pageStats() {
        return this.withIndexRead(() -> this.pageStatsCache);
    }

    public List<PageInfo> listPages(int includePage) {
        return this.withIndexRead(() -> this.listPageSnapshot(includePage, this.decodedCacheGeneration.get()).pages());
    }

    private PageListSnapshot listPageSnapshot(int includePage, long generation) {
        int requestedPage = Math.max(1, includePage);
        int maxPage = Math.max(requestedPage, this.maxStoredPage(this.indexCache));
        Map<String, PageTotals> totals = new HashMap<>();
        for (SavedIndexItemEntry entry : this.indexCache.items) {
            if (entry != null) totals.computeIfAbsent(entry.pageId, ignored -> new PageTotals()).add(entry);
        }
        Map<Integer, PageInfo> pages = new TreeMap<>();
        PageTotals empty = new PageTotals();
        for (SavedPageEntry page : this.indexCache.pages) {
            if (page != null) pages.put(page.order, this.pageInfo(page, false, totals.getOrDefault(page.id, empty)));
        }
        int prefix = maxPage <= COMPLETE_PAGE_LIST_LIMIT ? maxPage : FIRST_PAGES_SHOWN;
        for (int order = 0; order < prefix; order++) {
            pages.computeIfAbsent(order, missing -> this.pageInfo(virtualPage(missing + 1), true, empty));
        }
        long end = Math.min((long) maxPage, (long) requestedPage + PAGE_WINDOW_RADIUS);
        for (int order = Math.max(prefix, requestedPage - PAGE_WINDOW_RADIUS - 1); order < end; order++) {
            pages.computeIfAbsent(order, missing -> this.pageInfo(virtualPage(missing + 1), true, empty));
        }
        return new PageListSnapshot(List.copyOf(pages.values()), maxPage, generation);
    }

    public CompletableFuture<List<PageInfo>> listPagesAsync(int includePage) {
        return CompletableFuture.supplyAsync(() -> {
            this.refreshExternalChanges();
            return this.listPages(includePage);
        }, this.readExecutor);
    }

    public record PageListSnapshot(List<PageInfo> pages, int totalPages, long generation) {}

    public CompletableFuture<Optional<PageListSnapshot>> refreshPageListAsync(int includePage, long knownGeneration) {
        return CompletableFuture.supplyAsync(() -> {
            this.refreshExternalChanges();
            return this.withIndexRead(() -> {
                long generation = this.decodedCacheGeneration.get();
                return generation == knownGeneration ? Optional.empty() : Optional.of(this.listPageSnapshot(includePage, generation));
            });
        }, this.readExecutor);
    }

    public CompletableFuture<PageInfo> enqueueCreatePage(String name) {
        String targetName = name == null ? "" : name.trim();
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            SavedPageEntry page = this.ensurePersistentPageByNumber(this.indexCache, this.maxStoredPage(this.indexCache) + 1);
            long now = System.currentTimeMillis();
            page.name = targetName;
            page.namePlain = targetName.isBlank() ? "" : TextComponentUtil.parseMarkup(targetName).getString();
            page.createdAt = now;
            page.updatedAt = now;
            this.onPagesChanged();
            return this.pageInfo(this.indexCache, page, false);
        });
    }

    public CompletableFuture<ItemStack> loadItemAtAsync(String pageId, int slotInPage, RegistryAccess registryAccess) {
        String targetPageId = pageId == null ? "" : pageId.trim();
        if (targetPageId.isBlank() || !isValidSlot(slotInPage)) {
            return CompletableFuture.completedFuture(ItemStack.EMPTY);
        }
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return CompletableFuture.supplyAsync(() -> {
            this.refreshExternalChanges();
            this.ensureIndexLoaded();
            String itemId = this.withIndexRead(() -> {
                SavedIndexItemEntry found = this.findEntryAtSlot(this.indexCache.items, targetPageId, slotInPage);
                return found == null ? null : found.id;
            });
            if (itemId == null) {
                return ItemStack.EMPTY;
            }
            StoredItem item = this.validateItem(itemId, access);
            if (!item.available()) throw new IllegalStateException(item.error());
            return item.preview().copy();
        }, this.readExecutor);
    }

    public CompletableFuture<Boolean> enqueueAddItem(String pageId, int slotInPage, ItemStack stack, RegistryAccess registryAccess) {
        String targetPageId = pageId == null ? "" : pageId.trim();
        ItemStack targetStack = stack == null ? ItemStack.EMPTY : stack.copy();
        if (targetPageId.isBlank() || !isValidSlot(slotInPage) || targetStack.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            SavedPageEntry page = this.pageById(this.indexCache, targetPageId);
            if (page == null || this.findEntryAtSlot(this.indexCache.items, targetPageId, slotInPage) != null) {
                return false;
            }
            this.applySlotMutations(page.order + 1, List.of(new SlotMutation(slotInPage, null, targetStack)), access);
            return true;
        });
    }

    public CompletableFuture<OptionalInt> enqueueAddToFirstEmptySlot(String pageId, ItemStack stack, RegistryAccess registryAccess) {
        String targetPageId = pageId == null ? "" : pageId.trim();
        ItemStack targetStack = stack == null ? ItemStack.EMPTY : stack.copy();
        if (targetPageId.isBlank() || targetStack.isEmpty()) {
            return CompletableFuture.completedFuture(OptionalInt.empty());
        }
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            SavedPageEntry page = this.pageById(this.indexCache, targetPageId);
            if (page == null) {
                return OptionalInt.empty();
            }
            int slot = this.occupiedSlots(page).nextClearBit(0);
            if (!isValidSlot(slot)) {
                return OptionalInt.of(-1);
            }
            this.applySlotMutations(page.order + 1, List.of(new SlotMutation(slot, null, targetStack)), access);
            return OptionalInt.of(slot);
        });
    }

    public CompletableFuture<Boolean> enqueueDeletePage(String pageId) {
        String targetPageId = pageId == null ? "" : pageId.trim();
        if (targetPageId.isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            SavedPageEntry page = this.pageById(this.indexCache, targetPageId);
            return page != null && this.deletePage(page, page.order);
        });
    }

    public CompletableFuture<Optional<DuplicateItem>> findDuplicateItemAsync(ItemStack stack, RegistryAccess access) {
        ItemStack copy = stack == null ? ItemStack.EMPTY : stack.copy();
        if (copy.isEmpty()) return CompletableFuture.completedFuture(Optional.empty());
        RegistryAccess registries = access == null ? RegistryAccess.EMPTY : access;
        CompletableFuture<Void> pending;
        synchronized (this.writeQueueLock) {
            pending = this.writeQueue;
        }
        return pending.handle((ignored, failure) -> null).thenApplyAsync(ignored -> this.foundation.transaction(() -> {
            SavedIndexFileModel index = this.foundation.loadSavedIndex();
            Map<String, SavedChunkCodec.SavedChunkData> chunks = new HashMap<>();
            return findDuplicateItem(index, this.encodeItemTag(copy, registries),
                    chunkId -> chunks.computeIfAbsent(chunkId, id -> SavedChunkCodec.fromTag(this.foundation.readSavedChunk(id), id)));
        }), this.readExecutor);
    }

    public CompletableFuture<UniqueStoreResult> enqueueAddIfAbsent(String pageId, ItemStack stack, RegistryAccess access) {
        ItemStack copy = stack == null ? ItemStack.EMPTY : stack.copy();
        if (copy.isEmpty()) return CompletableFuture.completedFuture(new UniqueStoreResult(UniqueStoreStatus.INVALID_ITEM, -1, null));
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            SavedPageEntry page = this.pageById(this.indexCache, pageId);
            if (page == null) return new UniqueStoreResult(UniqueStoreStatus.PAGE_NOT_FOUND, -1, null);
            var duplicate = this.findDuplicateItem(this.encodeItemTag(copy, access));
            if (duplicate.isPresent()) return new UniqueStoreResult(UniqueStoreStatus.DUPLICATE, -1, duplicate.get());
            int slot = this.occupiedSlots(page).nextClearBit(0);
            if (!isValidSlot(slot)) return new UniqueStoreResult(UniqueStoreStatus.PAGE_FULL, -1, null);
            this.applySlotMutations(page.order + 1, List.of(new SlotMutation(slot, null, copy)), access);
            return new UniqueStoreResult(UniqueStoreStatus.SAVED, slot, null);
        });
    }

    private Optional<DuplicateItem> findDuplicateItem(CompoundTag target) {
        if (this.duplicateLookup == null) this.duplicateLookup = new DuplicateLookup(this.indexCache);
        return findDuplicateItem(this.duplicateLookup.items, target, this::readChunk);
    }

    private static Optional<DuplicateItem> findDuplicateItem(SavedIndexFileModel index, CompoundTag target,
            Function<String, SavedChunkCodec.SavedChunkData> readChunk) {
        return findDuplicateItem(new DuplicateLookup(index).items, target, readChunk);
    }

    private static Optional<DuplicateItem> findDuplicateItem(Map<String, List<SavedIndexItemEntry>> hashes, CompoundTag target,
            Function<String, SavedChunkCodec.SavedChunkData> readChunk) {
        int dataVersion = StorageMetadataUtil.currentDataVersion();
        String hash = SavedItemContentHash.hash(target, dataVersion, true);
        for (SavedIndexItemEntry entry : hashes.getOrDefault(hash, List.of())) {
            if (entry == null || entry.dataVersion != dataVersion) continue;
            var stored = readChunk.apply(entry.chunkId).entries().get(entry.slotInChunk);
            if (stored != null && Objects.equals(stored.id(), entry.id) && stored.itemTag().equals(target)) {
                return Optional.of(new DuplicateItem(entry.pageId, entry.page, entry.slotInPage, entry.id));
            }
        }
        return Optional.empty();
    }

    private Optional<PageInfo> findDuplicatePage(List<ExternalItemImport> items, RegistryAccess access, DuplicateLookup lookup) {
        Map<Integer, DecodeKey> target = new HashMap<>();
        for (ExternalItemImport item : items) {
            target.put(item.slotInPage(),
                    new DecodeKey(item.itemTag() == null ? this.encodeItemTag(item.stack(), access) : item.itemTag(), importDataVersion(item)));
        }
        String hash = pageHash(target);
        for (SavedPageEntry page : lookup.pages.getOrDefault(hash, List.of())) {
            Map<Integer, DecodeKey> candidate = new HashMap<>();
            boolean complete = true;
            for (SavedIndexItemEntry entry : lookup.pageItems.getOrDefault(page.id, List.of())) {
                var stored = this.readChunk(entry.chunkId).entries().get(entry.slotInChunk);
                if (stored == null || !Objects.equals(stored.id(), entry.id)) {
                    complete = false;
                    break;
                }
                candidate.put(entry.slotInPage, new DecodeKey(stored.itemTag(), entry.dataVersion));
            }
            if (complete && candidate.equals(target)) {
                return Optional.of(this.pageInfo(this.indexCache, page, false));
            }
        }
        return Optional.empty();
    }

    private static int importDataVersion(ExternalItemImport item) {
        return item.itemTag() == null || (item.dataVersion() <= 0 && !item.stack().isEmpty())
                ? StorageMetadataUtil.currentDataVersion()
                : Math.max(0, item.dataVersion());
    }

    private static void updateContentHashes(SavedIndexItemEntry entry, CompoundTag item) {
        entry.contentHash = SavedItemContentHash.hash(item, entry.dataVersion, true);
        entry.contentHashWithoutCount = SavedItemContentHash.hash(item, entry.dataVersion, false);
    }

    private static String pageHash(Map<Integer, DecodeKey> items) {
        StringBuilder hash = new StringBuilder();
        items.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> hash.append(entry.getKey()).append(':')
                .append(SavedItemContentHash.hash(entry.getValue().itemTag(), entry.getValue().dataVersion(), true)).append(';'));
        return hash.toString();
    }

    private static final class DuplicateLookup {
        private final Map<String, List<SavedIndexItemEntry>> items = new HashMap<>();
        private final Map<String, List<SavedIndexItemEntry>> itemsWithoutCount = new HashMap<>();
        private final Map<String, List<SavedIndexItemEntry>> pageItems = new HashMap<>();
        private final Map<String, List<SavedPageEntry>> pages = new HashMap<>();

        private DuplicateLookup(SavedIndexFileModel index) {
            for (SavedIndexItemEntry entry : index.items) {
                if (entry == null) continue;
                this.items.computeIfAbsent(entry.contentHash, ignored -> new ArrayList<>()).add(entry);
                this.itemsWithoutCount.computeIfAbsent(entry.contentHashWithoutCount, ignored -> new ArrayList<>()).add(entry);
                this.pageItems.computeIfAbsent(entry.pageId, ignored -> new ArrayList<>()).add(entry);
            }
            for (SavedPageEntry page : index.pages)
                this.addPage(page);
        }

        private void addPage(SavedPageEntry page) {
            if (page == null) return;
            StringBuilder hash = new StringBuilder();
            this.pageItems.getOrDefault(page.id, List.of()).stream().sorted(Comparator.comparingInt(entry -> entry.slotInPage))
                    .forEach(entry -> hash.append(entry.slotInPage).append(':').append(entry.contentHash).append(';'));
            this.pages.computeIfAbsent(hash.toString(), ignored -> new ArrayList<>()).add(page);
        }

        private void addImportedPage(SavedPageEntry page, List<SavedIndexItemEntry> entries) {
            this.pageItems.put(page.id, entries);
            for (SavedIndexItemEntry entry : entries) {
                this.items.computeIfAbsent(entry.contentHash, ignored -> new ArrayList<>()).add(entry);
                this.itemsWithoutCount.computeIfAbsent(entry.contentHashWithoutCount, ignored -> new ArrayList<>()).add(entry);
            }
            this.addPage(page);
        }
    }

    public CompletableFuture<Integer> firstEmptySlotAsync(String pageId) {
        String targetPageId = pageId == null ? "" : pageId.trim();
        if (targetPageId.isBlank()) {
            return CompletableFuture.completedFuture(-1);
        }
        return this.readIndexAsync(() -> {
            int pageIndex = pageIndexById(this.indexCache, targetPageId);
            if (pageIndex < 0) {
                return -1;
            }
            SavedPageEntry page = this.indexCache.pages.get(pageIndex);
            BitSet occupied = this.occupiedSlots(page);
            for (Map.Entry<Integer, SlotMutation> pending : this.pendingMutationsForPage(page.order + 1).entrySet()) {
                if (pending.getValue().targetStack().isEmpty()) {
                    occupied.clear(pending.getKey());
                } else {
                    occupied.set(pending.getKey());
                }
            }
            int slot = occupied.nextClearBit(0);
            return slot < StorageConstants.PAGE_SIZE ? slot : -1;
        });
    }

    public CompletableFuture<Optional<ItemLocation>> findItemLocationAsync(String itemId) {
        if (itemId == null || itemId.isBlank()) return CompletableFuture.completedFuture(Optional.empty());
        return this.findItemLocation(entry -> itemId.equals(entry.id));
    }

    public CompletableFuture<Optional<ItemLocation>> findSlotLocationAsync(String pageId, int slot) {
        if (pageId == null || pageId.isBlank() || slot < 0 || slot >= StorageConstants.PAGE_SIZE) return CompletableFuture.completedFuture(Optional.empty());
        return this.findItemLocation(entry -> pageId.equals(entry.pageId) && entry.slotInPage == slot);
    }

    private CompletableFuture<Optional<ItemLocation>> findItemLocation(Predicate<SavedIndexItemEntry> matches) {
        return this.readIndexAsync(() -> {
            for (SavedIndexItemEntry entry : this.indexCache.items) {
                if (!matches.test(entry)) continue;
                SavedPageEntry page = this.pageById(this.indexCache, entry.pageId);
                if (page != null) return Optional.of(new ItemLocation(entry.id, page.id, page.order + 1, entry.slotInPage));
            }
            return Optional.empty();
        });
    }

    public record ItemLocation(String itemId, String pageId, int pageNumber, int slot) {}

    public CompletableFuture<Optional<PageSummary>> findPageByNumberAsync(int pageNumber) {
        if (pageNumber < 1) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return this.findPageAsync(page -> page.order + 1 == pageNumber);
    }

    public CompletableFuture<Optional<PageSummary>> findPageByIdAsync(String pageId) {
        String targetPageId = pageId == null ? "" : pageId.trim();
        if (targetPageId.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return this.findPageAsync(page -> targetPageId.equals(page.id));
    }

    public CompletableFuture<List<PageSummary>> searchPagesAsync(String query) {
        String normalized = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return this.readIndexAsync(() -> {
            List<PageSummary> matches = new ArrayList<>();
            for (SavedPageEntry page : this.indexCache.pages) {
                if (page == null) {
                    continue;
                }
                String searchable = (page.name + " " + page.namePlain).toLowerCase(Locale.ROOT);
                if (normalized.isBlank() || searchable.contains(normalized)) {
                    matches.add(this.pageSummary(page));
                }
            }
            return List.copyOf(matches);
        });
    }

    public void enqueueRenamePage(String pageId, int pageNumber, String name) {
        String targetPageId = pageId == null ? "" : pageId;
        String targetName = name == null || name.isBlank() ? "" : name.trim();
        this.enqueueWrite(() -> {
            this.ensureIndexLoaded();
            SavedPageEntry page = this.pageById(this.indexCache, targetPageId);
            if (page == null && targetName.isBlank()) {
                return;
            }
            if (page != null && targetName.isBlank() && this.isPlaceholderPage(this.indexCache, page)) {
                String emptyPageId = page.id;
                this.deleteEmptyChunk(page.chunkId);
                this.indexCache.pages.removeIf(candidate -> candidate != null && emptyPageId.equals(candidate.id));
                this.syncPageMetadata(this.indexCache);
                this.markIndexDirty();
                this.runtimeCaches.invalidateHotPageCache();
                return;
            }
            if (page == null) {
                if (!targetPageId.equals("virtual-page-" + Math.max(1, pageNumber)) || this.pageByNumber(this.indexCache, pageNumber) != null) {
                    throw new IllegalStateException("The storage page changed; reload before renaming it.");
                }
                page = this.ensurePersistentPageByNumber(this.indexCache, pageNumber);
            }
            long now = System.currentTimeMillis();
            if (page.createdAt <= 0L) {
                page.createdAt = now;
            }
            page.name = targetName;
            page.namePlain = targetName.isBlank() ? "" : TextComponentUtil.parseMarkup(targetName).getString();
            page.updatedAt = now;
            this.syncPageMetadata(this.indexCache);
            this.markIndexDirty();
            this.runtimeCaches.invalidateHotPageCache();
        });
    }

    public int nextEmptyPageNumber(int includePage) {
        return this.withIndexRead(() -> Math.max(Math.max(1, includePage), this.maxStoredPage(this.indexCache)) + 1);
    }

    public CompletableFuture<Integer> nextEmptyPageNumberAsync(int includePage) {
        return CompletableFuture.supplyAsync(() -> {
            this.refreshExternalChanges();
            return this.nextEmptyPageNumber(includePage);
        }, this.readExecutor);
    }

    public CompletableFuture<Integer> enqueueRemoveEmptyPages() {
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            Map<String, Boolean> occupied = new HashMap<>();
            for (SavedIndexItemEntry entry : this.indexCache.items) {
                if (entry != null && entry.pageId != null && !entry.pageId.isBlank()) {
                    occupied.put(entry.pageId, true);
                }
            }
            int before = this.indexCache.pages.size();
            for (SavedPageEntry page : this.indexCache.pages) {
                if (page != null && !occupied.containsKey(page.id)) {
                    this.createRecoveryBackup(page, "Removed empty page");
                    this.deleteEmptyChunk(page.chunkId);
                }
            }
            this.indexCache.pages.removeIf(page -> page == null || !occupied.containsKey(page.id));
            this.indexCache.pages.sort(Comparator.comparingInt(page -> page.order));
            boolean shifted = false;
            for (int index = 0; index < this.indexCache.pages.size(); index++) {
                SavedPageEntry page = this.indexCache.pages.get(index);
                if (page.order != index) {
                    page.order = index;
                    shifted = true;
                }
            }
            int removed = before - this.indexCache.pages.size();
            this.cleanupOrphanEmptyChunks();
            if (removed > 0 || shifted) this.onPagesChanged();
            return removed;
        });
    }

    public CompletableFuture<Integer> enqueueDuplicatePage(int pageNumber) {
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            return this.duplicatePage(this.pageByNumber(this.indexCache, pageNumber));
        });
    }

    public CompletableFuture<Integer> enqueueDuplicatePage(String pageId) {
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            return this.duplicatePage(this.requirePage(pageId));
        });
    }

    private int duplicatePage(@Nullable SavedPageEntry sourcePage) {
        if (sourcePage == null || this.isPlaceholderPage(this.indexCache, sourcePage)) {
            return -1;
        }
        SavedPageEntry targetPage = this.ensurePersistentPageByNumber(this.indexCache, this.maxKnownPage(this.indexCache) + 1);
        long now = System.currentTimeMillis();
        targetPage.name = sourcePage.name;
        targetPage.namePlain = sourcePage.namePlain;
        targetPage.createdAt = now;
        targetPage.updatedAt = now;

        SavedChunkCodec.SavedChunkData targetChunk = new SavedChunkCodec.SavedChunkData(targetPage.chunkId, new HashMap<>());
        for (SavedIndexItemEntry entry : new ArrayList<>(this.indexCache.items)) {
            if (entry == null || !sourcePage.id.equals(entry.pageId)) {
                continue;
            }
            int slot = clampSlot(entry.slotInPage);
            String id = UUID.randomUUID().toString();
            targetChunk.entries().put(slot, new SavedChunkCodec.SavedChunkEntry(id, now, now, this.rawItem(entry)));
            SavedIndexItemEntry copied = copy(entry);
            copied.id = id;
            copied.pageId = targetPage.id;
            copied.chunkId = targetPage.chunkId;
            copied.page = targetPage.order + 1;
            copied.slotInChunk = slot;
            copied.slotInPage = slot;
            copied.savedAt = now;
            copied.updatedAt = now;
            copied.pageNamePlain = targetPage.namePlain;
            this.indexCache.items.add(copied);
        }
        this.writeChunk(targetChunk);
        this.onPagesChanged();
        return targetPage.order + 1;

    }

    public CompletableFuture<Path> enqueueBackupPage(int pageNumber) {
        return this.enqueueWriteResult(() -> this.backupPageSnapshot(pageNumber, "storage_page_manual_backup", "Manually backed up by user"));
    }

    public CompletableFuture<Path> enqueueBackupPage(String pageId) {
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            return this.backupPageSnapshot(this.requirePage(pageId), "storage_page_manual_backup", "Manually backed up by user");
        });
    }

    public CompletableFuture<PageSnapshot> snapshotPageAsync(String pageId, RegistryAccess registryAccess) {
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return CompletableFuture.supplyAsync(() -> {
            this.refreshExternalChanges();
            return this.withIndexWrite(() -> {
                this.ensureIndexLoaded();
                SavedPageEntry page = this.requirePage(pageId);
                long generation = this.captureRegistryContext(access);
                return this.loadSnapshot(page.order + 1, "", StorageSortMode.REGULAR, false, access, generation);
            });
        }, this.readExecutor);
    }

    private SavedPageEntry requirePage(String pageId) {
        SavedPageEntry page = this.pageById(this.indexCache, pageId);
        if (page == null) throw new IllegalStateException("The storage page no longer exists; reload the page list.");
        return page;
    }

    public CompletableFuture<Path> enqueueRecoverCarriedItem(ItemStack stack, RegistryAccess access) {
        if (stack == null || stack.isEmpty()) return CompletableFuture.completedFuture(null);
        String id = UUID.randomUUID().toString();
        CarriedRecovery recovery = new CarriedRecovery(stack.copy(), access == null ? RegistryAccess.EMPTY : access);
        this.carriedRecoveries.put(id, recovery);
        return this.queueCarriedRecovery(id, recovery);
    }

    private CompletableFuture<Path> queueCarriedRecovery(String id, CarriedRecovery recovery) {
        synchronized (recovery) {
            if (recovery.future != null && !recovery.future.isDone()) return recovery.future;
            recovery.future = this.enqueueQueueTask(() -> this.saveCarriedRecovery(id, recovery));
            recovery.future.whenComplete((path, failure) -> {
                if (failure == null) this.carriedRecoveries.remove(id, recovery);
                else LOGGER.error("[Item Editor] Kept unsaved cursor recovery in memory for retry", failure);
            });
            return recovery.future;
        }
    }

    private Path saveCarriedRecovery(String id, CarriedRecovery recovery) {
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", 1);
        root.putString("backupType", "storage_page");
        root.putString("note", "Recovered cursor item after storage closed");
        root.putInt("dataVersion", StorageMetadataUtil.currentDataVersion());
        root.putLong("backupAt", System.currentTimeMillis());
        CompoundTag page = new CompoundTag();
        page.putString("name", "Recovered cursor item");
        page.putString("namePlain", "Recovered cursor item");
        root.put("page", page);
        CompoundTag item = new CompoundTag();
        item.putInt("slotInPage", 0);
        item.putInt("dataVersion", StorageMetadataUtil.currentDataVersion());
        item.put("item", this.encodeItemTag(recovery.stack, recovery.registries));
        ListTag items = new ListTag();
        items.add(item);
        root.put("items", items);
        Path destination = this.recoveryDirectory().resolve(id + ".nbt");
        AtomicFileUtil.writeNbt(destination, root);
        try {
            if (!root.equals(AtomicFileUtil.readNbtStrict(destination))) throw new IOException("Cursor recovery verification failed");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        StorageRecoveryCatalog.write(destination, root);
        return destination;
    }

    private static final class CarriedRecovery {
        private final ItemStack stack;
        private final RegistryAccess registries;
        private CompletableFuture<Path> future;

        private CarriedRecovery(ItemStack stack, RegistryAccess registries) {
            this.stack = stack;
            this.registries = registries;
        }
    }

    public CompletableFuture<List<RecoveryBackup>> listRecoveryBackupsAsync() {
        return CompletableFuture.supplyAsync(() -> {
            Path directory = this.recoveryDirectory();
            if (!Files.isDirectory(directory)) return List.of();
            try (var files = Files.list(directory)) {
                List<RecoveryBackup> backups = new ArrayList<>();
                files.filter(path -> path.getFileName().toString().matches("[a-f0-9-]+\\.nbt")).forEach(path -> {
                    try {
                        RecoveryBackup backup = StorageRecoveryCatalog.read(path);
                        if (backup != null) backups.add(backup);
                    } catch (IOException | RuntimeException failure) {
                        LOGGER.warn("[Item Editor] Cannot read recovery backup '{}'", path, failure);
                    }
                });
                backups.sort(Comparator.comparingLong(RecoveryBackup::createdAt).reversed().thenComparing(RecoveryBackup::id));
                return List.copyOf(backups);
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }, this.readExecutor);
    }

    public CompletableFuture<Void> deleteRecoveryBackupAsync(String id) {
        return CompletableFuture.runAsync(() -> {
            if (id == null || !id.matches("[a-f0-9-]+\\.nbt")) throw new IllegalArgumentException("Invalid recovery backup identifier");
            Path backup = this.recoveryDirectory().resolve(id);
            try {
                Files.deleteIfExists(backup);
                for (Path extra : List.of(backup.resolveSibling(id + ".bak"), StorageRecoveryCatalog.metadataPath(backup),
                        StorageRecoveryCatalog.metadataPath(backup).resolveSibling(id + ".meta.nbt.bak"))) {
                    try {
                        Files.deleteIfExists(extra);
                    } catch (IOException failure) {
                        LOGGER.warn("[Item Editor] Could not remove backup metadata '{}'", extra, failure);
                    }
                }
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }, this.readExecutor);
    }

    public CompletableFuture<StorageImportResult> enqueueRestoreBackup(String id, RegistryAccess registryAccess) {
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return CompletableFuture.supplyAsync(() -> {
            if (id == null || !id.matches("[a-f0-9-]+\\.nbt")) throw new IllegalArgumentException("Invalid recovery backup identifier");
            try {
                CompoundTag root = AtomicFileUtil.readNbtStrict(this.recoveryDirectory().resolve(id));
                if (!root.getStringOr("backupType", "").equals("storage_page")) throw new IllegalArgumentException("Not a storage page backup");
                List<ExternalItemImport> items = new ArrayList<>();
                for (Tag tag : root.getListOrEmpty("items")) {
                    if (!(tag instanceof CompoundTag entry) || !(entry.get("item") instanceof CompoundTag raw)) {
                        throw new IllegalArgumentException("Recovery backup contains invalid item data");
                    }
                    int version = entry.getIntOr("dataVersion", 0);
                    if (version <= 0) throw new IllegalArgumentException("Recovery backup item has no known data version");
                    StoredItem decoded = StorageItemDecoder.decode(raw, version, access, false);
                    items.add(new ExternalItemImport(entry.getIntOr("slotInPage", -1), decoded.available() ? decoded.preview() : ItemStack.EMPTY, raw.copy(),
                            version));
                }
                return new ExternalPageImport(root.getCompoundOrEmpty("page").getStringOr("name", ""), List.copyOf(items));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }, this.readExecutor).thenCompose(page -> this.enqueueImportPages(List.of(page), access, null, true, false));
    }

    private Path recoveryDirectory() {
        return this.foundation.paths().storageBackupsDirectory().resolve("recovery");
    }

    private Path createRecoveryBackup(SavedPageEntry page, String reason) {
        CompoundTag snapshot = this.pageBackupTag(this.indexCache, page, reason);
        Path path = this.recoveryDirectory().resolve(UUID.randomUUID() + ".nbt");
        AtomicFileUtil.writeNbt(path, snapshot);
        try {
            if (!snapshot.equals(AtomicFileUtil.readNbtStrict(path))) throw new IOException("Recovery backup verification failed");
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot verify recovery backup; original items were kept", exception);
        }
        StorageRecoveryCatalog.write(path, snapshot);
        return path;
    }

    public CompletableFuture<MaintenanceResult> enqueueUpgradeStorage(RegistryAccess registryAccess, Consumer<MaintenanceProgress> progress,
            BooleanSupplier cancelled) {
        RegistryAccess requested = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return this.enqueueQueueTask(() -> {
            if (isCancelled(cancelled)) return new MaintenanceResult(0, 0, null, true);
            RegistryAccess access = requested == RegistryAccess.EMPTY ? VanillaStorageRegistries.load().join() : requested;
            return this.runStorageWrite(() -> this.upgradeStorage(access, progress, cancelled));
        });
    }

    private MaintenanceResult upgradeStorage(RegistryAccess access, Consumer<MaintenanceProgress> progress, BooleanSupplier cancelled) {
        this.ensureIndexLoaded();
        if (isCancelled(cancelled)) return new MaintenanceResult(0, 0, null, true);
        int current = StorageMetadataUtil.currentDataVersion();
        boolean needsUpgrade = this.indexCache.items.stream().anyMatch(entry -> entry != null && entry.dataVersion > 0 && entry.dataVersion < current);
        if (!needsUpgrade) return new MaintenanceResult(0, 0, null, false);
        emitMaintenanceProgress(progress, "backup", 0, this.indexCache.items.size(), 0);
        Path backup = this.foundation.backupSavedStorage("before-upgrade");
        Set<String> upgradePages = new HashSet<>();
        for (SavedIndexItemEntry entry : this.indexCache.items) {
            if (entry != null && entry.dataVersion > 0 && entry.dataVersion < current) upgradePages.add(entry.pageId);
        }
        for (SavedPageEntry page : this.indexCache.pages) {
            if (isCancelled(cancelled)) return new MaintenanceResult(0, 0, backup, true);
            if (upgradePages.contains(page.id)) this.createRecoveryBackup(page, "Before storage upgrade");
        }
        int changed = 0;
        int skipped = 0;
        Map<String, SavedChunkCodec.SavedChunkData> changedChunks = new LinkedHashMap<>();
        int total = this.indexCache.items.size();
        for (int position = 0; position < total; position++) {
            if (isCancelled(cancelled)) break;
            SavedIndexItemEntry entry = this.indexCache.items.get(position);
            emitMaintenanceProgress(progress, "upgrade", position + 1, total, changed);
            if (entry != null && entry.dataVersion == current) continue;
            if (entry == null || entry.dataVersion <= 0 || entry.dataVersion > current) {
                skipped++;
                continue;
            }
            try {
                SavedChunkCodec.SavedChunkData chunk = changedChunks.computeIfAbsent(entry.chunkId, this::readChunk);
                SavedChunkCodec.SavedChunkEntry stored = chunk.entries().get(entry.slotInChunk);
                if (stored == null || !entry.id.equals(stored.id())) throw new IllegalStateException("Saved item data is missing");
                CompoundTag original = stored.itemTag();
                Tag migrated = DataFixers.getDataFixer()
                        .update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, original.copy()), entry.dataVersion, current).getValue();
                if (!(migrated instanceof CompoundTag upgraded)) {
                    skipped++;
                    continue;
                }
                StoredItem decoded = StorageItemDecoder.decode(upgraded, current, access, false);
                if (!decoded.available()) {
                    skipped++;
                    continue;
                }
                long now = System.currentTimeMillis();
                SavedIndexItemEntry replacement = copy(entry);
                replacement.dataVersion = current;
                replacement.minecraftVersion = StorageMetadataUtil.currentMinecraftVersion();
                replacement.updatedAt = now;
                replacement.nbtBytes = nbtByteSize(upgraded);
                replacement.itemRegistryKey = upgraded.getStringOr("id", entry.itemRegistryKey);
                replacement.stackCount = Math.max(1, decoded.preview().getCount());
                updateSearchMetadata(replacement, decoded.preview());
                updateContentHashes(replacement, upgraded);
                chunk.entries().put(entry.slotInChunk, new SavedChunkCodec.SavedChunkEntry(entry.id, entry.savedAt, now, upgraded.copy()));
                this.indexCache.items.set(position, replacement);
                changed++;
            } catch (RuntimeException failure) {
                skipped++;
                LOGGER.warn("[Item Editor] Kept original item '{}' after migration failed", entry.id, failure);
            }
        }
        if (changed > 0) changedChunks.values().forEach(this::writeChunk);
        if (changed > 0) this.onPagesChanged();
        return new MaintenanceResult(changed, skipped, backup, isCancelled(cancelled));

    }

    public CompletableFuture<MaintenanceResult> enqueueRebuildIndex(Consumer<MaintenanceProgress> progress, BooleanSupplier cancelled) {
        return this.enqueueWriteResult(() -> {
            if (isCancelled(cancelled)) return new MaintenanceResult(0, 0, null, true);
            emitMaintenanceProgress(progress, "rebuild", 0, 1, 0);
            this.indexCache = this.foundation.rebuildSavedIndex();
            this.syncPageMetadata(this.indexCache);
            this.rebuildPageStats(this.indexCache.items);
            this.duplicateLookup = null;
            emitMaintenanceProgress(progress, "rebuild", 1, 1, this.indexCache.items.size());
            return new MaintenanceResult(this.indexCache.items.size(), 0, this.foundation.lastRebuildBackup(), false);
        }, true);
    }

    private static boolean isCancelled(BooleanSupplier cancelled) {
        return cancelled != null && cancelled.getAsBoolean();
    }

    private static void emitMaintenanceProgress(Consumer<MaintenanceProgress> progress, String phase, int current, int total, int items) {
        if (progress != null) progress.accept(new MaintenanceProgress(phase, current, total, items));
    }

    public CompletableFuture<StorageImportResult> enqueueImportPages(List<ExternalPageImport> pages, RegistryAccess registryAccess,
            Consumer<StorageImportProgress> progress) {
        return this.enqueueImportPages(pages, registryAccess, progress, false);
    }

    public CompletableFuture<StorageImportResult> enqueueImportPages(List<ExternalPageImport> pages, RegistryAccess registryAccess,
            Consumer<StorageImportProgress> progress, boolean includeEmptyPages) {
        return this.enqueueImportPages(pages, registryAccess, progress, includeEmptyPages, false);
    }

    public CompletableFuture<StorageImportResult> enqueueImportPages(List<ExternalPageImport> pages, RegistryAccess registryAccess,
            Consumer<StorageImportProgress> progress, boolean includeEmptyPages, boolean skipDuplicates) {
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        try {
            StorageNbtSizeUtil.ImportBudget budget = new StorageNbtSizeUtil.ImportBudget();
            if (pages != null) {
                for (ExternalPageImport page : pages) {
                    if (page == null) continue;
                    budget.addPage();
                    if (page.name() != null) budget.addMetadataBytes(4L * page.name().length());
                    if (page.items() == null) continue;
                    for (ExternalItemImport item : page.items()) {
                        if (item == null) continue;
                        budget.addItem();
                        if (item.itemTag() != null) budget.addNbt(item.itemTag());
                        else if (!item.stack().isEmpty()) budget.addNbt(this.encodeItemTag(item.stack(), access));
                    }
                }
            }
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        List<ExternalPageImport> imports = pages == null
                ? List.of()
                : pages.stream().filter(Objects::nonNull)
                        .map(page -> new ExternalPageImport(page.name(),
                                page.items() == null
                                        ? List.of()
                                        : page.items().stream().filter(Objects::nonNull).map(item -> new ExternalItemImport(item.slotInPage(),
                                                item.stack().copy(), item.itemTag() == null ? null : item.itemTag().copy(), item.dataVersion())).toList()))
                        .toList();
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            int importedPages = 0;
            int importedItems = 0;
            List<PageInfo> duplicates = new ArrayList<>();
            List<String> createdPageIds = new ArrayList<>();
            DuplicateLookup lookup = skipDuplicates ? new DuplicateLookup(this.indexCache) : null;
            int nextPageNumber = this.maxStoredPage(this.indexCache) + 1;
            long now = System.currentTimeMillis();
            for (int importIndex = 0; importIndex < imports.size(); importIndex++) {
                ExternalPageImport pageImport = imports.get(importIndex);
                emitImportProgress(progress, "save_page", importIndex + 1, imports.size(), importedItems);
                List<ExternalItemImport> items = pageImport.items().stream().filter(ExternalItemImport::isPresent).toList();
                if (items.isEmpty() && !includeEmptyPages) {
                    continue;
                }
                Set<Integer> slots = new HashSet<>();
                for (ExternalItemImport item : items) {
                    if (!isValidSlot(item.slotInPage()) || !slots.add(item.slotInPage())) {
                        throw new IllegalArgumentException("Invalid or duplicate imported slot: " + item.slotInPage());
                    }
                    if (item.itemTag() != null && item.dataVersion() <= 0 && item.stack().isEmpty()) {
                        throw new IllegalArgumentException("Imported raw item has no known data version");
                    }
                }
                if (skipDuplicates) {
                    var duplicate = this.findDuplicatePage(items, access, lookup);
                    if (duplicate.isPresent()) {
                        duplicates.add(duplicate.get());
                        continue;
                    }
                }
                SavedPageEntry page = this.ensurePersistentPageByNumber(this.indexCache, nextPageNumber++);
                page.name = pageImport.name() == null ? "" : pageImport.name().trim();
                page.namePlain = page.name.isBlank() ? "" : TextComponentUtil.parseMarkup(page.name).getString();
                page.createdAt = now;
                page.updatedAt = now;
                SavedChunkCodec.SavedChunkData chunk = new SavedChunkCodec.SavedChunkData(page.chunkId, new HashMap<>());
                List<SavedIndexItemEntry> importedEntries = new ArrayList<>();
                for (ExternalItemImport item : items) {
                    if (importedItems % 18 == 0) {
                        emitImportProgress(progress, "save_items", importIndex + 1, imports.size(), importedItems);
                    }
                    int slot = clampSlot(item.slotInPage());
                    ItemStack stack = item.stack().copy();
                    CompoundTag itemTag = item.itemTag() == null ? this.encodeItemTag(stack, access) : item.itemTag().copy();
                    String id = UUID.randomUUID().toString();
                    chunk.entries().put(slot, new SavedChunkCodec.SavedChunkEntry(id, now, now, itemTag.copy()));
                    SavedIndexItemEntry entry = buildEntry(id, page, slot, now, now, stack, nbtByteSize(itemTag));
                    entry.dataVersion = importDataVersion(item);
                    if (stack.isEmpty()) {
                        entry.itemRegistryKey = itemTag.getStringOr("id", "");
                        entry.stackCount = itemTag.getIntOr("count", itemTag.getIntOr("Count", 1));
                        StoredItem preview = StorageItemDecoder.decode(itemTag, entry.dataVersion, access, true);
                        updateSearchMetadata(entry, preview.preview());
                    }
                    updateContentHashes(entry, itemTag);
                    this.indexCache.items.add(entry);
                    importedEntries.add(entry);
                    this.onIndexEntryAdded(entry);
                    importedItems++;
                }
                this.writeChunk(chunk);
                if (lookup != null) lookup.addImportedPage(page, importedEntries);
                importedPages++;
                createdPageIds.add(page.id);
            }
            if (importedPages > 0) {
                emitImportProgress(progress, "finalize", importedPages, imports.size(), importedItems);
                this.onPagesChanged();
            }
            return new StorageImportResult(importedPages, importedItems, List.copyOf(duplicates), List.copyOf(createdPageIds));
        });
    }

    private static void emitImportProgress(Consumer<StorageImportProgress> progress, String phase, int current, int total, int items) {
        if (progress != null) {
            progress.accept(new StorageImportProgress(phase, current, total, items));
        }
    }

    public void enqueueMovePage(String pageId, int offset) {
        if (offset == 0) {
            return;
        }
        String targetPageId = pageId == null ? "" : pageId;
        this.enqueueWrite(() -> {
            this.ensureIndexLoaded();
            int from = pageIndexById(this.indexCache, targetPageId);
            if (from < 0) {
                return;
            }
            SavedPageEntry page = this.indexCache.pages.get(from);
            int currentOrder = page.order;
            int targetOrder = Math.max(0, currentOrder + offset);
            SavedPageEntry swap = this.pageByNumber(this.indexCache, targetOrder + 1);
            if (swap != null && page.id.equals(swap.id)) {
                return;
            }
            page.order = targetOrder;
            if (swap != null) {
                if (this.isPlaceholderPage(this.indexCache, swap)) {
                    this.deleteEmptyChunk(swap.chunkId);
                    this.indexCache.pages.removeIf(candidate -> candidate != null && swap.id.equals(candidate.id));
                } else {
                    swap.order = currentOrder;
                }
            }
            this.onPagesChanged();
        });
    }

    public CompletableFuture<Boolean> enqueueDeletePageNumber(int pageNumber) {
        int targetOrder = Math.max(0, pageNumber - 1);
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            SavedPageEntry page = this.pageByNumber(this.indexCache, targetOrder + 1);
            if ((page == null || this.isPlaceholderPage(this.indexCache, page)) && targetOrder >= this.maxStoredPage(this.indexCache)) {
                return false;
            }
            return this.deletePage(page, targetOrder);
        });
    }

    private boolean deletePage(@Nullable SavedPageEntry page, int targetOrder) {
        if (page != null) {
            this.createRecoveryBackup(page, "Deleted page");
            if (!this.isPlaceholderPage(this.indexCache, page)) {
                List<String> removedIds = this.indexCache.items.stream().filter(entry -> entry != null && page.id.equals(entry.pageId)).map(entry -> entry.id)
                        .toList();
                SavedChunkCodec.SavedChunkData chunk = this.readChunk(page.chunkId);
                chunk.entries().values().removeIf(entry -> removedIds.contains(entry.id()));
                this.indexCache.items.removeIf(entry -> entry != null && page.id.equals(entry.pageId));
                this.withItemCacheWrite(() -> removedIds.forEach(this.itemCache::remove));
                if (chunk.entries().isEmpty()) {
                    this.foundation.deleteSavedChunk(chunk.chunkId());
                    this.chunkCache.remove(chunk.chunkId());
                } else {
                    this.writeChunk(chunk);
                }
            } else {
                this.deleteEmptyChunk(page.chunkId);
            }
            this.indexCache.pages.removeIf(candidate -> candidate != null && page.id.equals(candidate.id));
        }
        boolean shifted = false;
        for (SavedPageEntry candidate : this.indexCache.pages) {
            if (candidate != null && candidate.order > targetOrder) {
                candidate.order--;
                shifted = true;
            }
        }
        if (page == null && !shifted) {
            return false;
        }
        this.onPagesChanged();
        return true;
    }

    private void deleteEmptyChunk(String chunkId) {
        if (this.readChunk(chunkId).entries().isEmpty()) {
            this.foundation.deleteSavedChunk(chunkId);
            this.chunkCache.remove(chunkId);
        }
    }

    private void cleanupOrphanEmptyChunks() {
        Path directory = this.foundation.paths().savedDataDirectory();
        if (!Files.isDirectory(directory)) return;
        Set<String> referenced = pagesByChunkId(this.indexCache).keySet();
        try (var files = Files.list(directory)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (!name.matches("[A-Za-z0-9_-]+\\.nbt") || Files.isSymbolicLink(file)) continue;
                String id = name.substring(0, name.length() - 4);
                if (referenced.contains(id)) continue;
                try {
                    SavedChunkCodec.SavedChunkData chunk = SavedChunkCodec.fromTag(AtomicFileUtil.readNbtStrict(file), id);
                    Path backup = file.resolveSibling(name + ".bak");
                    if (Files.exists(backup)
                            && (Files.isSymbolicLink(backup) || !SavedChunkCodec.fromTag(AtomicFileUtil.readNbtStrict(backup), id).entries().isEmpty()))
                        continue;
                    if (chunk.entries().isEmpty()) {
                        this.foundation.deleteSavedChunk(id);
                        this.chunkCache.remove(id);
                    }
                } catch (IOException | RuntimeException failure) {
                    LOGGER.warn("[Item Editor] Kept unreadable orphan chunk '{}' during cleanup", id, failure);
                }
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    public void enqueueApplySlotMutations(int page, List<SlotMutation> mutations, RegistryAccess registryAccess) {
        this.enqueueApplySlotMutations(null, page, mutations, registryAccess);
    }

    public CompletableFuture<Void> enqueueApplySlotMutations(@Nullable String pageId, int page, List<SlotMutation> mutations, RegistryAccess registryAccess) {
        if (mutations == null || mutations.isEmpty()) return CompletableFuture.completedFuture(null);
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        int targetPage = Math.max(1, page);
        List<SlotMutation> sanitized = new ArrayList<>();
        Set<Integer> slots = new HashSet<>();
        for (SlotMutation mutation : mutations) {
            if (mutation == null || !isValidSlot(mutation.slotInPage()) || !slots.add(mutation.slotInPage())) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid or duplicate storage slot mutation."));
            }
            sanitized.add(new SlotMutation(mutation.slotInPage(), mutation.entryId(), mutation.targetStack(), mutation.originalEntry()));
        }
        PendingMutationToken token = this.registerPendingMutations(targetPage, sanitized);
        return this.enqueueWriteResult(() -> {
            try {
                this.ensureIndexLoaded();
                int resolvedPage = targetPage;
                if (pageId != null) {
                    SavedPageEntry persistent = this.pageById(this.indexCache, pageId);
                    if (persistent != null) resolvedPage = persistent.order + 1;
                    else if (!pageId.equals("virtual-page-" + targetPage) || this.pageByNumber(this.indexCache, targetPage) != null) {
                        throw new IllegalStateException("The storage page changed; reload before saving.");
                    }
                }
                this.applySlotMutations(resolvedPage, sanitized, access);
                return null;
            } finally {
                this.clearPendingMutations(token);
            }
        });
    }

    public TransferReceipt enqueueTransferSlotMutations(String pageId, int pageNumber, List<SlotMutation> mutations, RegistryAccess registryAccess) {
        return this.enqueueTransferSlotMutations(pageId, pageNumber, mutations, registryAccess, ItemStack.EMPTY, ItemStack.EMPTY);
    }

    public TransferReceipt enqueueTransferSlotMutations(String pageId, int pageNumber, List<SlotMutation> mutations, RegistryAccess registryAccess,
            ItemStack carriedBefore, ItemStack carriedAfter) {
        TransferReceipt receipt = new TransferReceipt(this, carriedBefore, carriedAfter, registryAccess);
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        List<SlotMutation> copied = mutations.stream()
                .map(mutation -> new SlotMutation(mutation.slotInPage(), mutation.entryId(), mutation.targetStack(), mutation.originalEntry())).toList();
        int requestedPage = Math.max(1, pageNumber);
        this.pendingTransfers.put(receipt, Boolean.TRUE);
        receipt.completion = this.enqueueWriteResult(() -> {
            if (copied.isEmpty()) {
                receipt.before = new TransferSnapshot(null, Map.of());
                receipt.after = new TransferSnapshot(null, Map.of());
                return null;
            }
            this.ensureIndexLoaded();
            SavedPageEntry page = this.pageById(this.indexCache, pageId);
            int resolvedPage = page == null ? requestedPage : page.order + 1;
            if (page == null && (!Objects.equals(pageId, "virtual-page-" + requestedPage) || this.pageByNumber(this.indexCache, requestedPage) != null)) {
                throw new IllegalStateException("The storage page changed; reload before saving.");
            }
            Set<Integer> slots = new HashSet<>();
            for (SlotMutation mutation : copied) {
                if (!isValidSlot(mutation.slotInPage()) || !slots.add(mutation.slotInPage()))
                    throw new IllegalArgumentException("Invalid or duplicate storage transfer slot.");
            }
            receipt.before = this.captureTransferSnapshot(page, slots);
            this.applySlotMutations(resolvedPage, copied, access);
            SavedPageEntry afterPage = page == null ? this.pageByNumber(this.indexCache, resolvedPage) : this.pageById(this.indexCache, page.id);
            receipt.after = this.captureTransferSnapshot(afterPage, slots);
            return null;
        });
        return receipt;
    }

    public CompletableFuture<Void> enqueueCompensateTransfer(TransferReceipt receipt) {
        if (receipt == null || receipt.owner != this || receipt.before == null || receipt.after == null)
            return CompletableFuture.failedFuture(new IllegalArgumentException("Storage transfer receipt is unavailable."));
        if (receipt.compensated) return CompletableFuture.completedFuture(null);
        receipt.compensating = true;
        receipt.compensationStaged = false;
        Throwable previousFailure = receipt.compensationFailure;
        return this.<Void>enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            TransferSnapshot before = receipt.before;
            TransferSnapshot after = receipt.after;
            SavedPageEntry page = after.page == null ? null : this.pageById(this.indexCache, after.page.id);
            if (after.page != null && (page == null || !Objects.equals(page.chunkId, after.page.chunkId)))
                throw new IllegalStateException("The transferred storage page changed; recovery must be retried before leaving.");
            if (after.page == null && before.page != null && this.pageById(this.indexCache, before.page.id) != null)
                throw new IllegalStateException("The transferred storage page was recreated; recovery needs review.");
            TransferSnapshot current = this.captureTransferSnapshot(page, after.slots.keySet());
            for (int slot : after.slots.keySet()) {
                if (!sameTransferSlot(after.slots.get(slot), current.slots.get(slot)))
                    throw new IllegalStateException("A transferred item changed; recovery must be resolved before leaving.");
            }
            if (page == null && before.page != null) {
                if (this.pageByNumber(this.indexCache, before.page.order + 1) != null)
                    throw new IllegalStateException("The original storage position is occupied; recovery must be retried.");
                page = copyTransferPage(before.page);
                this.indexCache.pages.add(page);
            }
            if (page == null) {
                receipt.compensationStaged = true;
                return null;
            }
            String restoredPageId = page.id;
            SavedChunkCodec.SavedChunkData chunk = after.page == null
                    ? new SavedChunkCodec.SavedChunkData(page.chunkId, new HashMap<>())
                    : this.readChunk(page.chunkId);
            for (TransferSlot slot : before.slots.values()) {
                if (slot.entry == null) continue;
                SavedIndexItemEntry existingId = this.findEntry(this.indexCache.items, slot.entry.id);
                if (existingId != null && (!Objects.equals(existingId.pageId, restoredPageId) || !before.slots.containsKey(existingId.slotInPage)))
                    throw new IllegalStateException("An original storage item moved; recovery needs review.");
            }
            for (int slot : before.slots.keySet()) {
                SavedIndexItemEntry currentEntry = this.findEntryAtSlot(this.indexCache.items, restoredPageId, slot);
                if (currentEntry != null) chunk.entries().remove(currentEntry.slotInChunk);
                this.indexCache.items.removeIf(entry -> Objects.equals(entry.pageId, restoredPageId) && entry.slotInPage == slot);
                TransferSlot original = before.slots.get(slot);
                if (original.entry != null) {
                    SavedIndexItemEntry restored = copy(original.entry);
                    restored.pageId = page.id;
                    restored.chunkId = page.chunkId;
                    restored.page = page.order + 1;
                    this.indexCache.items.add(restored);
                    if (chunk.entries().containsKey(restored.slotInChunk)) throw new IllegalStateException("Original physical slot is occupied.");
                    chunk.entries().put(restored.slotInChunk, copyTransferRaw(original.raw));
                }
            }
            this.writeChunk(chunk);
            this.pruneEmptyDefaultPages(this.indexCache);
            this.onPagesChanged();
            receipt.compensationStaged = true;
            return null;
        }).whenComplete((ignored, failure) -> {
            if (failure != null) receipt.compensationFailure = unwrapCompletion(failure);
            else {
                synchronized (this.writeQueueLock) {
                    if (this.queuedWriteFailure == previousFailure) this.queuedWriteFailure = null;
                }
                receipt.compensationFailure = null;
                receipt.compensated = true;
            }
        });
    }

    public CompletableFuture<Void> enqueueSettleTransfer(TransferReceipt receipt, StorageRecoveryPendingException failure) {
        if (receipt == null || receipt.owner != this) return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown storage transfer."));
        return this.enqueueQueueTask(() -> {
            failure.retrySettlement();
            synchronized (this.writeQueueLock) {
                if (this.queuedWriteFailure == failure) this.queuedWriteFailure = null;
            }
            if (receipt.after == null) throw new TransferNotCommittedException("Previous write recovered. This transfer was not written; try again.");
            if (receipt.compensating && !receipt.compensationStaged)
                throw new TransferNotCommittedException("Previous write recovered. Transfer compensation must be retried.");
            if (receipt.compensating) receipt.compensated = true;
            return null;
        });
    }

    public void trackTransferInventorySync(TransferReceipt receipt, CompletableFuture<Boolean> result) {
        if (receipt.owner != this) throw new IllegalArgumentException("Unknown storage transfer.");
        receipt.inventorySync = result;
    }

    public CompletableFuture<Void> enqueueRecoverTransferInputs(TransferReceipt receipt, List<ItemStack> stacks, RegistryAccess registries) {
        synchronized (receipt) {
            if (receipt.inputRecoveries.isEmpty()) {
                for (ItemStack stack : stacks) {
                    if (stack.isEmpty()) continue;
                    String id = UUID.randomUUID().toString();
                    CarriedRecovery recovery = new CarriedRecovery(stack.copy(), registries);
                    receipt.inputRecoveries.put(id, recovery);
                    this.carriedRecoveries.put(id, recovery);
                }
            }
            List<CompletableFuture<Path>> pending = new ArrayList<>();
            receipt.inputRecoveries.forEach((id, recovery) -> {
                CompletableFuture<Path> future = recovery.future;
                pending.add(future != null && future.isDone() && !future.isCompletedExceptionally() ? future : this.queueCarriedRecovery(id, recovery));
            });
            return CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new));
        }
    }

    public void acknowledgeTransfer(TransferReceipt receipt) {
        if (receipt != null && receipt.owner == this) this.pendingTransfers.remove(receipt);
    }

    public CompletableFuture<Void> enqueueShutdownTransfers() {
        CompletableFuture<Void> result = CompletableFuture.completedFuture(null);
        for (TransferReceipt receipt : List.copyOf(this.pendingTransfers.keySet())) {
            result = result.thenCompose(ignored -> this.settleTransferForShutdown(receipt));
        }
        return result;
    }

    private CompletableFuture<Void> settleTransferForShutdown(TransferReceipt receipt) {
        return receipt.completion.handle((ignored, failure) -> {
            Throwable cause = failure == null ? null : unwrapCompletion(failure);
            if (cause instanceof StorageRecoveryPendingException pending) return this.enqueueSettleTransfer(receipt, pending).handle((unused, retryFailure) -> {
                Throwable retryCause = retryFailure == null ? null : unwrapCompletion(retryFailure);
                if (retryCause instanceof TransferNotCommittedException) return this.finishTransferForShutdown(receipt, false);
                if (retryCause != null) return CompletableFuture.<Void>failedFuture(retryCause);
                return this.finishTransferForShutdown(receipt, true);
            }).thenCompose(result -> result);
            return this.finishTransferForShutdown(receipt, failure == null);
        }).thenCompose(result -> result);
    }

    private CompletableFuture<Void> finishTransferForShutdown(TransferReceipt receipt, boolean committed) {
        CompletableFuture<Boolean> syncing = receipt.inventorySync;
        return (syncing == null ? CompletableFuture.completedFuture(false) : syncing).thenCompose(synced -> {
            boolean keep = committed && synced && !receipt.compensated;
            ItemStack cursor = keep ? receipt.carriedAfter : receipt.carriedBefore;
            CompletableFuture<Path> backup = cursor.isEmpty()
                    ? CompletableFuture.completedFuture(null)
                    : this.enqueueRecoverCarriedItem(cursor, receipt.registries);
            return backup.thenCompose(path -> {
                if (keep) receipt.cursorAfterRecovered = true;
                else receipt.cursorBeforeRecovered = true;
                CompletableFuture<Void> settled = !keep && committed ? this.enqueueCompensateTransfer(receipt) : CompletableFuture.completedFuture(null);
                return settled.thenRun(() -> this.acknowledgeTransfer(receipt));
            });
        });
    }

    private TransferSnapshot captureTransferSnapshot(@Nullable SavedPageEntry page, Set<Integer> slots) {
        Map<Integer, TransferSlot> saved = new HashMap<>();
        SavedChunkCodec.SavedChunkData chunk = page == null ? null : this.readChunk(page.chunkId);
        for (int slot : slots) {
            SavedIndexItemEntry entry = page == null ? null : this.findEntryAtSlot(this.indexCache.items, page.id, slot);
            SavedChunkCodec.SavedChunkEntry raw = chunk == null ? null : chunk.entries().get(entry == null ? slot : entry.slotInChunk);
            if ((entry == null) != (raw == null) || entry != null && !Objects.equals(entry.id, raw.id()))
                throw new IllegalStateException("Storage transfer slot metadata is inconsistent.");
            saved.put(slot, new TransferSlot(entry == null ? null : copy(entry), copyTransferRaw(raw)));
        }
        return new TransferSnapshot(copyTransferPage(page), Map.copyOf(saved));
    }

    private static boolean sameTransferSlot(TransferSlot expected, TransferSlot actual) {
        if (expected.entry == null || actual.entry == null) return expected.entry == null && actual.entry == null;
        return Objects.equals(expected.entry.id, actual.entry.id) && sameSavedContents(expected.entry, actual.entry)
                && Objects.equals(expected.raw, actual.raw);
    }

    private static @Nullable SavedChunkCodec.SavedChunkEntry copyTransferRaw(@Nullable SavedChunkCodec.SavedChunkEntry raw) {
        return raw == null ? null : new SavedChunkCodec.SavedChunkEntry(raw.id(), raw.savedAt(), raw.updatedAt(), raw.itemTag().copy());
    }

    private static @Nullable SavedPageEntry copyTransferPage(@Nullable SavedPageEntry page) {
        if (page == null) return null;
        SavedPageEntry copied = new SavedPageEntry();
        copied.id = page.id;
        copied.chunkId = page.chunkId;
        copied.order = page.order;
        copied.name = page.name;
        copied.namePlain = page.namePlain;
        copied.createdAt = page.createdAt;
        copied.updatedAt = page.updatedAt;
        return copied;
    }

    public static final class TransferNotCommittedException extends IllegalStateException {
        private TransferNotCommittedException(String message) {
            super(message);
        }
    }

    public static final class TransferReceipt {
        private final SavedItemStorageService owner;
        private volatile TransferSnapshot before;
        private volatile TransferSnapshot after;
        private volatile Throwable compensationFailure;
        private final ItemStack carriedBefore;
        private final ItemStack carriedAfter;
        private final RegistryAccess registries;
        private final Map<String, CarriedRecovery> inputRecoveries = new LinkedHashMap<>();
        private volatile CompletableFuture<Boolean> inventorySync;
        private volatile boolean compensating;
        private volatile boolean compensationStaged;
        private volatile boolean compensated;
        private volatile boolean cursorBeforeRecovered;
        private volatile boolean cursorAfterRecovered;
        private CompletableFuture<Void> completion;

        private TransferReceipt(SavedItemStorageService owner, ItemStack carriedBefore, ItemStack carriedAfter, RegistryAccess registries) {
            this.owner = owner;
            this.carriedBefore = carriedBefore.copy();
            this.carriedAfter = carriedAfter.copy();
            this.registries = registries == null ? RegistryAccess.EMPTY : registries;
        }

        public boolean compensated() {
            return this.compensated;
        }

        public boolean cursorBeforeRecovered() {
            return this.cursorBeforeRecovered;
        }

        public boolean cursorAfterRecovered() {
            return this.cursorAfterRecovered;
        }

        public CompletableFuture<Void> completion() {
            return this.completion;
        }
    }

    private record TransferSnapshot(@Nullable SavedPageEntry page, Map<Integer, TransferSlot> slots) {}
    private record TransferSlot(@Nullable SavedIndexItemEntry entry, @Nullable SavedChunkCodec.SavedChunkEntry raw) {}

    public CompletableFuture<StorageReplaceResult> enqueueReplaceSavedItem(SavedIndexItemEntry originalEntry, ItemStack stack, RegistryAccess registryAccess) {
        if (originalEntry == null || originalEntry.id == null || originalEntry.id.isBlank()) {
            return CompletableFuture.completedFuture(StorageReplaceResult.failure("Original saved entry is missing."));
        }
        ItemStack replacement = stack == null ? ItemStack.EMPTY : stack.copy();
        if (replacement.isEmpty()) {
            return CompletableFuture.completedFuture(StorageReplaceResult.failure("Cannot save an empty item back to storage."));
        }
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        SavedIndexItemEntry original = copy(originalEntry);
        return this.enqueueWriteResult(() -> {
            this.ensureIndexLoaded();
            return this.replaceSavedItemStrict(original, replacement, access);
        }).exceptionally(failure -> {
            Throwable cause = unwrapCompletion(failure);
            return StorageReplaceResult.failure(cause.getMessage() == null ? "Storage save failed." : cause.getMessage());
        });
    }

    public void flushQueuedWrites() {
        try {
            this.writeBarrier().join();
        } catch (CompletionException failure) {
            Throwable cause = unwrapCompletion(failure);
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw failure;
        }
        this.withIndexWrite(this::flushIndexNow);
    }

    private CompletableFuture<Void> writeBarrier() {
        CompletableFuture<Void> future;
        synchronized (this.writeQueueLock) {
            future = this.writeQueue;
        }
        return future.handleAsync((ignored, throwable) -> {
            Throwable failure = throwable == null ? null : unwrapCompletion(throwable);
            synchronized (this.writeQueueLock) {
                if (failure == null) failure = this.queuedWriteFailure;
                this.queuedWriteFailure = null;
                if (this.writeQueue == future) this.writeQueue = CompletableFuture.completedFuture(null);
            }
            if (failure != null) throw new IllegalStateException("Storage write queue failed", failure);
            return null;
        }, this.writeExecutor);
    }

    public CompletableFuture<PageStats> flushQueuedWritesAsync() {
        return this.writeBarrier().thenApplyAsync(ignored -> {
            this.withIndexWrite(this::flushIndexNow);
            return this.pageStats();
        }, this.readExecutor);
    }

    public CompletableFuture<PageSnapshot> loadSnapshotAsync(int requestedPage, String queryRaw, StorageSortMode sortMode, boolean reverseSort,
            RegistryAccess registryAccess) {
        int page = Math.max(1, requestedPage);
        String query = queryRaw == null ? "" : queryRaw.trim();
        StorageSortMode mode = sortMode == null ? StorageSortMode.REGULAR : sortMode;
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        return CompletableFuture.supplyAsync(() -> {
            this.refreshExternalChanges();
            long generation = this.captureRegistryContext(access);
            return this.loadSnapshot(page, query, mode, reverseSort, access, generation);
        }, this.readExecutor);
    }

    private static SavedIndexItemEntry buildEntry(String id, String chunkId, String pageId, int page, int slotInChunk, long savedAt, long updatedAt,
            ItemStack stack, int nbtBytes) {
        SavedIndexItemEntry entry = new SavedIndexItemEntry();
        entry.id = id;
        entry.pageId = pageId == null ? "" : pageId;
        entry.chunkId = chunkId;
        entry.slotInChunk = slotInChunk;
        entry.page = Math.max(1, page);
        entry.slotInPage = slotInChunk;
        entry.savedAt = savedAt;
        entry.updatedAt = updatedAt;
        entry.minecraftVersion = StorageMetadataUtil.currentMinecraftVersion();
        entry.dataVersion = StorageMetadataUtil.currentDataVersion();
        entry.itemRegistryKey = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        entry.stackCount = Math.max(1, stack.getCount());
        entry.nbtBytes = Math.max(0, nbtBytes);
        updateSearchMetadata(entry, stack);
        return entry;
    }

    private static void updateSearchMetadata(SavedIndexItemEntry entry, ItemStack stack) {
        Component customName = stack.get(DataComponents.CUSTOM_NAME);
        entry.customNamePlain = customName == null ? "" : customName.getString();
        entry.lorePlain.clear();
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore != null) {
            for (Component line : lore.lines()) {
                entry.lorePlain.add(line.getString());
            }
        }
    }

    private static SavedIndexItemEntry buildEntry(String id, SavedPageEntry page, int slotInChunk, long savedAt, long updatedAt, ItemStack stack,
            int nbtBytes) {
        return buildEntry(id, page.chunkId, page.id, page.order + 1, slotInChunk, savedAt, updatedAt, stack, nbtBytes);
    }

    private @Nullable SavedIndexItemEntry findEntry(List<SavedIndexItemEntry> entries, String id) {
        int index = findEntryIndexById(entries, id);
        return index < 0 ? null : entries.get(index);
    }

    private void replaceEntry(List<SavedIndexItemEntry> entries, SavedIndexItemEntry replacement) {
        int index = findEntryIndexById(entries, replacement.id);
        if (index != -1) {
            entries.set(index, replacement);
            return;
        }
        entries.add(replacement);
    }

    private static int findEntryIndexById(List<SavedIndexItemEntry> entries, String id) {
        for (int index = 0; index < entries.size(); index++) {
            SavedIndexItemEntry entry = entries.get(index);
            if (entry != null && id.equals(entry.id)) {
                return index;
            }
        }
        return -1;
    }

    private @Nullable SavedIndexItemEntry findEntryAtSlot(List<SavedIndexItemEntry> entries, String pageId, int slotInPage) {
        for (SavedIndexItemEntry entry : entries) {
            if (entry == null) {
                continue;
            }
            if (pageId.equals(entry.pageId) && entry.slotInPage == slotInPage) {
                return entry;
            }
        }
        return null;
    }

    private PageResult pagedResult(List<SavedIndexItemEntry> entries, int requestedPage, boolean searchMode) {
        int total = entries.size();
        int maxPage = Math.max(1, (int) Math.ceil(total / (double) StorageConstants.PAGE_SIZE));
        int page = Math.clamp(requestedPage, 1, maxPage);
        int from = Math.min(total, (page - 1) * StorageConstants.PAGE_SIZE);
        int to = Math.min(total, from + StorageConstants.PAGE_SIZE);
        List<SavedIndexItemEntry> pageEntries = new ArrayList<>();
        for (int index = from; index < to; index++) {
            SavedIndexItemEntry entry = copy(entries.get(index));
            entry.slotInPage = index - from;
            pageEntries.add(entry);
        }
        return new PageResult(pageEntries, page, maxPage, searchMode, total, "", "", "", "");
    }

    private static int clampSlot(int slotInPage) {
        return Math.clamp(slotInPage, 0, StorageConstants.PAGE_SIZE - 1);
    }

    private static boolean isValidSlot(int slotInPage) {
        return slotInPage >= 0 && slotInPage < StorageConstants.PAGE_SIZE;
    }

    private BitSet occupiedSlots(SavedPageEntry page) {
        BitSet occupied = new BitSet(StorageConstants.PAGE_SIZE);
        for (SavedIndexItemEntry entry : this.indexCache.items) {
            if (entry != null && page.id.equals(entry.pageId) && isValidSlot(entry.slotInPage)) {
                occupied.set(entry.slotInPage);
            }
        }
        this.readChunk(page.chunkId).entries().keySet().forEach(occupied::set);
        return occupied;
    }

    private PageSnapshot loadSnapshot(int requestedPage, String queryRaw, StorageSortMode sortMode, boolean reverseSort, RegistryAccess registryAccess,
            long generation) {
        this.ensureIndexLoaded();
        String normalizedQuery = queryRaw == null ? "" : queryRaw.trim();
        StorageSortMode mode = sortMode == null ? StorageSortMode.REGULAR : sortMode;
        PageResult result = this.withIndexWrite(() -> {
            this.ensureIndexLoaded();
            StorageSearchQuery query = StorageSearchParser.parse(normalizedQuery);
            return query.isEmpty()
                    ? this.page(this.indexCache, requestedPage, mode, reverseSort)
                    : this.search(this.indexCache, normalizedQuery, query, requestedPage, mode, reverseSort);
        });
        PageCacheKey cacheKey = new PageCacheKey(result.currentPage(), normalizedQuery, mode, reverseSort);
        long signature = SavedChunkCodec.entriesSignature(result.entries());
        Map<String, StoredItem> items = generation == this.decodedCacheGeneration.get() ? this.runtimeCaches.hotPageItems(cacheKey, signature) : null;
        if (items == null) {
            items = this.loadStoredItems(result.entries(), registryAccess, generation);
            Map<String, StoredItem> loaded = items;
            this.withItemCacheWrite(() -> {
                if (generation == this.decodedCacheGeneration.get()) {
                    long bytes = result.entries().stream().mapToLong(entry -> StorageMemoryCache.itemBytes(entry.nbtBytes)).sum();
                    this.runtimeCaches.putHotPage(cacheKey, signature, loaded, bytes);
                }
            });
        }
        Map<String, StoredItem> snapshotItems = items;
        return this.withIndexRead(() -> {
            PageResult overlayResult = this.applyPendingOverlay(result, normalizedQuery, mode, snapshotItems);
            if (generation == this.decodedCacheGeneration.get()) {
                this.scheduleNeighborPrefetch(overlayResult.currentPage(), normalizedQuery, mode, registryAccess, generation);
            }
            return new PageSnapshot(overlayResult, snapshotItems, this.pageStatsCache, generation);
        });
    }

    private void applySlotMutations(int page, List<SlotMutation> mutations, RegistryAccess registryAccess) {
        if (mutations.isEmpty()) {
            return;
        }
        this.ensureIndexLoaded();
        SavedIndexFileModel index = this.indexCache;
        SavedPageEntry targetPageEntry = this.pageByNumber(index, page);
        boolean needsPage = targetPageEntry != null;
        for (SlotMutation mutation : mutations) {
            if (mutation != null && mutation.entryId == null && !mutation.targetStack.isEmpty()) {
                needsPage = true;
                break;
            }
        }
        if (!needsPage) {
            return;
        }
        if (targetPageEntry == null) {
            targetPageEntry = this.ensurePersistentPageByNumber(index, page);
        }
        String targetChunkId = targetPageEntry.chunkId;
        SavedChunkCodec.SavedChunkData chunk = this.readChunk(targetChunkId);
        Map<Integer, SlotMutation> latestBySlot = new HashMap<>();
        for (SlotMutation mutation : mutations) {
            latestBySlot.put(clampSlot(mutation.slotInPage), mutation);
        }

        for (SlotMutation mutation : latestBySlot.values()) {
            SavedIndexItemEntry existing = this.resolveMutationEntry(index.items, targetPageEntry.id, mutation.slotInPage(), mutation.entryId());
            if (existing == null && mutation.entryId() != null
                    || existing != null && (mutation.entryId() == null || !Objects.equals(existing.id, mutation.entryId())
                            || !Objects.equals(existing.pageId, targetPageEntry.id) || existing.slotInPage != mutation.slotInPage())) {
                throw new IllegalStateException("A storage slot changed; none of these changes were saved.");
            }
            if (existing != null && mutation.originalEntry() != null && !sameSavedContents(mutation.originalEntry(), existing)) {
                throw new IllegalStateException("A saved item changed; reload it before saving.");
            }
            if (existing != null && !this.validateItem(existing.id, registryAccess).available()) {
                throw new IllegalStateException("A saved item is unavailable; its original data was kept.");
            }
        }

        boolean chunkChanged = false;
        boolean indexChanged = false;
        boolean recoverySaved = false;
        for (SlotMutation mutation : latestBySlot.values()) {
            int slot = clampSlot(mutation.slotInPage);
            ItemStack targetStack = mutation.targetStack;
            SavedIndexItemEntry existing = this.resolveMutationEntry(index.items, targetPageEntry.id, slot, mutation.entryId);

            if (existing == null && mutation.entryId != null) throw new IllegalStateException("Original saved item is missing.");
            if (existing != null && (mutation.entryId == null || !Objects.equals(existing.id, mutation.entryId)
                    || !Objects.equals(existing.pageId, targetPageEntry.id) || existing.slotInPage != slot)) {
                throw new IllegalStateException("A saved item changed or is unavailable.");
            }
            if (targetStack.isEmpty()) {
                if (existing == null) {
                    continue;
                }
                if (!recoverySaved) {
                    this.createRecoveryBackup(targetPageEntry, "Cleared storage slots");
                    recoverySaved = true;
                }
                SavedChunkCodec.SavedChunkData existingChunk = this.readChunk(existing.chunkId);
                if (existingChunk.entries().remove(existing.slotInChunk) != null) {
                    if (existing.chunkId.equals(targetChunkId)) {
                        chunk = existingChunk;
                        chunkChanged = true;
                    } else {
                        this.writeChunk(existingChunk);
                    }
                }
                if (index.items.removeIf(candidate -> candidate != null && existing.id.equals(candidate.id))) {
                    indexChanged = true;
                }
                this.withItemCacheWrite(() -> this.itemCache.remove(existing.id));
                continue;
            }

            CompoundTag encodedItemTag = this.encodeItemTag(targetStack, registryAccess);
            int encodedNbtBytes = nbtByteSize(encodedItemTag);
            long now = System.currentTimeMillis();
            if (existing != null) {
                SavedChunkCodec.SavedChunkData existingChunk = this.readChunk(existing.chunkId);
                SavedChunkCodec.SavedChunkEntry current = existingChunk.entries().get(existing.slotInChunk);
                long savedAt = current == null ? existing.savedAt : current.savedAt();
                if (savedAt == 0L) {
                    savedAt = now;
                }
                existingChunk.entries().put(existing.slotInChunk, new SavedChunkCodec.SavedChunkEntry(existing.id, savedAt, now, encodedItemTag.copy()));
                if (existing.chunkId.equals(targetChunkId)) {
                    chunk = existingChunk;
                    chunkChanged = true;
                } else {
                    this.writeChunk(existingChunk);
                }
                SavedPageEntry existingPage = this.pageById(index, existing.pageId);
                SavedIndexItemEntry refreshed = buildEntry(existing.id, existingPage == null ? targetPageEntry : existingPage, existing.slotInChunk, savedAt,
                        now, targetStack, encodedNbtBytes);
                updateContentHashes(refreshed, encodedItemTag);
                this.replaceEntry(index.items, refreshed);
                this.withItemCacheWrite(() -> this.itemCache.remove(existing.id));
                indexChanged = true;
                continue;
            }

            if (chunk.entries().containsKey(slot)) {
                throw new IllegalStateException("Saved slot contains unindexed item data");
            }
            String id = UUID.randomUUID().toString();
            chunk.entries().put(slot, new SavedChunkCodec.SavedChunkEntry(id, now, now, encodedItemTag.copy()));
            SavedIndexItemEntry created = buildEntry(id, targetPageEntry, slot, now, now, targetStack, encodedNbtBytes);
            updateContentHashes(created, encodedItemTag);
            index.items.add(created);
            chunkChanged = true;
            indexChanged = true;
        }

        if (chunkChanged) {
            this.writeChunk(chunk);
        }
        if (indexChanged) {
            this.pruneEmptyDefaultPages(index);
            if (chunk.entries().isEmpty() && this.pageById(index, targetPageEntry.id) == null) this.deleteEmptyChunk(chunk.chunkId());
            this.syncPageMetadata(index);
            this.rebuildPageStats(index.items);
            this.markIndexDirty();
        }
        if (chunkChanged || indexChanged) {
            this.runtimeCaches.invalidateHotPageCache();
        }
    }

    private StorageReplaceResult replaceSavedItemStrict(SavedIndexItemEntry originalEntry, ItemStack replacement, RegistryAccess registryAccess) {
        SavedIndexFileModel index = this.indexCache;
        SavedIndexItemEntry existing = this.findEntry(index.items, originalEntry.id);
        if (existing == null) {
            return StorageReplaceResult.failure("Original saved entry is missing.");
        }
        if (!sameSavedContents(originalEntry, existing)) {
            return StorageReplaceResult.failure("The saved item changed while it was being edited. Reload it before saving.");
        }
        SavedPageEntry pageEntry = this.pageById(index, existing.pageId);
        if (pageEntry == null) {
            pageEntry = this.ensurePersistentPageByNumber(index, existing.page);
        }
        CompoundTag encodedItemTag = this.encodeItemTag(replacement, registryAccess);
        int encodedNbtBytes = nbtByteSize(encodedItemTag);
        long now = System.currentTimeMillis();
        SavedChunkCodec.SavedChunkData existingChunk = this.readChunk(existing.chunkId);
        SavedChunkCodec.SavedChunkEntry current = existingChunk.entries().get(existing.slotInChunk);
        if (current == null || !Objects.equals(current.id(), existing.id)) {
            return StorageReplaceResult.failure("Original saved item data is missing.");
        }
        long savedAt = current.savedAt();
        if (savedAt == 0L) {
            savedAt = now;
        }
        existingChunk.entries().put(existing.slotInChunk, new SavedChunkCodec.SavedChunkEntry(existing.id, savedAt, now, encodedItemTag.copy()));
        this.writeChunk(existingChunk);
        SavedIndexItemEntry refreshed = buildEntry(existing.id, pageEntry, existing.slotInChunk, savedAt, now, replacement, encodedNbtBytes);
        updateContentHashes(refreshed, encodedItemTag);
        this.replaceEntry(index.items, refreshed);
        this.withItemCacheWrite(() -> this.itemCache.remove(existing.id));
        this.markIndexDirty();
        this.runtimeCaches.invalidateHotPageCache();
        return StorageReplaceResult.ok();
    }

    private static boolean sameSavedContents(SavedIndexItemEntry original, SavedIndexItemEntry current) {
        return original.dataVersion == current.dataVersion && original.updatedAt == current.updatedAt
                && Objects.equals(original.contentHash, current.contentHash);
    }

    private SavedIndexItemEntry resolveMutationEntry(List<SavedIndexItemEntry> entries, String pageId, int slotInPage, String entryId) {
        if (entryId != null && !entryId.isBlank()) {
            SavedIndexItemEntry byId = this.findEntry(entries, entryId);
            if (byId != null) {
                return byId;
            }
        }
        return this.findEntryAtSlot(entries, pageId, slotInPage);
    }

    private void ensureIndexLoaded() {
        this.withIndexWrite(() -> {
            if (this.indexCache == null) {
                try {
                    this.foundation.transaction(() -> {
                        this.indexCache = this.foundation.loadSavedIndex();
                        this.indexRevision = this.foundation.savedRevision();
                        this.indexObservationEpoch = this.foundation.savedObservationEpoch();
                        this.duplicateLookup = null;
                        this.syncPageMetadata(this.indexCache);
                        this.rebuildPageStats(this.indexCache.items);
                        this.indexDirty = false;
                        if (this.backfillMissingNbtBytes(this.indexCache)) {
                            this.markIndexDirty();
                            this.flushIndexNow();
                        }
                        return null;
                    });
                } catch (RuntimeException | Error failure) {
                    this.resultCache.clear();
                    this.resultCacheIndex = null;
                    this.indexCache = null;
                    this.withChunkWrite(this.chunkCache::clear);
                    throw failure;
                }
            }
        });
    }

    private void syncPageMetadata(SavedIndexFileModel index) {
        if (index == null) {
            return;
        }
        if (index.pages == null) {
            index.pages = new ArrayList<>();
        }
        if (index.items == null) {
            index.items = new ArrayList<>();
        }
        for (int pageIndex = 0; pageIndex < index.pages.size(); pageIndex++) {
            SavedPageEntry page = index.pages.get(pageIndex);
            if (page == null) {
                page = defaultPage(pageIndex);
                index.pages.set(pageIndex, page);
            }
            page.order = Math.max(0, page.order);
            if (page.chunkId == null || page.chunkId.isBlank()) {
                page.chunkId = nextChunkId(index);
            }
            if (page.id == null || page.id.isBlank()) {
                page.id = page.chunkId;
            }
            if (StorageMetadataUtil.isGeneratedDefaultName(page.name, page.order)) {
                page.name = DEFAULT_PAGE_NAME;
            }
            if (page.namePlain == null || StorageMetadataUtil.isGeneratedDefaultName(page.namePlain, page.order)) {
                page.namePlain = page.name.isBlank() ? "" : TextComponentUtil.parseMarkup(page.name).getString();
            }
        }
        index.pages.sort(Comparator.comparingInt(page -> page.order));

        Map<String, SavedPageEntry> byId = pagesById(index);
        Map<String, SavedPageEntry> byChunkId = pagesByChunkId(index);
        for (SavedIndexItemEntry entry : index.items) {
            if (entry == null) {
                continue;
            }
            SavedPageEntry page = byId.get(entry.pageId);
            if (page == null) {
                page = byChunkId.get(entry.chunkId);
            }
            if (page == null) {
                page = defaultPage(Math.max(0, entry.page - 1));
                page.chunkId = entry.chunkId == null || entry.chunkId.isBlank() ? nextChunkId(index) : entry.chunkId;
                page.id = page.chunkId;
                index.pages.add(page);
                byId.put(page.id, page);
                byChunkId.put(page.chunkId, page);
            }
            entry.pageId = page.id;
            entry.chunkId = page.chunkId;
            entry.page = page.order + 1;
            entry.pageNamePlain = page.namePlain;
        }
    }

    private SavedPageEntry ensurePersistentPageByNumber(SavedIndexFileModel index, int pageNumber) {
        this.syncPageMetadata(index);
        int targetPage = Math.max(1, pageNumber);
        SavedPageEntry existing = this.pageByNumber(index, targetPage);
        if (existing != null) {
            return existing;
        }
        SavedPageEntry page = defaultPage(targetPage - 1);
        page.chunkId = nextChunkId(index);
        page.id = UUID.randomUUID().toString();
        page.createdAt = System.currentTimeMillis();
        index.pages.add(page);
        this.markIndexDirty();
        this.syncPageMetadata(index);
        return page;
    }

    private @Nullable SavedPageEntry pageByNumber(SavedIndexFileModel index, int pageNumber) {
        if (index == null || index.pages == null) {
            return null;
        }
        int targetOrder = Math.max(1, pageNumber) - 1;
        for (SavedPageEntry page : index.pages) {
            if (page != null && page.order == targetOrder) {
                return page;
            }
        }
        return null;
    }

    private SavedPageEntry pageByNumberOrVirtual(SavedIndexFileModel index, int pageNumber) {
        SavedPageEntry page = this.pageByNumber(index, pageNumber);
        return page == null ? virtualPage(pageNumber) : page;
    }

    private @Nullable SavedPageEntry pageById(SavedIndexFileModel index, String pageId) {
        if (index == null || pageId == null || pageId.isBlank()) {
            return null;
        }
        for (SavedPageEntry page : index.pages) {
            if (pageId.equals(page.id)) {
                return page;
            }
        }
        return null;
    }

    private static int pageIndexById(SavedIndexFileModel index, String pageId) {
        if (index == null || index.pages == null || pageId == null || pageId.isBlank()) {
            return -1;
        }
        for (int indexValue = 0; indexValue < index.pages.size(); indexValue++) {
            SavedPageEntry page = index.pages.get(indexValue);
            if (page != null && pageId.equals(page.id)) {
                return indexValue;
            }
        }
        return -1;
    }

    private static Map<String, SavedPageEntry> pagesById(SavedIndexFileModel index) {
        Map<String, SavedPageEntry> pages = new LinkedHashMap<>();
        for (SavedPageEntry page : index.pages) {
            pages.put(page.id, page);
        }
        return pages;
    }

    private static Map<String, SavedPageEntry> pagesByChunkId(SavedIndexFileModel index) {
        Map<String, SavedPageEntry> pages = new LinkedHashMap<>();
        for (SavedPageEntry page : index.pages) {
            pages.put(page.chunkId, page);
        }
        return pages;
    }

    private static SavedPageEntry virtualPage(int pageNumber) {
        int pageIndex = Math.max(1, pageNumber) - 1;
        SavedPageEntry page = defaultPage(pageIndex);
        page.id = "virtual-page-" + (pageIndex + 1);
        page.chunkId = page.id;
        return page;
    }

    private int maxKnownPage(SavedIndexFileModel index) {
        return Math.max(1, this.maxStoredPage(index));
    }

    private int maxStoredPage(SavedIndexFileModel index) {
        int max = 0;
        if (index != null && index.pages != null) {
            for (SavedPageEntry page : index.pages) {
                if (page != null) {
                    max = Math.max(max, page.order + 1);
                }
            }
        }
        max = Math.max(max, this.maxTrackedPage);
        return max;
    }

    private static SavedPageEntry defaultPage(int index) {
        SavedPageEntry page = new SavedPageEntry();
        page.id = chunkId(index);
        page.chunkId = page.id;
        page.order = Math.max(0, index);
        page.name = DEFAULT_PAGE_NAME;
        page.namePlain = page.name;
        return page;
    }

    private String nextChunkId(SavedIndexFileModel index) {
        int chunkIndex = 0;
        Map<String, SavedPageEntry> existing = pagesByChunkId(index);
        while (existing.containsKey(chunkId(chunkIndex)) || Files.exists(this.foundation.paths().chunkFile(chunkId(chunkIndex)))
                || Files.exists(this.foundation.paths().savedDataDirectory().resolve(chunkId(chunkIndex) + ".nbt.bak"))) {
            chunkIndex++;
        }
        return chunkId(chunkIndex);
    }

    private boolean backfillMissingNbtBytes(SavedIndexFileModel index) {
        if (index == null || index.items == null || index.items.isEmpty()) {
            return false;
        }
        boolean changed = false;
        Map<String, SavedChunkCodec.SavedChunkData> chunkById = new HashMap<>();
        for (SavedIndexItemEntry entry : index.items) {
            if (entry == null || entry.chunkId == null || entry.chunkId.isBlank()) {
                continue;
            }
            if (entry.nbtBytes > 0) {
                continue;
            }
            SavedChunkCodec.SavedChunkData chunk = chunkById.computeIfAbsent(entry.chunkId, this::readChunk);
            SavedChunkCodec.SavedChunkEntry chunkEntry = chunk.entries().get(entry.slotInChunk);
            if (chunkEntry == null || !Objects.equals(chunkEntry.id(), entry.id)) {
                continue;
            }
            int bytes = nbtByteSize(chunkEntry.itemTag());
            if (bytes <= 0) {
                continue;
            }
            entry.nbtBytes = bytes;
            changed = true;
        }
        return changed;
    }

    private void rebuildPageStats(List<SavedIndexItemEntry> entries) {
        this.pageOccupancy.clear();
        this.maxTrackedPage = 0;
        for (SavedIndexItemEntry entry : entries) {
            if (entry == null) {
                continue;
            }
            int page = Math.max(1, entry.page);
            this.pageOccupancy.merge(page, 1, Integer::sum);
            this.maxTrackedPage = Math.max(this.maxTrackedPage, page);
        }
        this.updatePageStatsCache();
    }

    private void onIndexEntryAdded(SavedIndexItemEntry entry) {
        if (entry == null) {
            return;
        }
        int page = Math.max(1, entry.page);
        this.pageOccupancy.merge(page, 1, Integer::sum);
        this.maxTrackedPage = Math.max(this.maxTrackedPage, page);
        this.updatePageStatsCache();
    }

    private void updatePageStatsCache() {
        int storedPages = this.indexCache == null ? Math.max(0, this.maxTrackedPage) : this.maxStoredPage(this.indexCache);
        int occupiedPages = this.pageOccupancy.size();
        int emptyPages = Math.max(0, storedPages - occupiedPages);
        this.pageStatsCache = new PageStats(storedPages, occupiedPages, emptyPages);
    }

    private PageInfo pageInfo(SavedIndexFileModel index, SavedPageEntry page, boolean virtualPage) {
        PageTotals totals = new PageTotals();
        if (!virtualPage) for (SavedIndexItemEntry entry : index.items) {
            if (entry != null && page.id.equals(entry.pageId)) totals.add(entry);
        }
        return this.pageInfo(page, virtualPage, totals);
    }

    private PageInfo pageInfo(SavedPageEntry page, boolean virtualPage, PageTotals totals) {
        long savedAt = totals.savedAt == 0L ? (page.createdAt > 0L ? page.createdAt : page.updatedAt) : totals.savedAt;
        boolean placeholder = virtualPage || ((page.name == null || page.name.isBlank()) && totals.count == 0);
        return new PageInfo(page.id, page.chunkId, page.order + 1, page.name, page.namePlain, totals.count, (int) Math.min(Integer.MAX_VALUE, totals.bytes),
                savedAt, Math.max(totals.updatedAt, page.updatedAt), virtualPage, placeholder);
    }

    private static final class PageTotals {
        private int count;
        private long bytes;
        private long savedAt;
        private long updatedAt;

        private void add(SavedIndexItemEntry entry) {
            this.count++;
            this.bytes += Math.max(0, entry.nbtBytes);
            if (entry.savedAt > 0L) this.savedAt = this.savedAt == 0L ? entry.savedAt : Math.min(this.savedAt, entry.savedAt);
            this.updatedAt = Math.max(this.updatedAt, entry.updatedAt);
        }
    }

    private boolean isPlaceholderPage(SavedIndexFileModel index, SavedPageEntry page) {
        if (page == null || page.id == null || page.id.isBlank()) {
            return true;
        }
        if (page.name != null && !page.name.isBlank()) return false;
        for (SavedIndexItemEntry entry : index.items) {
            if (entry != null && page.id.equals(entry.pageId)) {
                return false;
            }
        }
        return true;
    }

    private void pruneEmptyDefaultPages(SavedIndexFileModel index) {
        if (index == null || index.pages == null || index.pages.isEmpty()) {
            return;
        }
        Map<String, Boolean> occupied = new HashMap<>();
        for (SavedIndexItemEntry entry : index.items) {
            if (entry != null && entry.pageId != null && !entry.pageId.isBlank()) {
                occupied.put(entry.pageId, true);
            }
        }
        index.pages.removeIf(page -> {
            if (page == null || occupied.containsKey(page.id) || page.updatedAt > 0L || !DEFAULT_PAGE_NAME.equals(page.name)
                    || !DEFAULT_PAGE_NAME.equals(page.namePlain))
                return false;
            this.deleteEmptyChunk(page.chunkId);
            return true;
        });
    }

    private void onPagesChanged() {
        this.syncPageMetadata(this.indexCache);
        this.rebuildPageStats(this.indexCache.items);
        this.markIndexDirty();
        this.runtimeCaches.invalidateHotPageCache();
    }

    private void markIndexDirty() {
        this.resultCache.clear();
        this.indexDirty = true;
        this.duplicateLookup = null;
    }

    private void flushIndexNow() {
        if (!this.indexDirty || this.indexCache == null) {
            return;
        }
        this.foundation.saveSavedIndex(this.indexCache);
        this.indexDirty = false;
    }

    private PendingMutationToken registerPendingMutations(int page, List<SlotMutation> mutations) {
        Map<Integer, Long> sequenceBySlot = new HashMap<>();
        synchronized (this.pendingMutationLock) {
            Map<Integer, PendingSlotMutation> pagePending = this.pendingMutationsByPage.computeIfAbsent(page, ignored -> new HashMap<>());
            for (SlotMutation mutation : mutations) {
                long sequence = ++this.pendingMutationSequence;
                int slot = clampSlot(mutation.slotInPage);
                pagePending.put(slot, new PendingSlotMutation(sequence, mutation));
                sequenceBySlot.put(slot, sequence);
            }
        }
        return new PendingMutationToken(page, sequenceBySlot);
    }

    private void clearPendingMutations(PendingMutationToken token) {
        if (token == null || token.slotSequences() == null || token.slotSequences().isEmpty()) {
            return;
        }
        synchronized (this.pendingMutationLock) {
            Map<Integer, PendingSlotMutation> pagePending = this.pendingMutationsByPage.get(token.page());
            if (pagePending == null) {
                return;
            }
            for (Map.Entry<Integer, Long> slotEntry : token.slotSequences().entrySet()) {
                PendingSlotMutation pending = pagePending.get(slotEntry.getKey());
                if (pending != null && pending.sequence() == slotEntry.getValue()) {
                    pagePending.remove(slotEntry.getKey());
                }
            }
            if (pagePending.isEmpty()) {
                this.pendingMutationsByPage.remove(token.page());
            }
        }
    }

    private Map<Integer, SlotMutation> pendingMutationsForPage(int page) {
        synchronized (this.pendingMutationLock) {
            Map<Integer, PendingSlotMutation> pending = this.pendingMutationsByPage.get(page);
            if (pending == null || pending.isEmpty()) {
                return Map.of();
            }
            Map<Integer, SlotMutation> copy = new HashMap<>();
            for (Map.Entry<Integer, PendingSlotMutation> entry : pending.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().mutation());
            }
            return copy;
        }
    }

    private PageResult applyPendingOverlay(PageResult base, String queryRaw, StorageSortMode sortMode, Map<String, StoredItem> loadedStacks) {
        if (base == null || sortMode != StorageSortMode.REGULAR || (queryRaw != null && !queryRaw.isBlank())) {
            return base;
        }
        Map<Integer, SlotMutation> pending = this.pendingMutationsForPage(base.currentPage());
        if (pending.isEmpty()) {
            return base;
        }

        Map<Integer, SavedIndexItemEntry> bySlot = new HashMap<>();
        for (SavedIndexItemEntry entry : base.entries()) {
            bySlot.put(clampSlot(entry.slotInPage), copy(entry));
        }

        for (Map.Entry<Integer, SlotMutation> pendingEntry : pending.entrySet()) {
            int slot = clampSlot(pendingEntry.getKey());
            SlotMutation mutation = pendingEntry.getValue();
            ItemStack stack = mutation.targetStack.copy();
            SavedIndexItemEntry existing = bySlot.get(slot);
            if (existing != null) {
                StoredItem item = loadedStacks.get(existing.id);
                if (!Objects.equals(existing.id, mutation.entryId) || item == null || !item.available()) continue;
            }
            if (stack.isEmpty()) {
                if (existing != null) {
                    bySlot.remove(slot);
                    loadedStacks.remove(existing.id);
                }
                continue;
            }
            String id = (existing != null && existing.id != null && !existing.id.isBlank()) ? existing.id : pendingId(base.currentPage(), slot);
            SavedIndexItemEntry overlay = buildEntry(id, base.pageChunkId(), base.pageId(), base.currentPage(), slot, System.currentTimeMillis(),
                    System.currentTimeMillis(), stack, existing == null ? 0 : existing.nbtBytes);
            bySlot.put(slot, overlay);
            loadedStacks.put(id, StoredItem.available(stack));
        }

        List<SavedIndexItemEntry> entries = new ArrayList<>(bySlot.values());
        entries.sort(Comparator.comparingInt(entry -> entry.slotInPage));
        return new PageResult(entries, base.currentPage(), base.maxPage(), base.searchMode(), base.totalResults(), base.pageId(), base.pageChunkId(),
                base.pageName(), base.pageNamePlain());
    }

    private void scheduleNeighborPrefetch(int currentPage, String queryRaw, StorageSortMode sortMode, RegistryAccess registryAccess, long cacheGeneration) {
        if (sortMode != StorageSortMode.REGULAR || (queryRaw != null && !queryRaw.isBlank())) {
            return;
        }
        long now = System.currentTimeMillis();
        long generation;
        synchronized (this.prefetchStateLock) {
            if (this.lastPrefetchedPage == currentPage && (now - this.lastPrefetchAt) < PREFETCH_DEBOUNCE_MS) {
                return;
            }
            this.lastPrefetchedPage = currentPage;
            this.lastPrefetchAt = now;
            this.prefetchGeneration++;
            generation = this.prefetchGeneration;
        }
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        int previous = Math.max(1, currentPage - 1);
        int next = currentPage + 1;
        this.prefetchExecutor.execute(() -> this.prefetchPage(generation, cacheGeneration, previous, access));
        this.prefetchExecutor.execute(() -> this.prefetchPage(generation, cacheGeneration, next, access));
    }

    public void prewarmOnOpen(int currentPage, String queryRaw, StorageSortMode sortMode, RegistryAccess registryAccess) {
        this.carriedRecoveries.forEach(this::queueCarriedRecovery);
        if (sortMode != StorageSortMode.REGULAR || (queryRaw != null && !queryRaw.isBlank())) {
            return;
        }
        long generation;
        synchronized (this.prefetchStateLock) {
            this.prefetchGeneration++;
            generation = this.prefetchGeneration;
        }
        RegistryAccess access = registryAccess == null ? RegistryAccess.EMPTY : registryAccess;
        long cacheGeneration = this.captureRegistryContext(access);
        int page = Math.max(1, currentPage);
        this.prefetchExecutor.execute(() -> this.prefetchPage(generation, cacheGeneration, page, access));
        this.prefetchExecutor.execute(() -> this.prefetchPage(generation, cacheGeneration, page + 1, access));
    }

    private void prefetchPage(long generation, long cacheGeneration, int page, RegistryAccess registryAccess) {
        synchronized (this.prefetchStateLock) {
            if (generation != this.prefetchGeneration) {
                return;
            }
        }
        this.ensureIndexLoaded();
        PageResult result = this.withIndexWrite(() -> {
            this.ensureIndexLoaded();
            return this.page(this.indexCache, Math.max(1, page), StorageSortMode.REGULAR, false);
        });
        synchronized (this.prefetchStateLock) {
            if (generation != this.prefetchGeneration) {
                return;
            }
        }
        if (!result.entries().isEmpty()) {
            this.loadStoredItems(result.entries(), registryAccess, cacheGeneration);
        }
    }

    private static String pendingId(int page, int slotInPage) {
        return "pending-" + page + "-" + slotInPage;
    }

    private Map<String, StoredItem> decodeRequestsParallel(List<DecodeRequest> requests, RegistryAccess registryAccess, long generation) {
        Map<String, StoredItem> decoded = new HashMap<>();
        Map<DecodeKey, CompletableFuture<StoredItem>> unique = new HashMap<>();
        for (DecodeRequest request : requests) {
            unique.computeIfAbsent(request.key(), key -> {
                StoredItem cached = withLock(this.itemCacheLock.writeLock(),
                        () -> generation == this.decodedCacheGeneration.get() ? this.runtimeCaches.memoizedItem(key) : null);
                if (cached != null) return CompletableFuture.completedFuture(cached);
                return CompletableFuture.supplyAsync(() -> StorageItemDecoder.decode(key.itemTag(), key.dataVersion(), registryAccess, true),
                        this.decodeExecutor);
            });
        }
        for (DecodeRequest request : requests) {
            decoded.put(request.id(), unique.get(request.key()).join().copy());
        }
        this.withItemCacheWrite(() -> {
            if (generation == this.decodedCacheGeneration.get()) {
                unique.forEach((key, future) -> this.runtimeCaches.storeMemoizedItem(key, future.join()));
            }
        });
        return decoded;
    }

    private static int computeAdaptiveCacheSize(int minimum, int maximum, int memoryUnit, int cpuStep) {
        int memoryTier = MAX_MEMORY_MB >= 4096L ? 3 : MAX_MEMORY_MB >= 2048L ? 2 : MAX_MEMORY_MB >= 1024L ? 1 : 0;
        int byCpu = minimum + ((Math.min(AVAILABLE_CPUS, 8) - 1) * cpuStep);
        return Math.clamp(Math.max(memoryTier * memoryUnit, byCpu), minimum, maximum);
    }

    private static int computeDecodeThreadCount() {
        int threads = Math.clamp(AVAILABLE_CPUS - 1, 1, MAX_DECODE_THREADS);
        if (MAX_MEMORY_MB < 1024L) {
            threads = Math.min(threads, 2);
        }
        return threads;
    }

    private <T> CompletableFuture<T> readIndexAsync(Supplier<T> action) {
        return CompletableFuture.supplyAsync(() -> {
            this.refreshExternalChanges();
            return this.withIndexRead(action);
        }, this.readExecutor);
    }

    private void refreshExternalChanges() {
        this.withIndexWrite(() -> this.withChunkWrite(() -> {
            long revision = this.foundation.refreshSavedRevision();
            if (this.indexCache != null && (this.indexRevision != revision || this.indexObservationEpoch != this.foundation.savedObservationEpoch())) {
                this.clearStorageCaches();
            }
        }));
    }

    private void clearStorageCaches() {
        this.resultCache.clear();
        this.resultCacheIndex = null;
        this.indexCache = null;
        this.indexDirty = false;
        this.indexRevision = Long.MIN_VALUE;
        this.indexObservationEpoch = Long.MIN_VALUE;
        this.duplicateLookup = null;
        this.chunkCache.clear();
        this.invalidateDecodedItemCaches();
    }

    private <T> T withIndexRead(Supplier<T> action) {
        Lock lock = this.indexLock.readLock();
        lock.lock();
        try {
            if (this.indexCache != null) return action.get();
        } finally {
            lock.unlock();
        }
        return this.withIndexWrite(() -> {
            this.ensureIndexLoaded();
            return action.get();
        });
    }

    private <T> T withIndexWrite(Supplier<T> action) {
        return withLock(this.indexLock.writeLock(), action);
    }

    private void withIndexWrite(Runnable action) {
        withLock(this.indexLock.writeLock(), action);
    }

    private <T> T withChunkWrite(Supplier<T> action) {
        return withLock(this.chunkLock.writeLock(), action);
    }

    private void withChunkWrite(Runnable action) {
        withLock(this.chunkLock.writeLock(), action);
    }

    private void withItemCacheWrite(Runnable action) {
        withLock(this.itemCacheLock.writeLock(), action);
    }

    private static <T> T withLock(Lock lock, Supplier<T> action) {
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    private static void withLock(Lock lock, Runnable action) {
        lock.lock();
        try {
            action.run();
        } finally {
            lock.unlock();
        }
    }

    private SavedChunkCodec.SavedChunkData readChunk(String chunkId) {
        Map<String, SavedChunkCodec.SavedChunkData> pinned = this.writeChunks.get();
        if (pinned != null && pinned.containsKey(chunkId)) return pinned.get(chunkId);
        var cached = this.withChunkWrite(() -> this.chunkCache.get(chunkId));
        if (cached != null) {
            if (pinned != null) pinned.put(chunkId, cached);
            return cached;
        }

        CompoundTag root = this.foundation.readSavedChunk(chunkId);
        SavedChunkCodec.SavedChunkData parsed = SavedChunkCodec.fromTag(root, chunkId);
        var loaded = this.withChunkWrite(() -> this.chunkCache.computeIfAbsent(chunkId, ignored -> parsed));
        if (pinned != null) pinned.put(chunkId, loaded);
        return loaded;
    }

    private void writeChunk(SavedChunkCodec.SavedChunkData chunk) {
        this.foundation.writeSavedChunk(chunk.chunkId(), SavedChunkCodec.toTag(chunk));
        this.chunkCache.put(chunk.chunkId(), chunk);
        var pinned = this.writeChunks.get();
        if (pinned != null) pinned.put(chunk.chunkId(), chunk);
    }

    private static long chunkMemoryBytes(SavedChunkCodec.SavedChunkData chunk) {
        long bytes = 256L;
        for (var entry : chunk.entries().values())
            bytes += 256L + Math.max(0L, entry.itemTag().sizeInBytes());
        return bytes;
    }

    private CompoundTag encodeItemTag(ItemStack stack, RegistryAccess registryAccess) {
        DataResult<Tag> encoded = ItemStack.CODEC.encodeStart(registryAccess.createSerializationContext(NbtOps.INSTANCE), stack);
        Tag tag = encoded.result().orElse(null);
        if (tag instanceof CompoundTag compound) {
            return compound;
        }
        throw new IllegalStateException(encoded.error().map(DataResult.Error::message).orElse("Failed to encode item stack"));
    }

    private Path backupPageSnapshot(int pageNumber, String reason, String note) {
        this.ensureIndexLoaded();
        SavedPageEntry page = this.pageByNumberOrVirtual(this.indexCache, pageNumber);
        return this.backupPageSnapshot(page, reason, note);
    }

    private Path backupPageSnapshot(SavedPageEntry page, String reason, String note) {
        CompoundTag pageTag = this.pageBackupTag(this.indexCache, page, note);
        return this.backupService.backup(new StorageItemBackupService.BackupEvent("pages", reason, "storage_page", page.order + 1, -1, page.chunkId, -1,
                page.id, this.pageSourceDataVersion(page), StorageMetadataUtil.currentDataVersion(), "", "", -1, -1, note), pageTag);
    }

    private CompoundTag pageBackupTag(SavedIndexFileModel index, SavedPageEntry page, String note) {
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", 1);
        root.putString("backupType", "storage_page");
        root.putString("note", note == null ? "" : note);
        root.putString("minecraftVersion", StorageMetadataUtil.currentMinecraftVersion());
        root.putInt("dataVersion", StorageMetadataUtil.currentDataVersion());
        root.putLong("backupAt", System.currentTimeMillis());

        CompoundTag pageTag = new CompoundTag();
        pageTag.putString("id", page.id == null ? "" : page.id);
        pageTag.putString("chunkId", page.chunkId == null ? "" : page.chunkId);
        pageTag.putInt("page", page.order + 1);
        pageTag.putString("name", page.name == null ? "" : page.name);
        pageTag.putString("namePlain", page.namePlain == null ? "" : page.namePlain);
        pageTag.putLong("createdAt", Math.max(0L, page.createdAt));
        pageTag.putLong("updatedAt", Math.max(0L, page.updatedAt));
        root.put("page", pageTag);

        ListTag itemTags = new ListTag();
        for (SavedIndexItemEntry entry : index.items) {
            if (entry == null || !page.id.equals(entry.pageId)) {
                continue;
            }
            CompoundTag entryTag = new CompoundTag();
            entryTag.putString("id", entry.id == null ? "" : entry.id);
            entryTag.putInt("slotInPage", entry.slotInPage);
            entryTag.putInt("slotInChunk", entry.slotInChunk);
            entryTag.putLong("savedAt", Math.max(0L, entry.savedAt));
            entryTag.putLong("updatedAt", Math.max(0L, entry.updatedAt));
            entryTag.putString("minecraftVersion", entry.minecraftVersion == null ? "" : entry.minecraftVersion);
            entryTag.putInt("dataVersion", Math.max(0, entry.dataVersion));
            entryTag.putString("itemRegistryKey", entry.itemRegistryKey == null ? "" : entry.itemRegistryKey);
            entryTag.putInt("stackCount", Math.max(1, entry.stackCount));
            entryTag.putInt("nbtBytes", Math.max(0, entry.nbtBytes));
            entryTag.put("item", this.rawItem(entry));
            itemTags.add(entryTag);
        }
        root.put("items", itemTags);
        return root;
    }

    private int pageSourceDataVersion(SavedPageEntry page) {
        int version = 0;
        if (page == null || this.indexCache == null) {
            return version;
        }
        for (SavedIndexItemEntry entry : this.indexCache.items) {
            if (entry == null || !page.id.equals(entry.pageId) || entry.dataVersion <= 0) {
                continue;
            }
            version = version == 0 ? entry.dataVersion : Math.min(version, entry.dataVersion);
        }
        return version;
    }

    private static String chunkId(int index) {
        return CHUNK_PREFIX + Math.max(0, index);
    }

    private CompletableFuture<Optional<PageSummary>> findPageAsync(Predicate<SavedPageEntry> predicate) {
        return this.readIndexAsync(() -> {
            for (SavedPageEntry page : this.indexCache.pages) {
                if (page != null && predicate.test(page)) {
                    return Optional.of(this.pageSummary(page));
                }
            }
            return Optional.empty();
        });
    }

    private PageSummary pageSummary(SavedPageEntry page) {
        return new PageSummary(page.id, page.order + 1, page.name, page.namePlain, this.pageOccupancy.getOrDefault(page.order + 1, 0));
    }

    public record PageResult(List<SavedIndexItemEntry> entries, int currentPage, int maxPage, boolean searchMode, int totalResults, String pageId,
            String pageChunkId, String pageName, String pageNamePlain) {}

    public record PageStats(int storedPages, int occupiedPages, int emptyPages) {}

    public record PageInfo(String id, String chunkId, int pageNumber, String name, String namePlain, int itemCount, int nbtBytes, long savedAt, long updatedAt,
            boolean virtualPage, boolean placeholderPage) {}

    public record PageSummary(String id, int pageNumber, String name, String namePlain, int itemCount) {}

    public record PageSnapshot(PageResult result, Map<String, StoredItem> items, PageStats stats, long cacheGeneration) {
        public Map<String, ItemStack> loadedStacks() {
            return availableStacks(this.items);
        }

        public boolean available() {
            return this.result.entries().stream().allMatch(entry -> {
                StoredItem item = this.items.get(entry.id);
                return item != null && item.available();
            });
        }
    }

    public record SlotMutation(int slotInPage, @Nullable String entryId, ItemStack targetStack, @Nullable SavedIndexItemEntry originalEntry) {
        public SlotMutation(int slotInPage, @Nullable String entryId, ItemStack targetStack) {
            this(slotInPage, entryId, targetStack, null);
        }

        public SlotMutation {
            targetStack = Objects.requireNonNullElse(targetStack, ItemStack.EMPTY).copy();
            originalEntry = originalEntry == null ? null : copy(originalEntry);
        }
    }

    public record ExternalPageImport(String name, List<ExternalItemImport> items) {}

    public record ExternalItemImport(int slotInPage, ItemStack stack, @Nullable CompoundTag itemTag, int dataVersion) {
        public ExternalItemImport {
            stack = Objects.requireNonNullElse(stack, ItemStack.EMPTY);
        }

        public boolean isPresent() {
            if (!this.stack.isEmpty()) return true;
            if (this.itemTag == null) return false;
            String id = this.itemTag.getStringOr("id", "");
            return id.matches("(?:[a-z0-9_.-]+:)?[a-z0-9/._-]+") && !id.equals("minecraft:air") && !id.equals("air")
                    && this.itemTag.getIntOr("count", this.itemTag.getIntOr("Count", 1)) > 0;
        }
    }

    public record StorageImportResult(int pages, int items, List<PageInfo> duplicates, List<String> createdPageIds) {
        public StorageImportResult(int pages, int items, List<PageInfo> duplicates) {
            this(pages, items, duplicates, List.of());
        }

        public StorageImportResult(int pages, int items) {
            this(pages, items, List.of());
        }
    }

    public record DuplicateItem(String pageId, int pageNumber, int slot, String itemId) {}

    public enum UniqueStoreStatus {
        SAVED, DUPLICATE, PAGE_NOT_FOUND, PAGE_FULL, INVALID_ITEM
    }

    public record UniqueStoreResult(UniqueStoreStatus status, int slot, DuplicateItem duplicate) {}

    public record StorageImportProgress(String phase, int current, int total, int items) {}

    public record RecoveryBackup(String id, String label, long createdAt, int items) {}

    public record MaintenanceProgress(String phase, int current, int total, int items) {}

    public record MaintenanceResult(int changed, int skipped, @Nullable Path backupDirectory, boolean cancelled) {}

    public record StorageReplaceResult(boolean success, String message) {
        public static StorageReplaceResult ok() {
            return new StorageReplaceResult(true, "");
        }

        public static StorageReplaceResult failure(String message) {
            return new StorageReplaceResult(false, message == null || message.isBlank() ? "Storage save failed." : message);
        }
    }

    private record DecodeRequest(String id, DecodeKey key) {}

    private record PageCacheKey(int page, String query, StorageSortMode sortMode, boolean reverseSort) {}

    private record PendingSlotMutation(long sequence, SlotMutation mutation) {}

    private record PendingMutationToken(int page, Map<Integer, Long> slotSequences) {}

    private void enqueueWrite(Runnable task) {
        this.enqueueWriteResult(() -> {
            task.run();
            return null;
        });
    }

    private <T> CompletableFuture<T> enqueueWriteResult(Supplier<T> task) {
        return this.enqueueWriteResult(task, false);
    }

    private <T> CompletableFuture<T> enqueueWriteResult(Supplier<T> task, boolean recovery) {
        return this.enqueueQueueTask(() -> recovery ? this.runStorageRecoveryWrite(task) : this.runStorageWrite(task));
    }

    private <T> CompletableFuture<T> enqueueQueueTask(Supplier<T> task) {
        synchronized (this.writeQueueLock) {
            CompletableFuture<T> result = this.writeQueue.handle((ignored, throwable) -> {
                synchronized (this.writeQueueLock) {
                    if (throwable != null && this.queuedWriteFailure == null) {
                        this.queuedWriteFailure = unwrapCompletion(throwable);
                    }
                }
                return ignored;
            }).thenApplyAsync(ignored -> task.get(), this.writeExecutor);
            this.writeQueue = result.thenApply(ignored -> null);
            return result;
        }
    }

    private <T> T runStorageRecoveryWrite(Supplier<T> task) {
        return this.withIndexWrite(() -> this.withChunkWrite(() -> {
            this.clearStorageCaches();
            try {
                T result = task.get();
                this.indexRevision = this.foundation.savedRevision();
                this.indexObservationEpoch = this.foundation.savedObservationEpoch();
                return result;
            } catch (RuntimeException | Error failure) {
                this.clearStorageCaches();
                throw failure;
            }
        }));
    }

    private <T> T runStorageWrite(Supplier<T> task) {
        return this.withIndexWrite(() -> this.withChunkWrite(() -> {
            this.writeChunks.set(new HashMap<>());
            try {
                return this.foundation.transaction(() -> {
                    long revision = this.foundation.savedRevision();
                    if (this.indexRevision != revision || this.indexObservationEpoch != this.foundation.savedObservationEpoch()) {
                        this.resultCache.clear();
                        this.resultCacheIndex = null;
                        this.indexCache = null;
                        this.indexDirty = false;
                        this.duplicateLookup = null;
                        this.chunkCache.clear();
                        this.withItemCacheWrite(() -> {
                            this.decodedCacheGeneration.incrementAndGet();
                            this.itemCache.clear();
                            this.runtimeCaches.invalidateHotPageCache();
                        });
                    }
                    T result = task.get();
                    if (this.indexDirty) {
                        this.withItemCacheWrite(() -> {
                            this.decodedCacheGeneration.incrementAndGet();
                            this.itemCache.clear();
                            this.runtimeCaches.invalidateHotPageCache();
                        });
                    }
                    this.flushIndexNow();
                    this.indexRevision = this.foundation.savedRevision();
                    this.indexObservationEpoch = this.foundation.savedObservationEpoch();
                    return result;
                });
            } catch (RuntimeException | Error failure) {
                this.resultCache.clear();
                this.resultCacheIndex = null;
                this.indexCache = null;
                this.indexDirty = false;
                this.chunkCache.clear();
                this.invalidateDecodedItemCaches();
                throw failure;
            } finally {
                this.writeChunks.remove();
            }
        }));
    }
}
