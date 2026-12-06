package com.yekdb.index.persistence;

import com.yekdb.index.Index;
import com.yekdb.index.IndexManager;
import com.yekdb.index.RecordPointer;
import com.yekdb.index.bplustree.BPlusTreeInternalNode;
import com.yekdb.index.bplustree.BPlusTreeNode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32C;

/**
 * B+ Tree katalogunu sabit boyutlu, checksum'li indeks sayfalarinda saklar.
 *
 * <p>Dosya header'i root page kimligini ve generation degerini tutar. Her
 * mutasyon once indeks WAL'ina tam bir sonraki sayfa goruntusu olarak yazilir
 * ve force edilir; bundan sonra indeks dosyasi atomik olarak degistirilir.
 * Acilista commit isareti eksik kalan son goruntu yeniden uygulanir. Bu redo
 * islemi generation tabanli oldugu icin idempotent'tir.</p>
 */
public final class PersistentIndexStore {

    public static final String INDEX_DIRECTORY = "indexes";
    public static final String INDEX_FILE_NAME = "catalog.yki";
    public static final String WAL_FILE_NAME = "catalog.yki.wal";

    private static final int FILE_MAGIC = 0x594B4958; // YKIX
    private static final short FILE_VERSION = 1;
    private static final int FILE_HEADER_SIZE = 64;
    private static final int ROOT_PAGE_ID = 0;

    private static final int PAGE_MAGIC = 0x594B4950; // YKIP
    private static final int PAGE_SIZE = 4096;
    private static final int PAGE_HEADER_SIZE = 32;
    private static final int PAGE_PAYLOAD_SIZE = PAGE_SIZE - PAGE_HEADER_SIZE;

    private static final int WAL_MAGIC = 0x594B4957; // YKIW
    private static final short WAL_VERSION = 1;
    private static final int WAL_HEADER_SIZE = 16;
    private static final byte WAL_IMAGE = 1;
    private static final byte WAL_COMMIT = 2;
    private static final int WAL_BODY_HEADER_SIZE = 20;

    private final Path directory;
    private final Path indexPath;
    private final Path walPath;
    private long generation;
    private int structuralNodeCount;

    public PersistentIndexStore(Path databasePath) {
        Objects.requireNonNull(databasePath, "Database path cannot be null.");
        directory = databasePath.resolve(INDEX_DIRECTORY);
        indexPath = directory.resolve(INDEX_FILE_NAME);
        walPath = directory.resolve(WAL_FILE_NAME);
    }

    public synchronized IndexManager load() {
        try {
            Files.createDirectories(directory);
            recover();
            if (Files.notExists(indexPath)) {
                generation = 0;
                structuralNodeCount = 0;
                return null;
            }
            DecodedFile decoded = decodeFile(Files.readAllBytes(indexPath));
            IndexManager manager = deserialize(decoded.payload());
            validateLogicalIntegrity(manager);
            generation = decoded.generation();
            structuralNodeCount = countNodes(manager);
            return manager;
        } catch (IOException | ClassNotFoundException exception) {
            throw new IndexPersistenceException(
                    "Persistent B+ Tree indexes could not be loaded.", exception);
        }
    }

    public synchronized void save(IndexManager manager) {
        Objects.requireNonNull(manager, "Index manager cannot be null.");
        try {
            Files.createDirectories(directory);
            byte[] payload = serialize(manager);
            long nextGeneration = Math.addExact(generation, 1);
            byte[] image = encodeFile(nextGeneration, payload);
            int nextNodeCount = countNodes(manager);
            WalOperation operation = classifyOperation(nextNodeCount, manager.size());

            appendWalImage(nextGeneration, operation, image);
            replaceIndexFile(image);
            appendWalCommit(nextGeneration, operation);

            generation = nextGeneration;
            structuralNodeCount = nextNodeCount;
        } catch (IOException exception) {
            throw new IndexPersistenceException(
                    "Persistent B+ Tree indexes could not be saved.", exception);
        }
    }

    public synchronized IndexIntegrityReport verifyIntegrity() {
        try {
            recover();
            if (Files.notExists(indexPath)) {
                return new IndexIntegrityReport(0, 0, 0, 0, 0);
            }
            DecodedFile decoded = decodeFile(Files.readAllBytes(indexPath));
            IndexManager manager = deserialize(decoded.payload());
            validateLogicalIntegrity(manager);
            long keys = 0;
            long pointers = 0;
            for (Index<?> index : manager.getAllIndexes().values()) {
                keys += index.size();
                pointers += index.pointerCount();
            }
            return new IndexIntegrityReport(
                    decoded.generation(), decoded.pageCount(), manager.size(), keys, pointers);
        } catch (IOException | ClassNotFoundException exception) {
            throw new IndexPersistenceException(
                    "Persistent B+ Tree integrity check failed.", exception);
        }
    }

    /**
     * Veri checkpoint'i sonrasinda indeks WAL'ini son tam generation'a indirger.
     * Indeks dosyasi zaten force edilmis oldugu icin WAL yenilemesi sirasindaki
     * bir crash en fazla ayni generation'in tekrar uygulanmasina yol acar.
     */
    public synchronized void checkpoint() {
        try {
            if (Files.notExists(indexPath)) {
                return;
            }
            byte[] image = Files.readAllBytes(indexPath);
            DecodedFile decoded = decodeFile(image);
            Files.deleteIfExists(walPath);
            appendWalImage(decoded.generation(), WalOperation.CATALOG, image);
            appendWalCommit(decoded.generation(), WalOperation.CATALOG);
        } catch (IOException exception) {
            throw new IndexPersistenceException(
                    "Persistent index checkpoint failed.", exception);
        }
    }

    public Path getIndexPath() {
        return indexPath;
    }

    public Path getWalPath() {
        return walPath;
    }

    private void recover() throws IOException {
        if (Files.notExists(walPath)) {
            return;
        }
        WalScan scan = scanWal();
        if (scan.latestImage() == null) {
            return;
        }

        long diskGeneration = readGenerationIfValid();
        if (diskGeneration < scan.latestImage().generation()) {
            replaceIndexFile(scan.latestImage().image());
        }

        if (scan.latestCommitGeneration() < scan.latestImage().generation()) {
            appendWalCommit(
                    scan.latestImage().generation(), scan.latestImage().operation());
        }
    }

    private long readGenerationIfValid() {
        if (Files.notExists(indexPath)) {
            return -1;
        }
        try {
            return decodeFile(Files.readAllBytes(indexPath)).generation();
        } catch (RuntimeException | IOException exception) {
            return -1;
        }
    }

    private byte[] serialize(IndexManager manager) throws IOException {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(manager);
            output.flush();
            return bytes.toByteArray();
        }
    }

    private IndexManager deserialize(byte[] payload)
            throws IOException, ClassNotFoundException {
        try (ObjectInputStream input = new ObjectInputStream(
                new ByteArrayInputStream(payload))) {
            Object value = input.readObject();
            if (!(value instanceof IndexManager manager)) {
                throw new IndexPersistenceException(
                        "Persistent index payload does not contain an IndexManager.");
            }
            if (input.read() != -1) {
                throw new IndexPersistenceException(
                        "Persistent index payload contains trailing data.");
            }
            return manager;
        }
    }

    private byte[] encodeFile(long nextGeneration, byte[] payload) {
        int pageCount = Math.max(1,
                (payload.length + PAGE_PAYLOAD_SIZE - 1) / PAGE_PAYLOAD_SIZE);
        ByteBuffer file = ByteBuffer.allocate(FILE_HEADER_SIZE + pageCount * PAGE_SIZE)
                .order(ByteOrder.BIG_ENDIAN);

        file.putInt(FILE_MAGIC);
        file.putShort(FILE_VERSION);
        file.putShort((short) FILE_HEADER_SIZE);
        file.putLong(nextGeneration);
        file.putInt(ROOT_PAGE_ID);
        file.putInt(pageCount);
        file.putLong(payload.length);
        file.putInt(checksum(payload));
        file.putInt(0);
        while (file.position() < FILE_HEADER_SIZE) {
            file.put((byte) 0);
        }
        byte[] image = file.array();
        putInt(image, 36, checksum(Arrays.copyOf(image, 36)));

        int payloadOffset = 0;
        for (int pageId = 0; pageId < pageCount; pageId++) {
            int pageOffset = FILE_HEADER_SIZE + pageId * PAGE_SIZE;
            int length = Math.min(PAGE_PAYLOAD_SIZE, payload.length - payloadOffset);
            byte[] chunk = Arrays.copyOfRange(
                    payload, payloadOffset, payloadOffset + Math.max(length, 0));
            ByteBuffer page = ByteBuffer.wrap(image, pageOffset, PAGE_SIZE)
                    .slice().order(ByteOrder.BIG_ENDIAN);
            page.putInt(PAGE_MAGIC);
            page.putInt(pageId);
            page.putInt(pageId + 1 < pageCount ? pageId + 1 : -1);
            page.putInt(Math.max(length, 0));
            page.putLong(nextGeneration);
            page.putInt(checksum(chunk));
            page.putInt(0);
            if (length > 0) {
                page.put(chunk);
                payloadOffset += length;
            }
        }
        return image;
    }

    private DecodedFile decodeFile(byte[] bytes) {
        if (bytes.length < FILE_HEADER_SIZE) {
            throw corrupt("Index metadata header is truncated.");
        }
        ByteBuffer header = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        if (header.getInt() != FILE_MAGIC) {
            throw corrupt("Invalid index metadata magic number.");
        }
        if (header.getShort() != FILE_VERSION) {
            throw corrupt("Unsupported index metadata version.");
        }
        if (Short.toUnsignedInt(header.getShort()) != FILE_HEADER_SIZE) {
            throw corrupt("Invalid index metadata header size.");
        }
        long fileGeneration = header.getLong();
        int rootPageId = header.getInt();
        int pageCount = header.getInt();
        long payloadLengthLong = header.getLong();
        int payloadChecksum = header.getInt();
        int headerChecksum = header.getInt();
        if (fileGeneration <= 0 || rootPageId != ROOT_PAGE_ID || pageCount <= 0
                || payloadLengthLong < 0 || payloadLengthLong > Integer.MAX_VALUE) {
            throw corrupt("Invalid root page metadata.");
        }
        if (headerChecksum != checksum(Arrays.copyOf(bytes, 36))) {
            throw corrupt("Index metadata checksum mismatch.");
        }
        if (bytes.length != FILE_HEADER_SIZE + pageCount * PAGE_SIZE) {
            throw corrupt("Index page area is not aligned.");
        }

        int payloadLength = (int) payloadLengthLong;
        ByteArrayOutputStream payload = new ByteArrayOutputStream(payloadLength);
        int expectedPageId = rootPageId;
        for (int i = 0; i < pageCount; i++) {
            int pageOffset = FILE_HEADER_SIZE + expectedPageId * PAGE_SIZE;
            ByteBuffer page = ByteBuffer.wrap(bytes, pageOffset, PAGE_SIZE)
                    .slice().order(ByteOrder.BIG_ENDIAN);
            if (page.getInt() != PAGE_MAGIC || page.getInt() != expectedPageId) {
                throw corrupt("Invalid persistent index page identity.");
            }
            int nextPageId = page.getInt();
            int length = page.getInt();
            long pageGeneration = page.getLong();
            int pageChecksum = page.getInt();
            page.getInt();
            if (length < 0 || length > PAGE_PAYLOAD_SIZE
                    || pageGeneration != fileGeneration) {
                throw corrupt("Invalid persistent index page header.");
            }
            byte[] chunk = new byte[length];
            page.get(chunk);
            if (pageChecksum != checksum(chunk)) {
                throw corrupt("Persistent index page checksum mismatch.");
            }
            payload.writeBytes(chunk);
            int expectedNext = i + 1 < pageCount ? expectedPageId + 1 : -1;
            if (nextPageId != expectedNext) {
                throw corrupt("Persistent index page chain is broken.");
            }
            expectedPageId = nextPageId;
        }
        byte[] payloadBytes = payload.toByteArray();
        if (payloadBytes.length != payloadLength
                || checksum(payloadBytes) != payloadChecksum) {
            throw corrupt("Persistent index payload checksum mismatch.");
        }
        return new DecodedFile(fileGeneration, pageCount, payloadBytes);
    }

    private void validateLogicalIntegrity(IndexManager manager) {
        for (Map.Entry<String, Index<?>> entry : manager.getAllIndexes().entrySet()) {
            Index<?> index = entry.getValue();
            if (!entry.getKey().equals(index.getMetadata().getIndexName())) {
                throw corrupt("Index catalog key does not match index metadata.");
            }
            Comparable<?> previous = null;
            long pointers = 0;
            for (Map.Entry<?, ? extends List<RecordPointer>> item
                    : index.getAllEntries().entrySet()) {
                if (previous != null && compare(previous, item.getKey()) >= 0) {
                    throw corrupt("B+ Tree keys are not strictly ordered.");
                }
                previous = (Comparable<?>) item.getKey();
                if (item.getValue().isEmpty()) {
                    throw corrupt("B+ Tree leaf contains an empty pointer bucket.");
                }
                pointers += item.getValue().size();
            }
            if (pointers != index.pointerCount()) {
                throw corrupt("B+ Tree pointer count is inconsistent.");
            }
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private int compare(Comparable left, Object right) {
        return left.compareTo(right);
    }

    private int countNodes(IndexManager manager) {
        int count = 0;
        for (Index<?> index : manager.getAllIndexes().values()) {
            count += countNode(index.getTreeRoot());
        }
        return count;
    }

    private int countNode(BPlusTreeNode<?> node) {
        if (node.isLeaf()) {
            return 1;
        }
        int count = 1;
        for (BPlusTreeNode<?> child
                : ((BPlusTreeInternalNode<?>) node).getChildren()) {
            count += countNode(child);
        }
        return count;
    }

    private WalOperation classifyOperation(int nextNodeCount, int indexCount) {
        if (indexCount == 0 || structuralNodeCount == 0) {
            return WalOperation.CATALOG;
        }
        if (nextNodeCount > structuralNodeCount) {
            return WalOperation.SPLIT;
        }
        if (nextNodeCount < structuralNodeCount) {
            return WalOperation.MERGE;
        }
        return WalOperation.MUTATION;
    }

    private void appendWalImage(
            long recordGeneration, WalOperation operation, byte[] image)
            throws IOException {
        appendWalRecord(WAL_IMAGE, operation, recordGeneration, image);
    }

    private void appendWalCommit(long recordGeneration, WalOperation operation)
            throws IOException {
        appendWalRecord(WAL_COMMIT, operation, recordGeneration, new byte[0]);
    }

    private void appendWalRecord(
            byte type, WalOperation operation, long recordGeneration, byte[] payload)
            throws IOException {
        ensureWalHeader();
        int bodyLength = WAL_BODY_HEADER_SIZE + payload.length;
        ByteBuffer record = ByteBuffer.allocate(Integer.BYTES + bodyLength)
                .order(ByteOrder.BIG_ENDIAN);
        record.putInt(bodyLength);
        record.put(type);
        record.put(operation.code);
        record.putShort((short) 0);
        record.putLong(recordGeneration);
        record.putInt(payload.length);
        record.putInt(checksum(payload));
        record.put(payload);
        record.flip();
        try (FileChannel channel = FileChannel.open(
                walPath, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            while (record.hasRemaining()) {
                channel.write(record);
            }
            channel.force(true);
        }
    }

    private void ensureWalHeader() throws IOException {
        Files.createDirectories(directory);
        if (Files.notExists(walPath) || Files.size(walPath) == 0) {
            ByteBuffer header = ByteBuffer.allocate(WAL_HEADER_SIZE)
                    .order(ByteOrder.BIG_ENDIAN);
            header.putInt(WAL_MAGIC);
            header.putShort(WAL_VERSION);
            header.putShort((short) WAL_HEADER_SIZE);
            header.putLong(0L);
            header.flip();
            try (FileChannel channel = FileChannel.open(
                    walPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                while (header.hasRemaining()) {
                    channel.write(header);
                }
                channel.force(true);
            }
        }
    }

    private WalScan scanWal() throws IOException {
        byte[] bytes = Files.readAllBytes(walPath);
        if (bytes.length < WAL_HEADER_SIZE) {
            throw corrupt("Index WAL header is truncated.");
        }
        ByteBuffer input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        if (input.getInt() != WAL_MAGIC || input.getShort() != WAL_VERSION
                || Short.toUnsignedInt(input.getShort()) != WAL_HEADER_SIZE) {
            throw corrupt("Invalid index WAL header.");
        }
        input.getLong();
        WalImage latest = null;
        long latestCommit = 0;
        int validEnd = WAL_HEADER_SIZE;
        while (input.remaining() >= Integer.BYTES) {
            int recordStart = input.position();
            int bodyLength = input.getInt();
            if (bodyLength < WAL_BODY_HEADER_SIZE || bodyLength > input.remaining()) {
                break;
            }
            int bodyEnd = input.position() + bodyLength;
            byte type = input.get();
            WalOperation operation = WalOperation.fromCode(input.get());
            input.getShort();
            long recordGeneration = input.getLong();
            int payloadLength = input.getInt();
            int payloadChecksum = input.getInt();
            if (recordGeneration <= 0 || payloadLength < 0
                    || payloadLength != bodyLength - WAL_BODY_HEADER_SIZE) {
                throw corrupt("Invalid index WAL record.");
            }
            byte[] payload = new byte[payloadLength];
            input.get(payload);
            if (checksum(payload) != payloadChecksum) {
                throw corrupt("Index WAL record checksum mismatch.");
            }
            if (type == WAL_IMAGE) {
                decodeFile(payload);
                latest = new WalImage(recordGeneration, operation, payload);
            } else if (type == WAL_COMMIT) {
                if (payloadLength != 0) {
                    throw corrupt("Index WAL commit contains a payload.");
                }
                latestCommit = Math.max(latestCommit, recordGeneration);
            } else {
                throw corrupt("Unknown index WAL record type.");
            }
            input.position(bodyEnd);
            validEnd = input.position();
            if (validEnd <= recordStart) {
                throw corrupt("Index WAL did not advance.");
            }
        }
        if (validEnd < bytes.length) {
            try (FileChannel channel = FileChannel.open(walPath, StandardOpenOption.WRITE)) {
                channel.truncate(validEnd);
                channel.force(true);
            }
        }
        return new WalScan(latest, latestCommit);
    }

    private void replaceIndexFile(byte[] image) throws IOException {
        Path temporary = directory.resolve(INDEX_FILE_NAME + ".tmp");
        try (FileChannel channel = FileChannel.open(
                temporary, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(image);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
        try {
            Files.move(temporary, indexPath, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, indexPath, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static int checksum(byte[] bytes) {
        CRC32C crc = new CRC32C();
        crc.update(bytes, 0, bytes.length);
        return (int) crc.getValue();
    }

    private static void putInt(byte[] bytes, int offset, int value) {
        ByteBuffer.wrap(bytes, offset, Integer.BYTES)
                .order(ByteOrder.BIG_ENDIAN).putInt(value);
    }

    private static IndexPersistenceException corrupt(String message) {
        return new IndexPersistenceException(message);
    }

    private record DecodedFile(long generation, int pageCount, byte[] payload) {
    }

    private record WalImage(long generation, WalOperation operation, byte[] image) {
    }

    private record WalScan(WalImage latestImage, long latestCommitGeneration) {
    }

    private enum WalOperation {
        MUTATION((byte) 1), SPLIT((byte) 2), MERGE((byte) 3), CATALOG((byte) 4);

        private final byte code;

        WalOperation(byte code) {
            this.code = code;
        }

        private static WalOperation fromCode(byte code) {
            for (WalOperation value : values()) {
                if (value.code == code) {
                    return value;
                }
            }
            throw corrupt("Unknown index WAL operation.");
        }
    }
}
