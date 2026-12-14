# Sprint 01-11 — MVCC Satır Sürümleri

Tarih: 14 Aralık 2026. Temel: Sprint 01-10, `e7ac3c1`.
Dal: `feature/sprint-01-11-mvcc-row-versions`. Uygulama sürümü 1.0.22 olarak korunur.

## Başlangıç mimarisi ve entegrasyon

Başlangıçtaki 2.114 JUnit testi başarıyla çalıştırıldı. Yerel eski v1.0.12 kaynaklarına
dokunulmadan, Sprint 01-10 kaynakları Git nesne kimlikleri doğrulanarak ayrı çalışma kopyasına alındı.

| Bileşen | MVCC ile ilişkisi |
| --- | --- |
| `transaction/TransactionManager` | Mevcut oturum yaşam döngüsü genişletildi; BEGIN, COMMIT, ROLLBACK ve savepoint API'leri korunur. |
| `transaction/TransactionRegistry` | Manager tarafından paylaşılan kimlik/durum/snapshot deposu; bağımsız ikinci transaction yöneticisi değildir. |
| `TransactionRowLockManager` | UPDATE/DELETE için IX + satır X; escalation ve deadlock mekanizması korunur. |
| `TransactionTableReadLockManager`, `TransactionTableWriteLockManager` | Eski veritabanlarında mevcut S/X davranışı; MVCC SERIALIZABLE okumalarında tablo S; INSERT'te tablo X devam eder. |
| `storage/record/RecordManager` | Aynı fiziksel sayfalarda sürüm ekleme, görünür sürümü bulma, geçmiş zincir ve VACUUM. |
| `Record`, `RecordSerializer` | V1 kodlaması korunur; açık bayrak ve format sürümüyle MVCC metadata eklenir. |
| `PageManager`, `BufferPoolManager` | Sürümler normal sayfa yazma, sync, pin/unpin ve eviction yolunu kullanır. |
| `WalManager`, `CrashRecoveryManager` | Fiziksel sayfa imajları ve WAL-before-data sırası korunur. |
| `CheckpointMetadataStore`, `StorageEngine.checkpoint` | Mevcut checkpoint ve redo altyapısı kullanılır. |
| `FreeSpaceMap`, `RecordManager.vacuum` | Güvenle koparılan sürümlerin payload alanı ve slotları tekrar kullanılır. |
| `StorageEngine` | Aynı JVM içindeki motorların WAL/buffer cache tutarlılığı için kısa süreli, yeniden girilebilir veritabanı I/O kilidi. |
| `QueryExecutor`, `StorageQueryDataSource` | SQL yürütmesi mevcut session manager'ına bağlanır; datasource görünür kayıtları alır. |

## Etkinleştirme ve uyumluluk

MVCC mevcut dosyalara zorunlu toplu dönüşüm uygulamaz. JVM'yi
`-Dyekdb.mvcc.enabled=true` ile başlatıp `USE DATABASE ...` çalıştırmak ilgili
veritabanını etkinleştirir. Gömülü kullanımda `TransactionManager.enableMvcc(databaseDirectory)`
aynı ayarı oluşturur. Bundan sonraki `USE DATABASE` ve mevcut veritabanıyla açılan
`QueryExecutor`, kalıcı `mvcc-transactions.log` dosyasını tanır; ayarı tekrar vermek gerekmez.
Etkinleştirme öncesinden açık oturumlar veritabanını yeniden seçmelidir.

Ayar verilmeyen eski veritabanları Sprint 01-10 davranışını sürdürür. Yeni serializer eski
bayrakları byte düzeyinde aynı okur/yazar. MVCC bayrakları yazılmış bir veritabanını eski
YEKDB executable'ıyla açmak desteklenmez; otomatik geri dönüş/downgrade yoktur.

## Transaction kimlikleri ve kalıcı kararlar

Bir veritabanını kullanan session manager'ları tek registry paylaşır. Kimlik ayırma, durum
geçişi ve snapshot oluşturma aynı monitörle korunur. ID'ler veritabanı kapsamında benzersiz
ve artandır; farklı veritabanlarının ID alanları bağımsızdır. MVCC dışındaki session'lar
aynı JVM'deki ortak kimlik alanını paylaşır; artık her oturum 1'den başlamaz.

`mvcc-transactions.log` girdisi 16 byte'tır:

| Alan | Boyut |
| --- | --- |
| Transaction ID | 8 byte, big endian |
| Durum | 4 byte: ACTIVE=0, COMMITTED=1, ROLLED_BACK=2 |
| CRC32 | Önceki 12 byte için 4 byte |

BEGIN, kimliği döndürmeden ACTIVE girdisini force eder. COMMIT, kayıt/sürüm sayfalarının
normal sync işleminden sonra tek kalıcı COMMITTED kararı yazar. Fiziksel sürüm sayfaları
mevcut sistem transaction ID'si 0 ile WAL'a gider; MVCC görünürlüğünün otoritesi bu ayrı
mantıksal karar günlüğüdür. Günlük fiziksel WAL'ın veya checkpoint'in yerine geçmez.

Yeni JVM açılışında son kalıcı ID'nin üzeri kullanılır. Tamamlanmamış ACTIVE kayıtlar
ROLLED_BACK kabul edilir; böylece redo ile gelen commit edilmemiş sürümler görünmez.
Yarım son girdi kesilir. Tam bir girdinin CRC'si bozuksa açılış hata verir. Günlük yazma
hatasından sonra aynı registry yeni karar yazmayı reddeder; yeniden başlatıp recovery gerekir.
Kimlik taşması da hata üretir.

## Sürümlü fiziksel kayıt

V1 dış zarfının ID, bayrak ve uzunluk offsetleri korunur:

| Alan | Boyut / anlam |
| --- | --- |
| Logical record ID | 8 byte; tüm sürümlerde aynı |
| Bayrak | 0/1: V1; 2/3: MVCC; düşük bit fiziksel GC tombstone |
| Data length | 4 byte; MVCC metadata dahil payload uzunluğu |
| MVCC format sürümü | 1 byte, şu an 1; yalnızca bayrak 2/3'te |
| xmin | 8 byte, oluşturma transaction ID |
| xmax | 8 byte; 0 ise silme/yerine geçme işareti yok |
| Previous page / slot | 4 + 4 byte; `(-1, -1)` zincir sonu |
| Row data | Mevcut `RowSerializer` çıktısı |

Ek MVCC metadata 25 byte'tır. `Record.getData()` yalnızca Row payload'ını döndürür;
mevcut RowSerializer ve sorgu projeksiyonları bu yüzden değişmez. Fiziksel adres tipi
aynı `RecordId(pageId, slotId)` olarak kalır. SQL ve kilit kimliği logical record ID'dir.

INSERT, xmin=current ve xmax=0 olan ilk sürümü oluşturur. UPDATE yeni bir fiziksel
sürüm ekler, önceki sürüme fiziksel referans verir ve eski sürümün xmax'ını işaretler.
DELETE yeni veri kopyalamadan görünür sürümün xmax'ını işaretler. `getVersionChain(id)`
geçmişi en yeniden eskiye döndürür. Döngü, kopuk referans, satırlar arası referans ve
birden fazla zincir başı hata üretir.

Eski bir satır ilk UPDATE/DELETE sırasında aynı logical ID ile xmin=0 olan donmuş
sürüme kopyalanır. Eski fiziksel kayıt tombstone olur. Bu yöntem dolu bir V1 sayfasının
yerinde büyümesini gerektirmez. Tüm eski dosyayı yeniden yazan bir migration yapılmaz.

## Snapshot ve görünürlük

Snapshot, transaction'ın kendi ID'sini, exclusive üst ID sınırını ve oluşturulurken
aktif olan ID'lerin değişmez kümesini tutar. Daha sonra commit eden, snapshot alınırken
aktif olan bir işlem o snapshot'a sonradan görünür olmaz.

| Oluşturma/silme işlemi | Snapshot'ta etkisi |
| --- | --- |
| xmin=0 | Etkinleştirme öncesi commit edilmiş sürüm |
| xmin=own ve işlem aktif | Kendi sürümünü okuyabilir |
| xmin COMMITTED, üst sınırdan küçük ve başlangıç aktif kümesinde değil | Oluşturma görünür |
| xmin ACTIVE başka işlem, ROLLED_BACK veya bilinmeyen ID | Oluşturma görünmez |
| xmax=0 | Silme etkisi yok |
| xmax snapshot'ta görünür | Bu sürüm artık görünmez |
| xmax aktif başka işlem, rollback olmuş veya snapshot'tan yeni | Eski sürüm görünür kalır |

Zincir başı görünmezse önceki referanslar takip edilir. READ COMMITTED her dış SQL
statement'ında snapshot'ı yeniler. REPEATABLE READ, BEGIN snapshot'ını tutar. SERIALIZABLE
aynı görünürlüğün yanında mevcut transaction kapsamlı tablo S kilitlerini korur.
READ UNCOMMITTED de MVCC modunda commit edilmemiş başka işlem sürümlerini göstermez.
Autocommit SELECT/EXPLAIN için statement süresince kayıtlı bir read-only snapshot tutulur.

```sql
-- Oturum A
BEGIN ISOLATION LEVEL REPEATABLE READ;
SELECT * FROM users;
-- Oturum B: UPDATE ...; COMMIT;
SELECT * FROM users; -- A eski snapshot'ı okumaya devam eder
COMMIT;
```

## Yazma çakışmaları, rollback ve kısıtlar

MVCC SELECT satır S kilidi almaz; boşta bekleyen bir okuyucu transaction yazıcıyı engellemez.
UPDATE/DELETE yine IX ve satır X alır. INSERT tablo X, escalation ve deadlock temizliği
aynı kalır. Daha yeni commit edilmiş veya başka aktif yazıcıya ait bir baş sürüm varsa
eski snapshot üzerinden yazma reddedilir; işlem yeniden denenmelidir. Böylece sonradan
yazan eski snapshot, önceki commit'i sessizce ezemez.

Fiziksel I/O latch'i statement içindeki motor açma/kapama süresiyle sınırlıdır; tüm
transaction boyunca tutulmaz. Satır X kilidi beklenmeden önce keşif motoru kapatılır;
kilit alınınca yeniden açılır. Bu sıra, bekleyen bir yazıcının diğer işlemin rollback'ini
engellemesini önler. Aynı veritabanına iç içe FK/trigger storage erişimi yeniden girilebilirdir.

Savepoint ve rollback, eklenen sürümü fiziksel tombstone yapar ve önceki xmax'ı geri
yükler. Eski query katmanının yerinde veri undo'su MVCC modunda ikinci kez çalıştırılmaz.
Motor kapanmışsa undo aynı dosyayı normal StorageEngine yoluyla açar. Açık doğrudan storage
kullanımında mevcut PageManager/buffer cache üzerinden undo yapılır.

PRIMARY KEY/UNIQUE denetimleri yalnızca eski okuma snapshot'ına bakmaz; güncel ve diğer
aktif yazıcıların aday anahtarlarını da kontrol eder. FK parent araması güncel commit edilmiş
durumu ve işlemin kendi değişikliklerini kullanır. Snapshot isolation, genel çok satırlı
iş kuralları için SSI/predicate locking garantisi eklemez. Şema silme/değiştirme, aktif
MVCC snapshot'ları bitene kadar reddedilir.

## VACUUM ve alan kullanımı

Mevcut `VACUUM table_name` genişletildi. Bu sprintte horizon bilinçli olarak konservatiftir:
veritabanında herhangi bir aktif snapshot varken fiziksel sürüm temizliği yapılmaz. Böylece
okuyucu geçmişi ve yazıcı/savepoint undo referansları birlikte korunur.

Aktif snapshot kalmadığında her logical ID'nin güncel görünür sürümü tutulur ve previous
referansı sıfırlanır. Diğer sürümler GC tombstone'a dönüştürülür; mevcut vacuum payload'ı
daraltır. Sayfa ve slot numaraları kaydırılmaz. Referansı koparılmış slotlar ve boşalan
payload alanı sonraki sürüm/INSERT yazımlarında yeniden kullanılır. Logical ID yüksek su
seviyesini düşürecek daha büyük ID'li tombstone'u daha küçük ID'li sürümle değiştirmeye izin verilmez.

## Doğrulama

- JUnit 5; ExecutorService, CyclicBarrier, CountDownLatch ve ayrı Thread ile eşzamanlı oturumlar.
- 160 transaction ID'nin 8 paralel session'da benzersiz ve artan üretimi.
- Kendi sürümü, dirty-read engeli, başlangıç aktif kümesi, RC yenileme ve RR eski sürüm okuması.
- INSERT/UPDATE/DELETE, stale-writer reddi, farklı satır yazıcıları ve aynı satırda bekleme/rollback.
- Savepoint, tam rollback, READ ONLY ve kalıcı COMMIT.
- Aktif snapshot ile VACUUM koruması, zincir kısaltma, silinen satır temizliği ve 35 döngüde sabit dosya boyutu.
- Dolu legacy satır migration'ı, eski serializer byte uyumluluğu ve hatalı metadata reddi.
- Tek frame'li BufferPool'da eviction, artan WAL LSN'leri ve checkpoint sonrası yeniden okuma.
- Ayrı JVM'de `Runtime.halt`: commit öncesi çökme, commit sonrası çökme, tekrar recovery,
  yarım günlük, bozuk CRC ve restart sonrası ID yeniden kullanılmaması.
- Sprint 01-10 satır/tablo kilitleme testleri dahil tüm regresyon paketi.

Kesin test sonucu ve dosya listesi [doğrulama raporundadır](../Benchmarks/Sprint_01-11_Validation.md).

## Bilinen sınırlar

1. Etkinleştirme veritabanı bazında opt-in'dir; eski veritabanları sessizce dönüştürülmez.
2. MVCC tablolarında eski head-pointer B+ tree erişimi ve mutation index bakımı devre dışıdır;
   SELECT/EXPLAIN doğruluk için görünürlük taraması kullanır. Sürüm duyarlı indeksleme bu sprintin teslimi değildir.
3. VACUUM aktif tek bir snapshot varken bile temizliği erteler. Transaction günlüğü bu sprintte küçültülmez.
4. Fiziksel I/O aynı veritabanında seri latch kullanır; okuyucu transaction ile yazıcı transaction
   birbirini bekletmez, fakat fiziksel statement I/O'su tam paralel değildir.
5. Çok süreçli eşzamanlı dosya erişimi, SSI ve predicate locking eklenmemiştir.
6. Sürüm dahil kayıt boyutu bir sayfanın payload kapasitesini aşamaz; taşan satır sayfaları eklenmemiştir.

Merge, push ve release bu çalışma kapsamında yapılmaz.
