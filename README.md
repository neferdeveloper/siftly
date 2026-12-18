# Siftly

Galerinizi kaydırarak temizleyen çevrimdışı Android uygulaması: sola kaydır sil, sağa kaydır sakla.
İnternet izni yoktur; tüm işlemler cihazda yapılır.

## Özellikler

- **Kaydırma akışı:** karışık (fotoğraf + video), yalnız fotoğraf veya yalnız video modları.
- **Çöp kutusu:** silinenler önce çöp kutusuna gider; süre dolunca onayla kalıcı silinir.
- **Geri al:** yanlış kararları tek dokunuşla geri alın.
- **Favoriler / saklananlar:** sağa kaydırdıklarınız belirli süre gizlenir, sıfırlanabilir.
- **Tarih aralığı:** incelemeye belirli bir tarihten başlama veya aralık seçme.
- **Düzenleyici:** kırpma (dikdörtgen, döndürme), PNG/JPEG/WebP koruyarak üzerine kaydetme.
- **Yerel yapay zekâ ile arama:** TinyCLIP tabanlı sahne etiketleme ve metinle görsel arama
  (`scenes.onnx` modeli uygulamaya gömülüdür, çevrimdışı çalışır).
- **Ayarlar:** saklama süresi, kaydırma hassasiyeti, otomatik silme onayı, çöp kutusu süresi.
- Modern Android 13+ fotoğraf/video izinleri; eski sürümler için uyumluluk.
- Arayüz yazı tipleri Imperial Script ve Lexend'dir (SIL OFL 1.1).

## İndirme

Releases bölümündeki APK dosyaları:

- `Siftly-arm64.apk` — çoğu modern telefon (arm64-v8a)
- `Siftly-universal.apk` — tüm mimariler

> Not: APK'lar depodaki örnek imza bilgileri olmadan debug anahtarıyla imzalanmıştır.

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

Siftly’nin kendi kaynak kodu MIT lisanslıdır — ayrıntılar için [LICENSE](LICENSE) dosyasına bakın.
Üçüncü taraf bileşenler: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Yeni derlemelerde özgün UI sesleri kullanılır. Paket içeriğini doğrulamak için
`python tools/check_apk_licenses.py <apk-yolu>` çalıştırılabilir.
