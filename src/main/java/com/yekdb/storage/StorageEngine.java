package com.yekdb.storage;

import com.yekdb.storage.buffer.BufferPoolConfig;
import com.yekdb.storage.buffer.BufferPoolManager;
import com.yekdb.storage.buffer.BufferPoolStats;
import com.yekdb.storage.checkpoint.CheckpointConfig;
import com.yekdb.storage.checkpoint.CheckpointMetadata;
import com.yekdb.storage.checkpoint.CheckpointMetadataStore;
import com.yekdb.storage.checkpoint.CheckpointResult;
import com.yekdb.storage.checkpoint.CheckpointTransaction;
import com.yekdb.storage.file.DataFile;
import com.yekdb.storage.file.DatabaseHeader;
import com.yekdb.storage.record.page.Page;
import com.yekdb.storage.record.page.PageManager;
import com.yekdb.storage.record.page.PageSerializer;
import com.yekdb.storage.recovery.CrashRecoveryManager;
import com.yekdb.storage.recovery.CrashRecoveryResult;
import com.yekdb.storage.wal.WalManager;
import com.yekdb.storage.wal.WalRecord;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * YEKDB depolama alt sisteminin ana yöneticisidir.
 *
 * Sorumlulukları:
 * - veri dosyasını açmak ve kapatmak,
 * - yeni veritabanı header'ı oluşturmak,
 * - mevcut database header'ını okumak ve doğrulamak,
 * - PageManager yaşam döngüsünü yönetmek,
 * - fiziksel sayfa yazma ve okuma işlemlerini yürütmek.
 */
public final class StorageEngine {

    private static final java.util.concurrent.ConcurrentHashMap<Path, java.util.concurrent.locks.ReentrantLock>
            MVCC_FILE_LOCKS = new java.util.concurrent.ConcurrentHashMap<>();
    private java.util.concurrent.locks.ReentrantLock mvccFileLock;

    private final DataFile dataFile;

    private DatabaseHeader databaseHeader;

    private PageManager pageManager;

    private WalManager walManager;

    private final CrashRecoveryManager crashRecoveryManager;

    private final Map<Long, CheckpointTransaction> activeWalTransactions;

    private final Map<Integer, Long> dirtyPages;

    private final CheckpointConfig checkpointConfig;

    private final BufferPoolConfig bufferPoolConfig;

    private final CheckpointMetadataStore checkpointMetadataStore;

    private CrashRecoveryResult lastRecoveryResult;

    private long nextWalTransactionId;

    private long walRecordsSinceCheckpoint;

    private long automaticCheckpointCount;

    private long lastCheckpointLsn;

    private boolean initialized;

    public StorageEngine(Path dataFilePath) {

        this(
                dataFilePath,
                CheckpointConfig.fromSystemProperties(),
                BufferPoolConfig.fromSystemProperties()
        );
    }

    public StorageEngine(
            Path dataFilePath,
            CheckpointConfig checkpointConfig
    ) {

        this(
                dataFilePath,
                checkpointConfig,
                BufferPoolConfig.fromSystemProperties()
        );
    }

    public StorageEngine(
            Path dataFilePath,
            CheckpointConfig checkpointConfig,
            BufferPoolConfig bufferPoolConfig
    ) {

        Objects.requireNonNull(
                dataFilePath,
                "Data file path cannot be null."
        );

        this.checkpointConfig = Objects.requireNonNull(
                checkpointConfig,
                "Checkpoint config cannot be null."
        );

        this.bufferPoolConfig = Objects.requireNonNull(
                bufferPoolConfig,
                "Buffer-pool config cannot be null."
        );

        this.dataFile = new DataFile(dataFilePath);
        this.crashRecoveryManager = new CrashRecoveryManager();
        this.activeWalTransactions = new LinkedHashMap<>();
        this.dirtyPages = new LinkedHashMap<>();
        this.checkpointMetadataStore = new CheckpointMetadataStore(
                dataFilePath.resolveSibling(
                        dataFilePath.getFileName()
                                + CheckpointMetadataStore.FILE_SUFFIX
                )
        );
        this.lastRecoveryResult = CrashRecoveryResult.empty();
        this.nextWalTransactionId = 0;
        this.walRecordsSinceCheckpoint = 0;
        this.automaticCheckpointCount = 0;
        this.lastCheckpointLsn = 0;
        this.initialized = false;
    }

    /**
     * Storage Engine'i başlatır.
     *
     * Boş dosyada yeni bir DatabaseHeader oluşturulur.
     * Mevcut dosyada header okunur ve doğrulanır.
     */
    public synchronized void initialize() throws IOException {

        if (initialized) {
            return;
        }

        Path normalized = dataFile.getFilePath().toAbsolutePath().normalize();
        if (com.yekdb.transaction.TransactionManager.isMvccDatabase(normalized.getParent())) {
            // Reentrant database I/O latch also covers nested FK/trigger table opens.
            mvccFileLock = MVCC_FILE_LOCKS.computeIfAbsent(normalized.getParent(),
                    ignored -> new java.util.concurrent.locks.ReentrantLock(true));
            try { mvccFileLock.lockInterruptibly(); }
            catch (InterruptedException e) {
                mvccFileLock = null;
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for the MVCC I/O latch", e);
            }
        }

        try {
            dataFile.open();

            boolean newDatabase = dataFile.size() == 0;

            if (newDatabase) {
                createNewDatabase();
                Files.deleteIfExists(resolveWalPath());
                Files.deleteIfExists(
                        checkpointMetadataStore.getPath()
                );
            } else {
                openExistingDatabase();
            }

            walManager = new WalManager(
                    resolveWalPath()
            );
            walManager.open();

            CheckpointMetadataStore.LoadResult checkpointLoad =
                    checkpointMetadataStore.load();

            lastRecoveryResult = crashRecoveryManager.recover(
                    dataFile,
                    walManager,
                    checkpointLoad
            );
            databaseHeader = readDatabaseHeader();
            List<WalRecord> recoveredRecords = walManager.readAll();
            nextWalTransactionId = recoveredRecords
                    .stream()
                    .mapToLong(WalRecord::getTransactionId)
                    .max()
                    .orElse(0L);
            if (lastRecoveryResult.checkpointMetadataUsed()
                    && checkpointLoad.metadata().isPresent()) {
                CheckpointMetadata metadata = checkpointLoad.metadata().get();
                nextWalTransactionId = Math.max(
                        nextWalTransactionId,
                        metadata.lastTransactionId()
                );
                lastCheckpointLsn = metadata.checkpointLsn();
            }

            pageManager = new PageManager(
                    dataFile,
                    new PageSerializer(),
                    walManager,
                    bufferPoolConfig.capacity()
            );

            validatePhysicalPageCount();

            initialized = true;

        } catch (Exception exception) {

            closeAfterInitializationFailure();
            if (mvccFileLock != null) { mvccFileLock.unlock(); mvccFileLock = null; }

            if (exception instanceof IOException ioException) {
                throw ioException;
            }

            throw exception;
        }
    }

    /**
     * Storage Engine'i güvenli biçimde kapatır.
     */
    public synchronized void shutdown() throws IOException {

        if (!initialized && !dataFile.isOpen()) {
            return;
        }

        IOException failure = null;

        try {
            if (dataFile.isOpen()) {
                if (pageManager != null) {
                    pageManager.sync();
                } else {
                    dataFile.sync();
                }
            }
        } catch (IOException exception) {
            failure = exception;
        }

        try {
            if (dataFile.isOpen()) {
                dataFile.close();
            }
        } catch (IOException exception) {

            if (failure == null) {
                failure = exception;
            } else {
                failure.addSuppressed(exception);
            }
        }

        try {
            if (walManager != null
                    && walManager.isOpen()) {
                walManager.close();
            }
        } catch (IOException exception) {

            if (failure == null) {
                failure = exception;
            } else {
                failure.addSuppressed(exception);
            }
        } finally {
            initialized = false;
            pageManager = null;
            walManager = null;
            databaseHeader = null;
            activeWalTransactions.clear();
            dirtyPages.clear();
            if (mvccFileLock != null) { mvccFileLock.unlock(); mvccFileLock = null; }
        }

        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Sayfayı fiziksel veri dosyasına yazar.
     *
     * Yeni bir sayfa eklenirse DatabaseHeader içerisindeki
     * totalPages değeri otomatik güncellenir.
     */
    public synchronized void writePage(Page page) throws IOException {

        writePage(
                0,
                page
        );
    }

    /**
     * Sayfa degisikligini once fiziksel WAL'a kalici olarak yazar,
     * ardindan veri dosyasina uygular.
     *
     * @param transactionId degisikligi yapan transaction kimligi;
     *                      sistem yazimlari icin 0
     * @param page          yazilacak fiziksel sayfa
     * @return kayda ayrilan monoton LSN
     */
    public synchronized long writePage(
            long transactionId,
            Page page
    ) throws IOException {

        ensureInitialized();

        Objects.requireNonNull(
                page,
                "Page cannot be null."
        );

        int pageId = page.getHeader().getPageId();

        boolean newPage =
                !pageManager.pageExists(pageId);

        long lsn = pageManager.writePage(
                transactionId,
                page
        );

        if (newPage) {
            /*
             * A new page extends the physical file immediately so legacy
             * readers observe a valid sequential layout. Later updates stay
             * dirty in the buffer pool until eviction/checkpoint/shutdown.
             */
            pageManager.getBufferPoolManager().flushPage(pageId);
            databaseHeader = readDatabaseHeader();
        }

        dirtyPages.putIfAbsent(pageId, lsn);
        CheckpointTransaction transaction =
                activeWalTransactions.get(transactionId);
        if (transaction != null) {
            activeWalTransactions.put(
                    transactionId,
                    new CheckpointTransaction(
                            transaction.firstLsn(),
                            lsn
                    )
            );
        }
        walRecordsSinceCheckpoint++;
        maybeAutomaticCheckpoint();

        return lsn;
    }

    /**
     * Belirtilen fiziksel sayfayı diskten okur.
     */
    public Page readPage(int pageId) throws IOException {

        ensureInitialized();

        return pageManager.readPage(pageId);
    }

    /**
     * Sayfanın veri dosyasında bulunup bulunmadığını döndürür.
     */
    public boolean pageExists(int pageId) throws IOException {

        ensureInitialized();

        return pageManager.pageExists(pageId);
    }

    /**
     * Fiziksel sayfa sayısını döndürür.
     */
    public int getPageCount() throws IOException {

        ensureInitialized();

        return pageManager.getPageCount();
    }

    /**
     * Database header'ını diske yeniden yazar.
     */
    public void flushHeader() throws IOException {

        ensureInitialized();

        writeDatabaseHeader();
        dataFile.sync();
    }

    /**
     * Checkpoint zamanını günceller.
     */
    public synchronized CheckpointResult checkpoint() throws IOException {
        return checkpoint(false);
    }

    private CheckpointResult checkpoint(
            boolean automatic
    ) throws IOException {
        ensureInitialized();
        refreshTrackingFromWal();

        Map<Long, CheckpointTransaction> activeSnapshot =
                Map.copyOf(activeWalTransactions);
        Map<Integer, Long> dirtySnapshot = Map.copyOf(dirtyPages);

        long checkpointLsn = walManager.appendCheckpoint(
                nextWalTransactionId
        );
        walManager.force();

        long now = System.currentTimeMillis();
        databaseHeader.updateLastCheckpoint(now);
        pageManager.sync();
        writeDatabaseHeader();
        dataFile.sync();
        dirtyPages.clear();

        long safeWalLsn = checkpointLsn;
        for (CheckpointTransaction transaction : activeSnapshot.values()) {
            safeWalLsn = Math.min(
                    safeWalLsn,
                    transaction.firstLsn()
            );
        }

        checkpointMetadataStore.store(
                new CheckpointMetadata(
                        now,
                        checkpointLsn,
                        safeWalLsn,
                        nextWalTransactionId,
                        activeSnapshot,
                        dirtySnapshot
                )
        );
        int retained = walManager.pruneBefore(safeWalLsn);
        lastCheckpointLsn = checkpointLsn;
        walRecordsSinceCheckpoint = 0;
        if (automatic) {
            automaticCheckpointCount++;
        }

        return new CheckpointResult(
                checkpointLsn,
                safeWalLsn,
                retained,
                activeSnapshot,
                dirtySnapshot,
                automatic
        );
    }

    public long getFileSize() throws IOException {

        ensureInitialized();

        return DatabaseHeader.HEADER_SIZE
                + Math.multiplyExact(
                (long) pageManager.getPageCount(),
                Page.PAGE_SIZE
        );
    }

    public boolean isInitialized() {
        return initialized;
    }

    public DatabaseHeader getDatabaseHeader() {

        ensureInitialized();

        return databaseHeader;
    }

    public PageManager getPageManager() {

        ensureInitialized();

        return pageManager;
    }

    public BufferPoolManager getBufferPoolManager() {
        ensureInitialized();
        return pageManager.getBufferPoolManager();
    }

    public BufferPoolStats getBufferPoolStats() {
        return getBufferPoolManager().snapshotStats();
    }

    public void resetBufferPoolStats() {
        getBufferPoolManager().resetStats();
    }

    public Page pinPage(int pageId) throws IOException {
        ensureInitialized();
        return getBufferPoolManager().pinPage(pageId);
    }

    public void unpinPage(
            int pageId,
            boolean dirty,
            long transactionId
    ) throws IOException {
        ensureInitialized();
        getBufferPoolManager().unpinPage(
                pageId,
                dirty,
                transactionId
        );
    }

    public void flushPage(int pageId) throws IOException {
        ensureInitialized();
        getBufferPoolManager().flushPage(pageId);
    }

    public Path getDataFilePath() {
        return dataFile.getFilePath();
    }

    public Path getWalPath() {
        return resolveWalPath();
    }

    public Path getCheckpointMetadataPath() {
        return checkpointMetadataStore.getPath();
    }

    public synchronized Map<Long, CheckpointTransaction>
    getActiveWalTransactions() {
        return Map.copyOf(activeWalTransactions);
    }

    public synchronized Map<Integer, Long> getDirtyPageTable() {
        return Map.copyOf(dirtyPages);
    }

    public synchronized long getAutomaticCheckpointCount() {
        return automaticCheckpointCount;
    }

    public List<WalRecord> readWalRecords()
            throws IOException {

        ensureInitialized();

        return walManager.readAll();
    }

    /**
     * Crash recovery tarafindan izlenecek yeni ve benzersiz bir fiziksel
     * transaction baslatir.
     */
    public synchronized long beginWalTransaction()
            throws IOException {

        ensureInitialized();

        long transactionId = Math.incrementExact(
                nextWalTransactionId
        );
        long beginLsn = walManager.appendTransactionBegin(transactionId);
        activeWalTransactions.put(
                transactionId,
                new CheckpointTransaction(beginLsn, beginLsn)
        );
        nextWalTransactionId = transactionId;
        walRecordsSinceCheckpoint++;
        maybeAutomaticCheckpoint();
        return transactionId;
    }

    /**
     * Commit kaydini zorla diske yazar. Bu kayit kalici olduktan sonra
     * transaction startup redo asamasinda winner kabul edilir.
     */
    public synchronized void commitWalTransaction(
            long transactionId
    ) throws IOException {

        ensureActiveWalTransaction(transactionId);
        walManager.appendTransactionCommit(transactionId);
        activeWalTransactions.remove(transactionId);
        walRecordsSinceCheckpoint++;
        maybeAutomaticCheckpoint();
    }

    public CrashRecoveryResult getLastRecoveryResult() {
        ensureInitialized();
        return lastRecoveryResult;
    }

    /**
     * Yeni ve boş bir YEKDB veri dosyası oluşturur.
     */
    private void createNewDatabase() throws IOException {

        databaseHeader = new DatabaseHeader();

        writeDatabaseHeader();

        dataFile.sync();
    }

    /**
     * Mevcut veri dosyasının DatabaseHeader bilgisini okur.
     */
    private void openExistingDatabase() throws IOException {

        if (dataFile.size() < DatabaseHeader.HEADER_SIZE) {
            throw new IllegalStateException(
                    "Data file is smaller than the YEKDB database header."
            );
        }

        databaseHeader =
                readDatabaseHeader();

        if (!databaseHeader.hasValidMagicNumber()) {
            throw new IllegalStateException(
                    "Invalid YEKDB database magic number."
            );
        }

        if (!databaseHeader.isCurrentVersion()) {
            throw new IllegalStateException(
                    "Unsupported YEKDB database version: "
                            + databaseHeader.getVersion()
            );
        }

        if (databaseHeader.getPageSize() != Page.PAGE_SIZE) {
            throw new IllegalStateException(
                    "Database page size does not match engine page size."
            );
        }
    }


    /**
     * DatabaseHeader bilgisini fiziksel veri dosyasından okur.
     *
     * @return Diskte saklanan database header
     */
    private DatabaseHeader readDatabaseHeader()
            throws IOException {

        byte[] headerBytes =
                dataFile.read(
                        0,
                        DatabaseHeader.HEADER_SIZE
                );

        return DatabaseHeader.fromBytes(
                headerBytes
        );
    }

    /**
     * Bellekteki DatabaseHeader bilgisini dosyanın
     * ilk 128 byte'ına yazar.
     */
    private void writeDatabaseHeader() throws IOException {

        dataFile.write(
                0,
                databaseHeader.toBytes()
        );
    }

    /**
     * Header içindeki sayfa sayısıyla fiziksel dosyadaki
     * sayfa sayısının uyumlu olduğunu doğrular.
     */
    private void validatePhysicalPageCount()
            throws IOException {

        int physicalPageCount =
                pageManager.getPageCount();

        int headerPageCount =
                databaseHeader.getTotalPages();

        if (physicalPageCount != headerPageCount) {
            throw new IllegalStateException(
                    "Database page count mismatch. Header reports "
                            + headerPageCount
                            + " pages, but the data file contains "
                            + physicalPageCount
                            + " physical pages."
            );
        }
    }

    private void ensureInitialized() {

        if (!initialized) {
            throw new IllegalStateException(
                    "StorageEngine must be initialized before use."
            );
        }
    }

    private void closeAfterInitializationFailure() {

        try {
            if (dataFile.isOpen()) {
                dataFile.close();
            }
        } catch (IOException ignored) {
            // İlk başlatma hatasını gizlememek için burada yutulur.
        }

        initialized = false;
        databaseHeader = null;
        pageManager = null;
        activeWalTransactions.clear();
        dirtyPages.clear();

        if (walManager != null) {
            try {
                walManager.close();
            } catch (IOException ignored) {
                // Ilk baslatma hatasini gizlememek icin yutulur.
            }
        }

        walManager = null;
    }

    private void ensureActiveWalTransaction(
            long transactionId
    ) {
        ensureInitialized();

        if (!activeWalTransactions.containsKey(transactionId)) {
            throw new IllegalStateException(
                    "WAL transaction is not active: "
                            + transactionId
            );
        }
    }

    private Path resolveWalPath() {

        Path dataPath = dataFile.getFilePath();
        String fileName = dataPath
                .getFileName()
                .toString();

        return dataPath.resolveSibling(
                fileName + WalManager.FILE_SUFFIX
        );
    }

    private void maybeAutomaticCheckpoint() throws IOException {
        if (checkpointConfig.automaticCheckpointEnabled()
                && walRecordsSinceCheckpoint
                >= checkpointConfig.automaticWalRecordInterval()) {
            checkpoint(true);
        }
    }

    private void refreshTrackingFromWal() throws IOException {
        for (WalRecord record : walManager.readAll()) {
            if (record.getLsn() <= lastCheckpointLsn) {
                continue;
            }
            if (record.getType()
                    == com.yekdb.storage.wal.WalRecordType.PAGE_UPDATE) {
                dirtyPages.putIfAbsent(
                        record.getPageId(),
                        record.getLsn()
                );
                CheckpointTransaction transaction =
                        activeWalTransactions.get(
                                record.getTransactionId()
                        );
                if (transaction != null) {
                    activeWalTransactions.put(
                            record.getTransactionId(),
                            new CheckpointTransaction(
                                    transaction.firstLsn(),
                                    record.getLsn()
                            )
                    );
                }
            }
        }
    }
}
