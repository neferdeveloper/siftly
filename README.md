# Siftly

![Siftly: ana sayfa ve kaydırma ekranı](docs/kapak.webp)

Galerinizi kaydırarak temizleyen çevrimdışı Android uygulaması: sola kaydır sil, sağa kaydır sakla.
İnternet izni yoktur; tüm işlemler cihazda yapılır.

## Gizlilik ve Android yedekleri

Android bulut yedekleme ve cihazlar arası uygulama verisi aktarımına yalnızca görünüm tercihi dahildir. Medya URI'leri, etiketler, saklama/çöp kutusu kararları, tarama önbellekleri ve bunlarla aynı dosyada bulunan kaydırma ayarları cihazda kalır. Uygulamayı kaldırıp yeniden kurduğunuzda veya başka bir cihaza geçerken bu verilerin ve ayarların uygulama yedeğinden geri gelmesi beklenmemelidir. Bu kural mevcut cihazdaki verileri silmez; Android'in galeri fotoğraf/video yedekleri ayrı yönetilir.

Yedekleme izin listesinin güvenlik kontrolü: `python tools/check_backup_rules.py` (Python 3; Android cihazı gerektirmez).

## Ekranlar

<p>
  <img src="docs/ekran-1.webp" width="260" alt="Siftly: ana sayfa ve kaydırma ekranı 1" />
  <img src="docs/ekran-2.webp" width="260" alt="Siftly: ana sayfa ve kaydırma ekranı 2" />
</p>

## Özellikler

- **Kaydırma akışı:** karışık (fotoğraf + video), yalnız fotoğraf veya yalnız video modları.
- **Çöp kutusu:** silinenler önce çöp kutusuna gider; süre dolunca onayla kalıcı silinir.
- **Geri al:** yanlış kararları tek dokunuşla geri alın.
- **Favoriler / saklananlar:** sağa kaydırdıklarınız belirli süre gizlenir, sıfırlanabilir.
- **Tarih aralığı:** incelemeye belirli bir tarihten başlama veya aralık seçme.
- **Düzenleyici:** kırpma (dikdörtgen, döndürme), PNG/JPEG/WebP koruyarak üzerine kaydetme.
- **Yerel yapay zekâ ile arama:** TinyCLIP tabanlı sahne etiketleme ve metinle görsel arama
  (`scenes.onnx` modeli uygulamaya gömülüdür, çevrimdışı çalışır).
- **Benzer görüntüler:** birbirine benzeyen fotoğrafları bulup yan yana gösterir.
- **Mizah araması:** kaydettiğiniz komik görselleri sahneye veya üzerindeki yazıya göre bulur.
- **Ayarlar:** saklama süresi, kaydırma hassasiyeti, otomatik silme onayı, çöp kutusu süresi.
- Modern Android 13+ fotoğraf/video izinleri; eski sürümler için uyumluluk.
- Arayüz yazı tipleri Imperial Script ve Lexend'dir (SIL OFL 1.1).

## İndirme

Releases bölümündeki APK dosyaları:

- `Siftly-<sürüm>-universal.apk` — tüm mimariler

> Not: Yerel imzalama bilgileri olmadan kaynak koddan derlenen APK debug anahtarıyla imzalanır. Resmî GitHub Releases sürümlerinde mevcut yayın imzası korunur.

## Derleme

Gereksinimler: JDK 17, Android SDK 34, NDK `28.2.13676358`.

```powershell
.\gradlew.bat assembleRelease
```

İmzalı sürüm için depo kökünde `signing.properties` oluşturun (`signing.properties.example`
dosyasını kopyalayın) ve keystore dosyanızı `storeFile` ile belirtin. Dosya yoksa release derlemesi
debug anahtarıyla imzalanır.

## Gizlilik

- `AndroidManifest.xml` içinde `INTERNET` ve `ACCESS_NETWORK_STATE` izinleri SDK'lardan gelen
  izinlerle birlikte kaldırılmıştır; uygulama ağ erişimi istemez.
- OCR (ML Kit) ve sahne arama (TinyCLIP) tamamen cihaz üzerinde çalışır.
- Çöp kutusu yalnızca uygulama açılışında kontrol edilir; kalıcı silme için sistem onayı istenir.

## Lisans

MIT — ayrıntılar için [LICENSE](LICENSE) dosyasına bakın.
Üçüncü taraf bileşenler: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
