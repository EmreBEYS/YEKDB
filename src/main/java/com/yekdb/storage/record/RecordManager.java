package com.yekdb.storage.record;

import com.yekdb.storage.record.page.Page;
import com.yekdb.storage.record.page.PageManager;
import com.yekdb.storage.record.page.PageType;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * YEKDB içerisindeki fiziksel kayıt işlemlerini yönetir.
 *
 * RecordManager:
 *
 * - Row nesnelerini serialize eder.
 * - Record nesneleri oluşturur.
 * - Kayıtları fiziksel sayfalara yerleştirir.
 * - PageManager üzerinden diske yazar.
 * - Diskte bulunan kayıtları tekrar okuyabilir.
 */
public final class RecordManager {

    private com.yekdb.transaction.TransactionManager mvccReader;

    private com.yekdb.transaction.TransactionManager mvccManager() {
        var current = com.yekdb.transaction.TransactionManager.currentMvccManager();
        if (current != null) return current;
        var directory = pageManager.getDataFilePath().toAbsolutePath().getParent();
        if (!com.yekdb.transaction.TransactionManager.isMvccDatabase(directory)) return null;
        if (mvccReader == null) {
            mvccReader = new com.yekdb.transaction.TransactionManager();
            mvccReader.enableMvcc(directory);
        }
        return mvccReader;
    }

    public boolean isMvcc() { return mvccManager() != null; }

    /** Uniqueness is checked against current keys, including other in-flight writers. */
    public synchronized List<Record> getConstraintRecords() throws IOException {
        if (!isMvcc()) return getActiveRecords();
        var manager = mvccManager();
        long own = manager.currentSnapshot().transactionId();
        List<Record> records = new ArrayList<>();
        for (Record record : getAllRecords()) {
            if (record.isDeleted()) continue;
            if (!record.isVersioned()) { records.add(record); continue; }
            var created = manager.getTransactionStatus(record.getXmin());
            if (record.getXmin() != 0 && created != com.yekdb.transaction.TransactionStatus.COMMITTED
                    && created != com.yekdb.transaction.TransactionStatus.ACTIVE) continue;
            long xmax = record.getXmax();
            if (xmax != 0 && (xmax == own
                    || manager.getTransactionStatus(xmax) == com.yekdb.transaction.TransactionStatus.COMMITTED)) continue;
            records.add(record);
        }
        return List.copyOf(records);
    }

    /** FK checks must not accept a parent deleted since an older repeatable-read snapshot. */
    public synchronized List<Record> getLatestRecords() throws IOException {
        if (!isMvcc()) return getActiveRecords();
        var locations = versionLocations();
        var ids = new java.util.LinkedHashSet<Long>(); locations.forEach(l -> ids.add(l.record().getRecordId()));
        var snapshot = mvccManager().latestSnapshot();
        List<Record> records = new ArrayList<>();
        for (long id : ids) {
            var location = visibleVersion(id, locations, snapshot);
            if (location != null) records.add(location.record());
        }
        return List.copyOf(records);
    }

    private com.yekdb.transaction.TransactionManager mvccWriter() {
        var manager = com.yekdb.transaction.TransactionManager.currentMvccManager();
        if (manager == null || !manager.hasActiveTransaction())
            throw new IllegalStateException("MVCC write requires a bound active transaction");
        if (manager.isReadOnlyTransactionActive()) throw new IllegalStateException("READ ONLY transaction");
        return manager;
    }

    private List<RecordLocation> versionLocations() throws IOException {
        List<RecordLocation> result = new ArrayList<>();
        for (int pageId = 0; pageId < pageManager.getPageCount(); pageId++) {
            Page page = pageManager.readPage(pageId);
            if (page.getHeader().getPageType() != recordPageType) continue;
            int offset = 0, slot = 0;
            while (offset < page.getHeader().getUsedBytes()) {
                int size = calculateRecordSize(page, offset);
                Record record = RecordSerializer.deserialize(Arrays.copyOfRange(page.getPayload(), offset, offset + size));
                result.add(new RecordLocation(page, offset, size, slot++, record));
                offset += size;
            }
        }
        return result;
    }

    private RecordLocation versionHead(long id, List<RecordLocation> locations) {
        var referenced = new java.util.HashSet<RecordId>();
        boolean versioned = false;
        for (var location : locations) {
            var record = location.record();
            if (record.getRecordId() == id && record.isVersioned()) versioned = true;
            if (record.getRecordId() == id && record.isVersioned() && record.getPreviousVersion() != null)
                referenced.add(record.getPreviousVersion());
        }
        RecordLocation head = null;
        for (var location : locations) {
            if (location.record().getRecordId() == id && location.record().isVersioned()
                    && !referenced.contains(location.getRecordId())) {
                if (head != null) throw new IllegalStateException("Branched MVCC chain for record " + id);
                head = location;
            }
        }
        if (head == null && versioned) throw new IllegalStateException("Cyclic MVCC version chain");
        return head;
    }

    private RecordLocation visibleVersion(long id, List<RecordLocation> locations) {
        return visibleVersion(id, locations, mvccManager().currentSnapshot());
    }

    private RecordLocation visibleVersion(long id, List<RecordLocation> locations,
            com.yekdb.transaction.MvccSnapshot snapshot) {
        var head = versionHead(id, locations);
        if (head == null) {
            return locations.stream().filter(l -> l.record().getRecordId() == id && !l.record().isDeleted())
                    .findFirst().orElse(null);
        }
        var manager = mvccManager();
        var visibility = new com.yekdb.transaction.MvccVisibilityManager(manager::getTransactionStatus);
        var byId = new java.util.HashMap<RecordId, RecordLocation>();
        locations.forEach(l -> byId.put(l.getRecordId(), l));
        var seen = new java.util.HashSet<RecordId>();
        while (head != null) {
            if (!seen.add(head.getRecordId())) throw new IllegalStateException("Cyclic MVCC version chain");
            var record = head.record();
            if (record.getRecordId() != id) throw new IllegalStateException("Cross-row MVCC reference");
            if (!record.isDeleted() && visibility.isVisible(record.getXmin(), record.getXmax(), snapshot)) return head;
            RecordId previous = record.getPreviousVersion();
            head = previous == null ? null : byId.get(previous);
            if (previous != null && head == null) throw new IllegalStateException("Broken MVCC reference");
        }
        return null;
    }

    /** New records use the existing page, slot, WAL and buffer-pool path. */
    /** Copy a visible row into a fresh migration file, preserving its logical ID. */
    public synchronized void appendMigrated(long id, Row row) throws IOException {
        appendVersion(new Record(id, RowSerializer.serialize(row)));
        nextRecordId.accumulateAndGet(id + 1, Math::max);
    }

    private RecordLocation appendVersion(Record record) throws IOException {
        byte[] bytes = RecordSerializer.serialize(record);
        if (bytes.length > Page.PAYLOAD_SIZE) throw new IllegalArgumentException("MVCC row exceeds page capacity");
        var reusable = findReusableDeletedLocation(bytes.length);
        // Only GC-detached tombstones are reusable. Preserve the logical ID high-water mark.
        if (reusable != null && reusable.record().getRecordId() <= record.getRecordId()) {
            replaceRecordInPage(reusable, bytes);
            pageManager.writePage(reusable.page()); pageManager.sync();
            return new RecordLocation(reusable.page(), reusable.offset(), bytes.length, reusable.slotId(), record);
        }
        Page page = findPageWithEnoughSpace(bytes.length);
        int slot = page.getHeader().getRecordCount(), offset = page.getHeader().getUsedBytes();
        appendRecordToPage(page, bytes);
        pageManager.writePage(page);
        pageManager.sync();
        return new RecordLocation(page, offset, bytes.length, slot, record);
    }

    private void rewriteVersion(RecordId id, Record record) throws IOException {
        // Reload after every append: two locations may share a physical page.
        RecordLocation location = requirePhysicalLocation(id);
        replaceRecordInPage(location, RecordSerializer.serialize(record));
        pageManager.writePage(location.page());
        pageManager.sync();
    }

    private void registerVersionUndo(RecordId added, RecordId previous, long oldXmax) {
        var manager = mvccWriter();
        var file = pageManager.getDataFilePath();
        manager.registerUndoAction(() -> {
            if (pageManager.isOpen()) {
                try { undoVersion(added, previous, oldXmax); }
                catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                return;
            }
            var engine = new com.yekdb.storage.StorageEngine(file);
            try {
                engine.initialize();
                var records = new RecordManager(engine.getPageManager(), recordPageType, false);
                records.undoVersion(added, previous, oldXmax);
            } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
            finally { try { engine.shutdown(); } catch (IOException e) { throw new java.io.UncheckedIOException(e); } }
        });
    }

    private synchronized void undoVersion(RecordId added, RecordId previous, long oldXmax) throws IOException {
        if (added != null) {
            Record record = requirePhysicalLocation(added).record();
            record.markAsDeleted(); rewriteVersion(added, record);
        }
        if (previous != null) {
            Record record = requirePhysicalLocation(previous).record();
            record.setVersion(record.getXmin(), oldXmax, record.getPreviousVersion());
            rewriteVersion(previous, record);
        }
    }

    private void mutateVersion(long id, Row row, boolean delete) throws IOException {
        var manager = mvccWriter();
        var locations = versionLocations();
        var visible = visibleVersion(id, locations);
        if (visible == null) throw new IllegalStateException("Record is not visible: " + id);
        var head = versionHead(id, locations);
        // First-committer-wins, including a version deleted after this snapshot.
        if (head != null) {
            var status = manager.getTransactionStatus(head.record().getXmin());
            if (!head.record().isDeleted() && status != com.yekdb.transaction.TransactionStatus.ROLLED_BACK
                    && !head.getRecordId().equals(visible.getRecordId()))
                throw new com.yekdb.transaction.MvccWriteConflictException("MVCC write conflict: retry transaction");
        }
        Record old = visible.record();
        long xid = manager.getActiveTransaction().orElseThrow().getTransactionId();
        if (old.getXmax() != 0 && old.getXmax() != xid
                && manager.getTransactionStatus(old.getXmax()) != com.yekdb.transaction.TransactionStatus.ROLLED_BACK)
            throw new com.yekdb.transaction.MvccWriteConflictException("MVCC write conflict: row already changed");
        // Migrate a legacy row by copying it, so a full legacy page never grows in place.
        if (!old.isVersioned()) {
            Record frozen = new Record(id, old.getData()); frozen.setVersion(0, 0, null);
            var copy = appendVersion(frozen);
            old.markAsDeleted(); rewriteVersion(visible.getRecordId(), old);
            visible = copy; old = frozen;
        }
        long oldXmax = old.getXmax();
        RecordId added = null;
        if (!delete) {
            Record next = new Record(id, RowSerializer.serialize(row));
            next.setVersion(xid, 0, head == null ? visible.getRecordId() : head.getRecordId());
            added = appendVersion(next).getRecordId();
        }
        registerVersionUndo(added, visible.getRecordId(), oldXmax);
        old.setVersion(old.getXmin(), xid, old.getPreviousVersion());
        rewriteVersion(visible.getRecordId(), old);
    }

    /** Inspect historical versions using the same physical RecordId addresses as V1. */
    public synchronized List<VersionedRow> getVersionChain(long id) throws IOException {
        var locations = versionLocations();
        var head = versionHead(id, locations);
        var byId = new java.util.HashMap<RecordId, RecordLocation>();
        locations.forEach(l -> byId.put(l.getRecordId(), l));
        List<VersionedRow> result = new ArrayList<>();
        var seen = new java.util.HashSet<RecordId>();
        while (head != null) {
            if (!seen.add(head.getRecordId())) throw new IllegalStateException("Cyclic MVCC chain");
            Record record = head.record();
            if (record.getRecordId() != id) throw new IllegalStateException("Cross-row MVCC reference");
            result.add(new VersionedRow(id, record.getXmin(), record.getXmax(), record.getPreviousVersion(),
                    RowSerializer.deserialize(record.getData())));
            var previous = record.getPreviousVersion();
            head = previous == null ? null : byId.get(previous);
            if (previous != null && head == null) throw new IllegalStateException("Broken MVCC chain");
        }
        return List.copyOf(result);
    }

    /**
     * RecordSerializer formatında dataLength alanının başlangıç offseti.
     *
     * Record ID    : 8 byte
     * Deleted flag : 1 byte
     * Data length  : 4 byte
     */
    private static final int DATA_LENGTH_OFFSET =
            Long.BYTES + Byte.BYTES;

    private final PageManager pageManager;
    private final PageType recordPageType;
    private final AtomicLong nextRecordId;
    private final boolean reuseDeletedSlots;

    /**
     * Fiziksel PageManager bağlantısıyla RecordManager oluşturur.
     *
     * @param pageManager Sayfa yönetim katmanı
     * @param recordPageType Kayıtların tutulacağı sayfa tipi
     */
    public RecordManager(
            PageManager pageManager,
            PageType recordPageType
    ) throws IOException {

        this(pageManager, recordPageType, true);
    }

    /**
     * Creates a record manager with explicit tombstone reuse control.
     * Reuse can be disabled by transaction-aware callers so rollback can
     * still resolve the original logical record ID.
     */
    public RecordManager(
            PageManager pageManager,
            PageType recordPageType,
            boolean reuseDeletedSlots
    ) throws IOException {

        this.pageManager = Objects.requireNonNull(
                pageManager,
                "Page manager cannot be null."
        );

        this.recordPageType = Objects.requireNonNull(
                recordPageType,
                "Record page type cannot be null."
        );
        this.reuseDeletedSlots = reuseDeletedSlots;

        this.nextRecordId = new AtomicLong(
                calculateNextRecordId()
        );
    }

    /**
     * Row nesnesini fiziksel kayıt olarak diske ekler.
     *
     * @param row Eklenecek satır
     * @return Oluşturulan Record
     */
    public synchronized Record insert(Row row)
            throws IOException {

        return insertInternal(row).record();
    }

    /**
     * Row nesnesini fiziksel kayıt olarak ekler ve oluşan
     * fiziksel RecordId bilgisini döndürür.
     *
     * Mevcut insert(Row) API'sini bozmadan page/slot adreslemesi
     * gereken katmanların kullanabilmesi için sağlanır.
     *
     * @param row Eklenecek satır
     * @return Kaydın fiziksel Page/Slot kimliği
     */
    public synchronized RecordId insertWithLocation(Row row)
            throws IOException {

        return insertInternal(row).getRecordId();
    }

    /**
     * Row nesnesini ekler ve fiziksel konum bilgisini döndürür.
     *
     * Özellikle storage testleri ve ileride index entegrasyonu için
     * kaydın page, slot, offset ve serialized size bilgilerine
     * doğrudan erişim sağlar.
     */
    public synchronized RecordLocation insertAndLocate(Row row)
            throws IOException {

        return insertInternal(row);
    }

    /**
     * Insert işleminin tek gerçek uygulamasıdır.
     *
     * Böylece insert(Row), insertWithLocation(Row) ve
     * insertAndLocate(Row) aynı fiziksel yazma yolunu kullanır.
     */
    private RecordLocation insertInternal(Row row)
            throws IOException {

        validateRow(row);

        long recordId = nextRecordId.getAndIncrement();

        byte[] rowBytes =
                RowSerializer.serialize(row);

        Record record = new Record(
                recordId,
                rowBytes
        );

        if (isMvcc()) {
            var manager = mvccWriter();
            record.setVersion(manager.getActiveTransaction().orElseThrow().getTransactionId(), 0, null);
            var location = appendVersion(record);
            registerVersionUndo(location.getRecordId(), null, 0);
            return location;
        }

        byte[] recordBytes =
                RecordSerializer.serialize(record);

        if (recordBytes.length > Page.PAYLOAD_SIZE) {
            throw new IllegalArgumentException(
                    "Serialized record exceeds page payload capacity. " +
                            "Record size: " + recordBytes.length +
                            ", page payload capacity: " +
                            Page.PAYLOAD_SIZE + "."
            );
        }

        RecordLocation reusableLocation = reuseDeletedSlots
                ? findReusableDeletedLocation(recordBytes.length)
                : null;

        if (reusableLocation != null) {
            replaceRecordInPage(reusableLocation, recordBytes);
            pageManager.writePage(reusableLocation.page());
            pageManager.sync();
            return new RecordLocation(
                    reusableLocation.page(),
                    reusableLocation.offset(),
                    recordBytes.length,
                    reusableLocation.slotId(),
                    record
            );
        }

        Page targetPage = findPageWithEnoughSpace(recordBytes.length);

        int slotId =
                targetPage.getHeader().getRecordCount();

        int writeOffset =
                targetPage.getHeader().getUsedBytes();

        appendRecordToPage(
                targetPage,
                recordBytes
        );

        pageManager.writePage(targetPage);
        pageManager.sync();

        return new RecordLocation(
                targetPage,
                writeOffset,
                recordBytes.length,
                slotId,
                record
        );
    }

    /**
     * Belirtilen kimliğe sahip aktif kaydı diskten okur.
     *
     * @param recordId Kayıt kimliği
     * @return Bulunan Record
     */
    public synchronized Record getRecord(long recordId)
            throws IOException {

        validateRecordId(recordId);

        RecordLocation location =
                findRecordLocation(recordId);

        if (location == null) {
            throw new IllegalArgumentException(
                    "Record not found: " + recordId
            );
        }

        if (location.record().isDeleted()) {
            throw new IllegalStateException(
                    "Record has been deleted: " + recordId
            );
        }

        return location.record();
    }

    /**
     * Fiziksel RecordId üzerinden aktif kaydı okur.
     *
     * Fiziksel konum doğrulaması merkezi requirePhysicalLocation(...)
     * metodu üzerinden gerçekleştirilir.
     */
    public synchronized Record readRecord(RecordId recordId)
            throws IOException {

        RecordLocation location =
                requirePhysicalLocation(recordId);

        if (location.record().isDeleted()) {
            throw new IllegalStateException(
                    "Record has been deleted at physical location: " +
                            recordId
            );
        }

        return location.record();
    }

    /**
     * Fiziksel Page/Slot kimliğine ait RecordLocation bilgisini bulur.
     *
     * <p>Bu metod bulunamayan fiziksel adresler için {@code null}
     * döndürür. Strict validation gereken read/update/delete yolları
     * {@link #requirePhysicalLocation(RecordId)} kullanır.</p>
     */
    public synchronized RecordLocation locateRecord(RecordId recordId)
            throws IOException {

        Objects.requireNonNull(
                recordId,
                "RecordId cannot be null."
        );

        if (recordId.pageId() >= pageManager.getPageCount()) {
            return null;
        }

        Page page = pageManager.readPage(
                recordId.pageId()
        );

        if (page.getHeader().getPageType()
                != recordPageType) {
            return null;
        }

        if (recordId.slotId()
                >= page.getHeader().getRecordCount()) {
            return null;
        }

        return locateRecordInPage(
                page,
                recordId.slotId()
        );
    }

    /**
     * Daha önce okunmuş bir record page içerisinde belirtilen slotu bulur.
     *
     * <p>Page nesnesinin caller tarafından doğrulanmış olması beklenir.
     * Böylece physical read/update/delete akışlarında aynı page'in iki kez
     * diskten okunması engellenir.</p>
     */
    private RecordLocation locateRecordInPage(
            Page page,
            int slotId
    ) {

        int offset = 0;
        int currentSlotId = 0;
        int usedBytes =
                page.getHeader().getUsedBytes();

        while (offset < usedBytes) {

            int serializedSize =
                    calculateRecordSize(
                            page,
                            offset
                    );

            if (currentSlotId == slotId) {

                byte[] recordBytes =
                        Arrays.copyOfRange(
                                page.getPayload(),
                                offset,
                                offset + serializedSize
                        );

                Record record =
                        RecordSerializer.deserialize(
                                recordBytes
                        );

                return new RecordLocation(
                        page,
                        offset,
                        serializedSize,
                        currentSlotId,
                        record
                );
            }

            offset += serializedSize;
            currentSlotId++;
        }

        return null;
    }

    /**
     * Mantıksal long Record ID değerini fiziksel Page/Slot kimliğine
     * dönüştürür.
     */
    public synchronized RecordId findPhysicalRecordId(long recordId)
            throws IOException {

        validateRecordId(recordId);

        RecordLocation location =
                findRecordLocation(recordId);

        return location == null
                ? null
                : location.getRecordId();
    }

    /**
     * Belirtilen kayda ait Row nesnesini diskten okur.
     *
     * @param recordId Kayıt kimliği
     * @return Deserialize edilmiş Row
     */
    public synchronized Row getRow(long recordId)
            throws IOException {

        Record record = getRecord(recordId);

        return RowSerializer.deserialize(
                record.getData()
        );
    }

    /**
     * Belirtilen kaydın verisini mantıksal Record ID üzerinden günceller.
     *
     * @param recordId Güncellenecek mantıksal kayıt kimliği
     * @param newRow Yeni satır verisi
     */
    public synchronized void update(
            long recordId,
            Row newRow
    ) throws IOException {

        validateRecordId(recordId);
        validateRow(newRow);

        RecordLocation location =
                findRecordLocation(recordId);

        if (location == null) {
            throw new IllegalArgumentException(
                    "Record not found: " + recordId
            );
        }

        updateAtLocation(
                location,
                newRow
        );
    }

    /**
     * Belirtilen kaydın verisini fiziksel Page/Slot RecordId üzerinden günceller.
     *
     * @param recordId Güncellenecek fiziksel kayıt kimliği
     * @param newRow Yeni satır verisi
     */
    public synchronized void update(
            RecordId recordId,
            Row newRow
    ) throws IOException {

        validateRow(newRow);

        RecordLocation location =
                requirePhysicalLocation(recordId);

        updateAtLocation(
                location,
                newRow
        );
    }

    /**
     * Logical ve physical update yollarının ortak uygulamasıdır.
     */
    private void updateAtLocation(
            RecordLocation location,
            Row newRow
    ) throws IOException {

        if (isMvcc()) {
            mutateVersion(location.record().getRecordId(), newRow, false);
            return;
        }

        Objects.requireNonNull(
                location,
                "RecordLocation cannot be null."
        );

        if (location.record().isDeleted()) {
            throw new IllegalStateException(
                    "Cannot update a deleted record. Record ID: " +
                            location.record().getRecordId()
            );
        }

        byte[] rowBytes =
                RowSerializer.serialize(newRow);

        Record updatedRecord = new Record(
                location.record().getRecordId(),
                rowBytes
        );

        byte[] updatedRecordBytes =
                RecordSerializer.serialize(
                        updatedRecord
                );

        int newPageUsedBytes =
                location.page().getHeader().getUsedBytes()
                        - location.serializedSize()
                        + updatedRecordBytes.length;

        if (newPageUsedBytes > Page.PAYLOAD_SIZE) {
            throw new IllegalStateException(
                    "Updated record does not fit in its current page. " +
                            "Record ID: " +
                            location.record().getRecordId() +
                            "."
            );
        }

        replaceRecordInPage(
                location,
                updatedRecordBytes
        );

        pageManager.writePage(
                location.page()
        );

        pageManager.sync();
    }

    /**
     * Belirtilen kaydı mantıksal Record ID üzerinden siler.
     *
     * Record fiziksel olarak sayfada tutulmaya devam eder ve deleted flag
     * true yapılır.
     *
     * @param recordId Silinecek mantıksal kayıt kimliği
     */
    public synchronized void delete(long recordId)
            throws IOException {

        validateRecordId(recordId);

        RecordLocation location =
                findRecordLocation(recordId);

        if (location == null) {
            throw new IllegalArgumentException(
                    "Record not found: " + recordId
            );
        }

        deleteAtLocation(location);
    }

    /**
     * Belirtilen kaydı fiziksel Page/Slot RecordId üzerinden siler.
     *
     * Tombstone delete kullanıldığı için kayıt payload'dan çıkarılmaz ve
     * sonraki slot numaraları değişmez.
     *
     * @param recordId Silinecek fiziksel kayıt kimliği
     */
    public synchronized void delete(RecordId recordId)
            throws IOException {

        RecordLocation location =
                requirePhysicalLocation(recordId);

        deleteAtLocation(location);
    }

    /**
     * Tombstone durumundaki kaydı verilen Row ile yeniden aktif hale getirir.
     *
     * Bu API transaction rollback tarafından DELETE işlemini geri almak için
     * kullanılır. Normal UPDATE yolu silinmiş kayıtları reddettiği için ayrı
     * ve daha dar kapsamlı tutulmuştur.
     */
    public synchronized void restoreDeleted(
            long recordId,
            Row row
    ) throws IOException {

        validateRecordId(recordId);
        validateRow(row);

        RecordLocation location =
                findRecordLocation(recordId);

        if (location == null) {
            throw new IllegalArgumentException(
                    "Record not found: " + recordId
            );
        }

        if (!location.record().isDeleted()) {
            throw new IllegalStateException(
                    "Record is not deleted: " + recordId
            );
        }

        byte[] rowBytes =
                RowSerializer.serialize(row);

        Record restoredRecord =
                new Record(
                        recordId,
                        rowBytes
                );

        byte[] restoredRecordBytes =
                RecordSerializer.serialize(
                        restoredRecord
                );

        int newPageUsedBytes =
                location.page().getHeader().getUsedBytes()
                        - location.serializedSize()
                        + restoredRecordBytes.length;

        if (newPageUsedBytes > Page.PAYLOAD_SIZE) {
            throw new IllegalStateException(
                    "Restored record does not fit in its current page. " +
                            "Record ID: " +
                            recordId +
                            "."
            );
        }

        replaceRecordInPage(
                location,
                restoredRecordBytes
        );

        pageManager.writePage(
                location.page()
        );

        pageManager.sync();
    }

    /**
     * Logical ve physical delete yollarının ortak tombstone uygulamasıdır.
     */
    private void deleteAtLocation(
            RecordLocation location
    ) throws IOException {

        if (isMvcc()) {
            mutateVersion(location.record().getRecordId(), null, true);
            return;
        }

        Objects.requireNonNull(
                location,
                "RecordLocation cannot be null."
        );

        Record record =
                location.record();

        if (record.isDeleted()) {
            throw new IllegalStateException(
                    "Record has already been deleted: " +
                            record.getRecordId()
            );
        }

        record.markAsDeleted();

        byte[] deletedRecordBytes =
                RecordSerializer.serialize(record);

        /*
         * Tombstone delete:
         * Serialized record boyutu değişmediği için fiziksel slot ve
         * sonraki kayıtların slot numaraları korunur.
         */
        replaceRecordInPage(
                location,
                deletedRecordBytes
        );

        pageManager.writePage(
                location.page()
        );

        pageManager.sync();
    }

    /**
     * Fiziksel RecordId değerini doğrular ve karşılık gelen
     * RecordLocation bilgisini döndürür.
     *
     * <p>Page yalnızca bir kez okunur. Page type ve slot sınırı
     * doğrulandıktan sonra aynı Page nesnesi üzerinde slot çözümlemesi
     * yapılır.</p>
     */
    private RecordLocation requirePhysicalLocation(
            RecordId recordId
    ) throws IOException {

        Objects.requireNonNull(
                recordId,
                "RecordId cannot be null."
        );

        int pageCount =
                pageManager.getPageCount();

        if (recordId.pageId() >= pageCount) {
            throw new IllegalArgumentException(
                    "Physical page does not exist: " +
                            recordId.pageId()
            );
        }

        Page page =
                pageManager.readPage(
                        recordId.pageId()
                );

        if (page.getHeader().getPageType()
                != recordPageType) {

            throw new IllegalArgumentException(
                    "Physical page is not a record page. " +
                            "Page ID: " +
                            recordId.pageId() +
                            ", actual type: " +
                            page.getHeader().getPageType()
            );
        }

        if (recordId.slotId()
                >= page.getHeader().getRecordCount()) {

            throw new IllegalArgumentException(
                    "Physical slot does not exist. " +
                            "Page ID: " +
                            recordId.pageId() +
                            ", slot ID: " +
                            recordId.slotId() +
                            ", record count: " +
                            page.getHeader().getRecordCount()
            );
        }

        RecordLocation location =
                locateRecordInPage(
                        page,
                        recordId.slotId()
                );

        if (location == null) {
            throw new IllegalArgumentException(
                    "Record does not exist at physical location: " +
                            recordId
            );
        }

        return location;
    }

    /**
     * Belirtilen Record ID değerinin fiziksel olarak bulunup
     * bulunmadığını kontrol eder.
     *
     * Silinmiş kayıtlar da mevcut kabul edilir.
     */
    public synchronized boolean contains(long recordId)
            throws IOException {

        validateRecordId(recordId);

        return findRecordLocation(recordId) != null;
    }

    /**
     * Kaydın mevcut ve silinmemiş olup olmadığını kontrol eder.
     */
    public synchronized boolean isActive(long recordId)
            throws IOException {

        validateRecordId(recordId);

        RecordLocation location =
                findRecordLocation(recordId);

        return location != null
                && !location.record().isDeleted();
    }

    /**
     * Diskte bulunan tüm kayıtları döndürür.
     *
     * Silinmiş kayıtlar da listeye dahildir.
     */
    public synchronized List<Record> getAllRecords()
            throws IOException {

        List<Record> records = new ArrayList<>();

        int pageCount = pageManager.getPageCount();

        for (int pageId = 0;
             pageId < pageCount;
             pageId++) {

            Page page = pageManager.readPage(pageId);

            if (page.getHeader().getPageType()
                    != recordPageType) {
                continue;
            }

            records.addAll(
                    readRecordsFromPage(page)
            );
        }

        return Collections.unmodifiableList(records);
    }

    /**
     * Diskte bulunan aktif kayıtları döndürür.
     */
    public synchronized List<Record> getActiveRecords()
            throws IOException {

        if (isMvcc()) {
            var locations = versionLocations();
            var ids = new java.util.LinkedHashSet<Long>();
            locations.forEach(l -> ids.add(l.record().getRecordId()));
            List<Record> visible = new ArrayList<>();
            for (long id : ids) {
                var location = visibleVersion(id, locations);
                if (location != null) visible.add(location.record());
            }
            return List.copyOf(visible);
        }

        List<Record> activeRecords = new ArrayList<>();

        for (Record record : getAllRecords()) {
            if (!record.isDeleted()) {
                activeRecords.add(record);
            }
        }

        return Collections.unmodifiableList(activeRecords);
    }

    /**
     * Silinmiş kayıtlar dahil toplam kayıt sayısını döndürür.
     */
    public synchronized int getTotalRecordCount()
            throws IOException {

        return getAllRecords().size();
    }

    /**
     * Aktif kayıt sayısını döndürür.
     */
    public synchronized int getActiveRecordCount()
            throws IOException {

        return getActiveRecords().size();
    }

    /**
     * Bir sonraki üretilecek Record ID değerini döndürür.
     */
    public long getNextRecordId() {
        return nextRecordId.get();
    }

    /** Rebuilds the free-space map from durable page contents. */
    public synchronized FreeSpaceMap getFreeSpaceMap() throws IOException {
        List<PageSpaceInfo> pages = new ArrayList<>();
        int pageCount = pageManager.getPageCount();
        for (int pageId = 0; pageId < pageCount; pageId++) {
            Page page = pageManager.readPage(pageId);
            if (page.getHeader().getPageType() != recordPageType) {
                continue;
            }
            int active = 0;
            int deleted = 0;
            int reclaimable = 0;
            int offset = 0;
            while (offset < page.getHeader().getUsedBytes()) {
                int size = calculateRecordSize(page, offset);
                Record record = RecordSerializer.deserialize(
                        Arrays.copyOfRange(page.getPayload(), offset, offset + size)
                );
                if (record.isDeleted()) {
                    deleted++;
                    reclaimable += Math.max(0, size - RecordSerializer.HEADER_SIZE);
                } else {
                    active++;
                }
                offset += size;
            }
            pages.add(new PageSpaceInfo(
                    pageId,
                    page.getFreeSpace(),
                    reclaimable,
                    active,
                    deleted
            ));
        }
        return new FreeSpaceMap(pages);
    }

    /** Returns record pages that contain no active rows. */
    public synchronized List<Integer> getEmptyPageIds() throws IOException {
        return getFreeSpaceMap().emptyPages();
    }

    /**
     * Safely compacts tombstones without changing page or slot IDs.
     * Active records are never moved; only deleted payload bytes are removed.
     * Each modified page follows the normal WAL and sync path.
     */
    public synchronized VacuumResult vacuum() throws IOException {
        if (isMvcc()) {
            var manager = mvccManager();
            // Conservative horizon: savepoint undo may need any older version of an active writer.
            if (!manager.getActiveSnapshots().isEmpty()) return new VacuumResult(0, 0, 0, 0);
            var locations = versionLocations();
            var ids = new java.util.LinkedHashSet<Long>();
            locations.forEach(l -> ids.add(l.record().getRecordId()));
            var keep = new java.util.HashSet<RecordId>();
            for (long id : ids) {
                var visible = visibleVersion(id, locations);
                if (visible == null) continue;
                keep.add(visible.getRecordId());
                if (visible.record().isVersioned()) {
                    Record record = visible.record();
                    record.setVersion(record.getXmin(), record.getXmax(), null);
                    rewriteVersion(visible.getRecordId(), record);
                }
            }
            for (var location : locations) {
                if (!keep.contains(location.getRecordId()) && location.record().isVersioned()) {
                    Record dead = new Record(location.record().getRecordId(), location.record().getData());
                    dead.markAsDeleted();
                    rewriteVersion(location.getRecordId(), dead);
                }
            }
        }
        int pageCount = pageManager.getPageCount();
        int scanned = 0;
        int empty = 0;
        int compacted = 0;
        long reclaimed = 0;

        for (int pageId = 0; pageId < pageCount; pageId++) {
            Page page = pageManager.readPage(pageId);
            if (page.getHeader().getPageType() != recordPageType) {
                continue;
            }
            scanned++;
            List<RecordLocation> deletedLocations = new ArrayList<>();
            int offset = 0;
            int slotId = 0;
            int active = 0;
            while (offset < page.getHeader().getUsedBytes()) {
                int size = calculateRecordSize(page, offset);
                Record record = RecordSerializer.deserialize(
                        Arrays.copyOfRange(page.getPayload(), offset, offset + size)
                );
                if (record.isDeleted()) {
                    deletedLocations.add(new RecordLocation(page, offset, size, slotId, record));
                } else {
                    active++;
                }
                offset += size;
                slotId++;
            }
            if (active == 0) {
                empty++;
            }

            for (int index = deletedLocations.size() - 1; index >= 0; index--) {
                RecordLocation location = deletedLocations.get(index);
                int bytes = location.serializedSize() - RecordSerializer.HEADER_SIZE;
                if (bytes <= 0) {
                    continue;
                }
                Record tombstone = new Record(location.record().getRecordId(), new byte[0]);
                tombstone.markAsDeleted();
                replaceRecordInPage(location, RecordSerializer.serialize(tombstone));
                compacted++;
                reclaimed += bytes;
            }
            if (!deletedLocations.isEmpty()) {
                pageManager.writePage(page);
            }
        }
        pageManager.sync();
        return new VacuumResult(scanned, empty, compacted, reclaimed);
    }

    private RecordLocation findReusableDeletedLocation(int requiredBytes)
            throws IOException {
        for (int pageId : getFreeSpaceMap().candidatePages(requiredBytes)) {
            Page page = pageManager.readPage(pageId);
            int offset = 0;
            int slotId = 0;
            while (offset < page.getHeader().getUsedBytes()) {
                int size = calculateRecordSize(page, offset);
                Record record = RecordSerializer.deserialize(
                        Arrays.copyOfRange(page.getPayload(), offset, offset + size)
                );
                if (record.isDeleted()
                        && (!isMvcc() || !record.isVersioned())
                        && page.getHeader().getUsedBytes() - size + requiredBytes
                        <= Page.PAYLOAD_SIZE) {
                    return new RecordLocation(page, offset, size, slotId, record);
                }
                offset += size;
                slotId++;
            }
        }
        return null;
    }

    /**
     * Yeterli boş alanı bulunan bir kayıt sayfasını döndürür.
     *
     * Uygun sayfa bulunamazsa dosyanın sonunda yeni bir sayfa oluşturur.
     */
    private Page findPageWithEnoughSpace(
            int requiredBytes
    ) throws IOException {

        int pageCount = pageManager.getPageCount();

        for (int pageId = 0;
             pageId < pageCount;
             pageId++) {

            Page page = pageManager.readPage(pageId);

            if (page.getHeader().getPageType()
                    == recordPageType
                    && page.hasEnoughSpace(requiredBytes)) {

                return page;
            }
        }

        return new Page(
                pageCount,
                recordPageType
        );
    }

    /**
     * Serialized Record verisini sayfanın payload alanına ekler.
     */
    private void appendRecordToPage(
            Page page,
            byte[] recordBytes
    ) {

        Objects.requireNonNull(
                page,
                "Page cannot be null."
        );

        Objects.requireNonNull(
                recordBytes,
                "Record bytes cannot be null."
        );

        if (!page.hasEnoughSpace(recordBytes.length)) {
            throw new IllegalStateException(
                    "Page does not have enough free space."
            );
        }

        int writeOffset =
                page.getHeader().getUsedBytes();

        System.arraycopy(
                recordBytes,
                0,
                page.getPayload(),
                writeOffset,
                recordBytes.length
        );

        page.getHeader().setUsedBytes(
                writeOffset + recordBytes.length
        );

        page.getHeader().setRecordCount(
                page.getHeader().getRecordCount() + 1
        );
    }

    /**
     * Record ID değerine ait fiziksel sayfa ve offset bilgisini bulur.
     */
    private RecordLocation findRecordLocation(
            long recordId
    ) throws IOException {

        if (isMvcc()) return visibleVersion(recordId, versionLocations());

        int pageCount = pageManager.getPageCount();

        for (int pageId = 0;
             pageId < pageCount;
             pageId++) {

            Page page = pageManager.readPage(pageId);

            if (page.getHeader().getPageType()
                    != recordPageType) {
                continue;
            }

            int offset = 0;
            int slotId = 0;
            int usedBytes =
                    page.getHeader().getUsedBytes();

            while (offset < usedBytes) {

                int serializedSize =
                        calculateRecordSize(
                                page,
                                offset
                        );

                byte[] recordBytes =
                        Arrays.copyOfRange(
                                page.getPayload(),
                                offset,
                                offset + serializedSize
                        );

                Record record =
                        RecordSerializer.deserialize(
                                recordBytes
                        );

                if (record.getRecordId() == recordId) {
                    return new RecordLocation(
                            page,
                            offset,
                            serializedSize,
                            slotId,
                            record
                    );
                }

                offset += serializedSize;
                slotId++;
            }
        }

        return null;
    }

    /**
     * Bir sayfa içerisindeki tüm kayıtları deserialize eder.
     */
    private List<Record> readRecordsFromPage(Page page) {

        List<Record> records = new ArrayList<>();

        int offset = 0;
        int usedBytes =
                page.getHeader().getUsedBytes();

        while (offset < usedBytes) {

            int serializedSize =
                    calculateRecordSize(
                            page,
                            offset
                    );

            byte[] recordBytes =
                    Arrays.copyOfRange(
                            page.getPayload(),
                            offset,
                            offset + serializedSize
                    );

            records.add(
                    RecordSerializer.deserialize(
                            recordBytes
                    )
            );

            offset += serializedSize;
        }

        if (records.size()
                != page.getHeader().getRecordCount()) {

            throw new IllegalStateException(
                    "Page record count does not match the " +
                            "number of serialized records. Page ID: " +
                            page.getHeader().getPageId() + "."
            );
        }

        return records;
    }

    /**
     * Belirtilen offsetteki serialized Record boyutunu hesaplar.
     */
    private int calculateRecordSize(
            Page page,
            int offset
    ) {

        int usedBytes =
                page.getHeader().getUsedBytes();

        int remainingBytes =
                usedBytes - offset;

        if (remainingBytes
                < RecordSerializer.HEADER_SIZE) {

            throw new IllegalStateException(
                    "Incomplete record header in page " +
                            page.getHeader().getPageId() + "."
            );
        }

        int dataLength = ByteBuffer.wrap(
                page.getPayload(),
                offset + DATA_LENGTH_OFFSET,
                Integer.BYTES
        ).getInt();

        if (dataLength < 0) {
            throw new IllegalStateException(
                    "Negative record data length in page " +
                            page.getHeader().getPageId() + "."
            );
        }

        int serializedSize;

        try {
            serializedSize = Math.addExact(
                    RecordSerializer.HEADER_SIZE,
                    dataLength
            );
        } catch (ArithmeticException exception) {
            throw new IllegalStateException(
                    "Serialized record size exceeds supported range.",
                    exception
            );
        }

        if (serializedSize > remainingBytes) {
            throw new IllegalStateException(
                    "Incomplete serialized record in page " +
                            page.getHeader().getPageId() + "."
            );
        }

        return serializedSize;
    }

    /**
     * Sayfa içerisindeki bir kaydı yeni serialized veriyle değiştirir.
     *
     * Değişken kayıt boyutu nedeniyle sonraki kayıtlar kaydırılır.
     */
    private void replaceRecordInPage(
            RecordLocation location,
            byte[] updatedRecordBytes
    ) {

        Page page = location.page();
        byte[] payload = page.getPayload();

        int usedBytes =
                page.getHeader().getUsedBytes();

        int oldRecordEnd =
                location.offset()
                        + location.serializedSize();

        int trailingBytes =
                usedBytes - oldRecordEnd;

        byte[] rebuiltPayload =
                new byte[Page.PAYLOAD_SIZE];

        System.arraycopy(
                payload,
                0,
                rebuiltPayload,
                0,
                location.offset()
        );

        System.arraycopy(
                updatedRecordBytes,
                0,
                rebuiltPayload,
                location.offset(),
                updatedRecordBytes.length
        );

        System.arraycopy(
                payload,
                oldRecordEnd,
                rebuiltPayload,
                location.offset()
                        + updatedRecordBytes.length,
                trailingBytes
        );

        System.arraycopy(
                rebuiltPayload,
                0,
                payload,
                0,
                payload.length
        );

        page.getHeader().setUsedBytes(
                usedBytes
                        - location.serializedSize()
                        + updatedRecordBytes.length
        );
    }

    /**
     * Diskte bulunan en büyük Record ID değerini kullanarak
     * sonraki ID değerini hesaplar.
     */
    private long calculateNextRecordId()
            throws IOException {

        long highestRecordId = -1;

        for (Record record : getAllRecords()) {
            highestRecordId = Math.max(
                    highestRecordId,
                    record.getRecordId()
            );
        }

        if (highestRecordId == Long.MAX_VALUE) {
            throw new IllegalStateException(
                    "Record ID range has been exhausted."
            );
        }

        return highestRecordId + 1;
    }

    private void validateRow(Row row) {
        if (row == null) {
            throw new IllegalArgumentException(
                    "Row cannot be null."
            );
        }
    }

    private void validateRecordId(long recordId) {
        if (recordId < 0) {
            throw new IllegalArgumentException(
                    "Record ID cannot be negative: " +
                            recordId
            );
        }
    }


}
