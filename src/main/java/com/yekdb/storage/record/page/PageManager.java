package com.yekdb.storage.record.page;

import com.yekdb.storage.buffer.BufferPoolManager;
import com.yekdb.storage.file.DataFile;
import com.yekdb.storage.file.DatabaseHeader;
import com.yekdb.storage.wal.WalManager;

import java.io.IOException;
import java.util.Objects;

/**
 * YEKDB fiziksel sayfalarının veri dosyasına yazılması
 * ve veri dosyasından okunmasından sorumludur.
 *
 * Disk düzeni:
 *
 * +-----------------------------+
 * | Database Header - 128 byte  |
 * +-----------------------------+
 * | Page 0 - 4096 byte          |
 * +-----------------------------+
 * | Page 1 - 4096 byte          |
 * +-----------------------------+
 * | Page 2 - 4096 byte          |
 * +-----------------------------+
 */
public final class PageManager {

    public java.nio.file.Path getDataFilePath() { return dataFile.getFilePath(); }
    public boolean isOpen() { return dataFile.isOpen(); }

    private final DataFile dataFile;

    private final PageSerializer pageSerializer;

    private final WalManager walManager;

    private final BufferPoolManager bufferPoolManager;

    public PageManager(DataFile dataFile) {
        this(
                dataFile,
                new PageSerializer(),
                null
        );
    }

    public PageManager(
            DataFile dataFile,
            PageSerializer pageSerializer
    ) {
        this(
                dataFile,
                pageSerializer,
                null
        );
    }

    public PageManager(
            DataFile dataFile,
            PageSerializer pageSerializer,
            WalManager walManager
    ) {
        this(dataFile, pageSerializer, walManager, 0);
    }

    public PageManager(
            DataFile dataFile,
            PageSerializer pageSerializer,
            WalManager walManager,
            int bufferPoolCapacity
    ) {
        this.dataFile = Objects.requireNonNull(
                dataFile,
                "Data file cannot be null."
        );

        this.pageSerializer = Objects.requireNonNull(
                pageSerializer,
                "Page serializer cannot be null."
        );

        this.walManager = walManager;
        try {
            this.bufferPoolManager = bufferPoolCapacity > 0
                    ? new BufferPoolManager(
                            this,
                            pageSerializer,
                            Objects.requireNonNull(
                                    walManager,
                                    "WAL manager is required by the buffer pool."
                            ),
                            bufferPoolCapacity
                    )
                    : null;
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "Cannot initialize the buffer pool.",
                    exception
            );
        }
    }

    /**
     * Bir sayfayı veri dosyasındaki fiziksel konumuna yazar.
     *
     * Var olan sayfalar güncellenebilir. Yeni sayfalar yalnızca
     * dosyanın sonuna sıralı olarak eklenebilir.
     */
    public void writePage(Page page) throws IOException {

        writePage(
                0,
                page
        );
    }

    /**
     * Sayfayi, yapilandirilmis bir WAL yoneticisi varsa once WAL kaydini
     * kalici hale getirerek veri dosyasina yazar.
     *
     * @return ayrilan LSN; WAL kullanilmiyorsa 0
     */
    public long writePage(
            long transactionId,
            Page page
    ) throws IOException {

        Objects.requireNonNull(
                page,
                "Page cannot be null."
        );

        if (bufferPoolManager != null) {
            return bufferPoolManager.writePage(
                    transactionId,
                    page
            );
        }

        ensureDataFileReady();

        int pageId = page.getHeader().getPageId();
        int pageCount = getPageCount();

        if (pageId > pageCount) {
            throw new IllegalArgumentException(
                    "Pages must be written sequentially. " +
                            "Expected page ID at most " + pageCount +
                            ", but received " + pageId + "."
            );
        }

        boolean isNewPage =
                pageId == pageCount;

        long pageOffset =
                calculatePageOffset(pageId);

        long lsn = 0;

        if (walManager != null) {

            byte[] beforeImage = isNewPage
                    ? new byte[0]
                    : dataFile.read(
                            pageOffset,
                            Page.PAGE_SIZE
                    );

            lsn = walManager.appendPageUpdate(
                    transactionId,
                    pageId,
                    beforeImage,
                    assignedLsn -> {
                        page.getHeader().setPageLsn(assignedLsn);
                        return pageSerializer.serialize(page);
                    }
            );
        }

        writePageToDisk(page);

        return lsn;
    }
    /**
     * Belirtilen kimliğe sahip sayfayı veri dosyasından okur.
     */
    public Page readPage(int pageId) throws IOException {

        if (bufferPoolManager != null) {
            Page pinned = bufferPoolManager.pinPage(pageId);
            try {
                return pageSerializer.deserialize(
                        pageSerializer.serialize(pinned)
                );
            } finally {
                bufferPoolManager.unpinPage(pageId, false, 0);
            }
        }

        return readPageFromDisk(pageId);
    }

    public Page readPageFromDisk(int pageId) throws IOException {

        validatePageId(pageId);
        ensureDataFileReady();

        if (!pageExists(pageId)) {
            throw new IllegalArgumentException(
                    "Page does not exist: " + pageId
            );
        }

        long pageOffset =
                calculatePageOffset(pageId);

        byte[] pageBytes = dataFile.read(
                pageOffset,
                Page.PAGE_SIZE
        );

        Page page =
                pageSerializer.deserialize(pageBytes);

        /*
         * Disk konumu ile sayfa header kimliği aynı olmalıdır.
         * Bu kontrol dosya bozulmalarını tespit etmeye yardımcı olur.
         */
        if (page.getHeader().getPageId() != pageId) {
            throw new IllegalStateException(
                    "Page ID mismatch. Requested page "
                            + pageId
                            + " but physical page contains ID "
                            + page.getHeader().getPageId()
                            + "."
            );
        }

        return page;
    }

    /**
     * Belirtilen sayfanın dosyada mevcut olup olmadığını döndürür.
     */
    public boolean pageExists(int pageId) throws IOException {

        validatePageId(pageId);
        ensureDataFileReady();

        return bufferPoolManager != null
                ? bufferPoolManager.pageExists(pageId)
                : pageId < getPhysicalPageCount();
    }

    /**
     * Veri dosyasında bulunan fiziksel sayfa sayısını döndürür.
     */
    public int getPageCount() throws IOException {

        if (bufferPoolManager != null) {
            return bufferPoolManager.getPageCount();
        }

        return getPhysicalPageCount();
    }

    public int getPhysicalPageCount() throws IOException {

        ensureDataFileReady();

        long pageAreaSize =
                dataFile.size() - DatabaseHeader.HEADER_SIZE;

        if (pageAreaSize < 0) {
            throw new IllegalStateException(
                    "Data file is smaller than the database header."
            );
        }

        if (pageAreaSize % Page.PAGE_SIZE != 0) {
            throw new IllegalStateException(
                    "Invalid data file size. Page area is not aligned " +
                            "to the physical page size."
            );
        }

        long pageCount =
                pageAreaSize / Page.PAGE_SIZE;

        if (pageCount > Integer.MAX_VALUE) {
            throw new IllegalStateException(
                    "Page count exceeds the supported integer range."
            );
        }

        return (int) pageCount;
    }

    /**
     * Sayfanın veri dosyası içerisindeki fiziksel offsetini hesaplar.
     */
    public long calculatePageOffset(int pageId) {

        validatePageId(pageId);

        try {
            long pageAreaOffset = Math.multiplyExact(
                    (long) pageId,
                    Page.PAGE_SIZE
            );

            return Math.addExact(
                    DatabaseHeader.HEADER_SIZE,
                    pageAreaOffset
            );
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    "Page offset exceeds the supported range.",
                    exception
            );
        }
    }

    /**
     * Veri dosyasındaki değişiklikleri fiziksel diske aktarır.
     */
    public void sync() throws IOException {

        ensureDataFileReady();

        if (bufferPoolManager != null) {
            bufferPoolManager.flushAll();
        }
        dataFile.sync();
    }

    public void writePageToDisk(Page page) throws IOException {
        Objects.requireNonNull(page, "Page cannot be null.");
        ensureDataFileReady();
        int pageId = page.getHeader().getPageId();
        int pageCount = getPhysicalPageCount();
        if (pageId > pageCount) {
            throw new IllegalArgumentException(
                    "Pages must be written sequentially. Expected page ID "
                            + "at most " + pageCount
                            + ", but received " + pageId + "."
            );
        }
        boolean newPage = pageId == pageCount;
        dataFile.write(
                calculatePageOffset(pageId),
                pageSerializer.serialize(page)
        );
        if (newPage) {
            DatabaseHeader databaseHeader = readDatabaseHeader();
            databaseHeader.incrementTotalPages();
            writeDatabaseHeader(databaseHeader);
        }
    }

    public BufferPoolManager getBufferPoolManager() {
        if (bufferPoolManager == null) {
            throw new IllegalStateException(
                    "Page manager has no buffer pool."
            );
        }
        return bufferPoolManager;
    }

    private void ensureDataFileReady() throws IOException {

        if (!dataFile.isOpen()) {
            throw new IllegalStateException(
                    "Data file must be open before page operations."
            );
        }

        if (dataFile.size() < DatabaseHeader.HEADER_SIZE) {
            throw new IllegalStateException(
                    "Database header has not been written yet."
            );
        }
    }

    private void validatePageId(int pageId) {

        if (pageId < 0) {
            throw new IllegalArgumentException(
                    "Page ID cannot be negative."
            );
        }
    }
    private DatabaseHeader readDatabaseHeader()
            throws IOException {

        byte[] headerBytes = dataFile.read(
                0,
                DatabaseHeader.HEADER_SIZE
        );

        return DatabaseHeader.fromBytes(headerBytes);
    }

    private void writeDatabaseHeader(
            DatabaseHeader databaseHeader
    ) throws IOException {

        Objects.requireNonNull(
                databaseHeader,
                "Database header cannot be null."
        );

        dataFile.write(
                0,
                databaseHeader.toBytes()
        );
    }
    public int getHeaderPageCount()
            throws IOException {

        ensureDataFileReady();

        return readDatabaseHeader()
                .getTotalPages();
    }
    /**
     * DatabaseHeader içerisindeki sayfa sayısı ile
     * fiziksel dosyadan hesaplanan sayfa sayısının
     * tutarlı olup olmadığını kontrol eder.
     */
    public boolean isPageCountConsistent()
            throws IOException {

        ensureDataFileReady();

        return getPageCount()
                == getHeaderPageCount();
    }
}
