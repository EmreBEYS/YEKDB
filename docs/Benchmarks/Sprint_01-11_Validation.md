# Sprint 01-11 — Doğrulama Raporu

Tarih: 14 Aralık 2026.
Temel: `e7ac3c1e6b8bbf7e3536731e18e97e1ef79e9343` — merged Sprint 01-10.
Dal: `feature/sprint-01-11-mvcc-row-versions`.
Conventional Commit: `feat(mvcc): implement sprint 01-11 row versions and snapshot visibility`.

## Ortam ve sonuç

Java: Temurin OpenJDK 21.0.11. Maven: 3.9.16. Test: JUnit Jupiter 5.11.4.
Doğrulama Windows üzerinde, Maven'ın yerel dependency cache'iyle offline çalıştırıldı.

| Çalıştırma | Test | Başarılı | Başarısız | Hata | Atlanan |
| --- | ---: | ---: | ---: | ---: | ---: |
| Değişiklik öncesi Sprint 01-10 | 2.114 | 2.114 | 0 | 0 | 0 |
| Sprint 01-11 tam regresyon | 2.154 | 2.154 | 0 | 0 | 0 |
| Yeni MVCC testleri (tam pakete dahil) | 40 | 40 | 0 | 0 | 0 |

`mvn -o test` başarılıdır. `mvn -o -DskipTests package` ayrıca başarılıdır;
ikinci komutun test çalıştırdığı iddia edilmez. Son kontrol `mvn -o clean verify` ile
eski derleme çıktıları temizlenerek test ve JAR üretimini birlikte doğrular.
Uygulama sürümü 1.0.22 olarak korunmuştur; JAR üretimi release yayınlama değildir.

| Yeni test sınıfı | Test sayısı | Kapsam |
| --- | ---: | --- |
| `MvccSqlIntegrationTest` | 22 | RC/RR görünürlük, dirty-read engeli, eski snapshot, aynı/farklı satır yazıcıları, Thread/ExecutorService, savepoint, rollback, PK, READ ONLY, VACUUM, migration ve şema koruması |
| `MvccStorageCompatibilityTest` | 2 | Tek frame eviction, WAL LSN, checkpoint/reopen, doğrudan storage undo ve fiziksel eski sürüm adresi |
| `VersionedRowFormatTest` | 5 | MVCC metadata, V1 byte uyumluluğu, tombstone, bozuk format ve defensive copy |
| `MvccRestartTest` | 5 | Ayrı JVM'de commit öncesi/sonrası halt, tekrar recovery, yarım günlük, bozuk CRC ve kalıcı ID high-water mark |
| `MvccTransactionTest` | 6 | 8 session'da 160 ID, snapshot aktif kümesi, visibility matrisi, rollback hatası ve domain sınırları |

Paralel okuyucu/farklı satır yazıcı testi beş JUnit tekrarı içerir. Bekleyen yazıcı testi
lock-manager kuyruğunu gözleyip rollback'i ancak bekleme doğrulandıktan sonra başlatır.
Restart testleri yeni JVM süreçleri kullandığı için sonuçlar paylaşılan bellek cache'ine dayanmaz.

## Tamamlanma kriterleri

| Kriter | Kanıt |
| --- | --- |
| Transaction ID yönetimi | Paralel benzersizlik/artış; kalıcı günlükten restart sonrası ID artışı |
| Versioned row format | V1/V2 serializer round-trip ve eski byte formatının birebir korunması |
| Sürüm zinciri | Aynı logical ID, previous fiziksel RecordId, geçmiş okuma ve vacuum sonrası tek sürüm |
| Visibility/snapshot | Kendi yazımı, aktif/rollback sürümleri, üst sınır ve başlangıç aktif kümesi |
| Eşzamanlı okuma/yazma | Reader transaction açıkken writer tamamlanması; stale-writer reddi; paralel session'lar |
| Rollback/savepoint | Önceki xmax ve sürümün geri gelmesi; eski fiziksel adresin korunması |
| VACUUM | Pinned geçmiş korunur; snapshot bitince silinen/eski sürümler temizlenir; 35 döngüde sabit dosya boyutu |
| Row/table locking | Sprint 01-10 regresyonları ve MVCC bekleyen satır yazıcısı testi |
| WAL/BufferPool/checkpoint | Tek frame eviction, WAL sayfa kayıtları, artan LSN, checkpoint ve yeni JVM recovery |
| Regresyon | 2.154 testte 0 başarısız / 0 hata |
| Dokümantasyon | README, ROADMAP, PROGRESS, Türkçe teknik tasarım ve bu rapor |

Eski beş test dosyasında her yeni session'ın ID=1 olacağı varsayımı kaldırıldı.
Yerine pozitif kimlik, BEGIN/COMMIT/ROLLBACK log kimliğinin eşleşmesi ve mevcut durum/sayaç
beklentileri korunur. Yeni paralel test kimlik benzersizliğini ayrıca denetler.

## Değişen dosyalar

Toplam **30 dosya**: 14 üretim kaynağı, 11 test/helper kaynağı ve 5 belge.

### Üretim kaynakları

- `src/main/java/com/yekdb/constraint/ConstraintValidator.java`
- `src/main/java/com/yekdb/query/executor/ForeignKeyInsertValidator.java`
- `src/main/java/com/yekdb/query/executor/QueryExecutor.java`
- `src/main/java/com/yekdb/query/executor/TableMutationExecutionSupport.java`
- `src/main/java/com/yekdb/storage/StorageEngine.java`
- `src/main/java/com/yekdb/storage/record/Record.java`
- `src/main/java/com/yekdb/storage/record/RecordManager.java`
- `src/main/java/com/yekdb/storage/record/RecordSerializer.java`
- `src/main/java/com/yekdb/storage/record/VersionedRow.java` — yeni
- `src/main/java/com/yekdb/storage/record/page/PageManager.java`
- `src/main/java/com/yekdb/transaction/TransactionManager.java`
- `src/main/java/com/yekdb/transaction/TransactionRegistry.java` — yeni
- `src/main/java/com/yekdb/transaction/MvccSnapshot.java` — yeni
- `src/main/java/com/yekdb/transaction/MvccVisibilityManager.java` — yeni

### Test kaynakları

- `src/test/java/com/yekdb/query/executor/MvccSqlIntegrationTest.java` — yeni
- `src/test/java/com/yekdb/query/executor/QueryExecutorTransactionDurabilityTest.java`
- `src/test/java/com/yekdb/query/executor/QueryExecutorTransactionStatusTest.java`
- `src/test/java/com/yekdb/query/executor/QueryExecutorTransactionTest.java`
- `src/test/java/com/yekdb/storage/record/MvccStorageCompatibilityTest.java` — yeni
- `src/test/java/com/yekdb/storage/record/VersionedRowFormatTest.java` — yeni
- `src/test/java/com/yekdb/transaction/MvccRestartProbe.java` — yeni JVM helper'ı
- `src/test/java/com/yekdb/transaction/MvccRestartTest.java` — yeni
- `src/test/java/com/yekdb/transaction/MvccTransactionTest.java` — yeni
- `src/test/java/com/yekdb/transaction/TransactionDurabilityLogRecoveryTest.java`
- `src/test/java/com/yekdb/transaction/TransactionManagerTest.java`

### Belgeler

- `README.md`
- `ROADMAP.md` — yeni; kökte mevcut değildi
- `PROGRESS.md` — yeni; kökte mevcut değildi
- `docs/Design/YEKDB_01-11_MVCC_Row_Versions.md` — yeni
- `docs/Benchmarks/Sprint_01-11_Validation.md` — yeni

## Bilinen kısıtlar

- MVCC veritabanı bazında opt-in; etkinleştirmek için JVM'de `-Dyekdb.mvcc.enabled=true`
  ve ardından `USE DATABASE ...`. Kalıcı günlük sonraki açılışlarda modu hatırlar.
- MVCC modunda eski head-pointer indeksleri kullanılmaz veya güncellenmez; sorgular görünürlük
  taramasına döner. Sürüm duyarlı indeksleme tamamlanmış sayılmaz.
- Aktif herhangi bir snapshot varsa VACUUM temizliği erteler; transaction günlüğü küçültülmez.
- Aynı veritabanındaki fiziksel I/O kısa süreli seri latch kullanır. Transaction'ların snapshot
  okuması yazıcıyı transaction boyunca engellemez; tüm fiziksel I/O'nun paralel olduğu iddia edilmez.
- Çok süreçli eşzamanlı erişim, SSI/predicate locking ve tek sayfayı aşan satırlar desteklenmez.
- MVCC bayrakları yazıldıktan sonra eski YEKDB binary'sine dosya downgrade'i desteklenmez.

Eski masaüstü kaynak kopyası değiştirilmedi. Çalışma kopyası belirtilen feature dalındadır.
Ana dala birleştirme, GitHub push ve yeni release yapılmadı.
