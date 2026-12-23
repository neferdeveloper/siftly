# Siftly’de mizah arama

Ana sayfadan **Mizah ara** bölümünü aç. Dosya adları, albümler ve daha önce eklediğin etiketler hemen aranabilir. Videoları kaydırırken atladıkların da burada görünür. Uygulamanın çöp kutusundaki öğeler aramaya katılmaz.

## İçerikten arama

1. **Tara** düğmesine dokun ve video ya da fotoğraf grubunu seç. Tarama, arama metninden ve filtrelerden bağımsız olarak en son değiştirilen dosyalardan başlar.
2. **İsmail Kartal Iron Man videosu** gibi bir tarif gir. Türkçe harfler ve kelime sırası esnektir. `ironman` ile `Iron Man` birlikte değerlendirilir. Daha çok sözcüğü karşılayan sonuçlar önce gelir. Birkaç ipucuna uyanlar **Kısmi** olarak işaretlenir.
3. İstersen sonuçtaki **…** menüsünden **Etiket Ekle** ile sahneye kendi tarifini ekle. Kişiler yüzlerinden tanınmaz. İsim yazıda, dosya bilgisinde veya etikette yoksa sahne önerileri arasında arayabilirsin.

Sahne tahminleri [72 açıklamayla](app/src/main/assets/scenes.tsv) sınırlıdır. Yanlış tahminler olabilir. Örnek karelere girmeyen bir altyazı gözden kaçabilir. Ses, konuşma ve internet içerikleri aranmaz.

## Cihaz ve veri kullanımı

- Her grupta en fazla 24 öğe sırayla işlenir. Android 8.1 ve sonrasında video başına en fazla üç kare kullanılır. Android 8.0 için tek önizleme alınır. Tarama düğmesi işlem sırasında **Durdur** olur. Ekrandan çıkınca işlem iptal edilir. Güç tasarrufunda veya yüksek sıcaklık uyarısında yeni dosyaya geçilmez.
- Tanıma cihazda çalışır. Uygulama internet izni istemez. Çözümlenen metin ve tahminler, uygulamanın önbelleğindeki ayrı SQLite veritabanında tutulur. Tarama kareleri burada saklanmaz. Dosyanın URI’si, boyutu veya değişiklik zamanı değiştiğinde yeni bir tarama gerekir. Android önbelleği boşaltırsa tarama bilgileri kaybolabilir.
- **Tara** veya **Yönet** menüsündeki **Taramayı temizle** seçeneği yalnızca tarama verilerini kaldırır. Kullanıcı etiketleri ve orijinal medya korunur.
- Arama, ana iş parçacığı dışında çalışır. Yazarken 180 ms bekler ve önceki sorguyu iptal eder. Ana sayfa, sayaçlar ve rastgele kapak için her medya türünden yalnızca kimlik ve desteklenen cihazlarda favori sütunlarını okur.

## Derleme

Mevcut Gradle projesi imza yapılandırmasını kullanır. Model ve lisansı uygulamanın assets klasöründedir. Normal derleme Python veya model indirmeyi gerektirmez.

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleRelease
.\gradlew.bat assembleRelease -PphoneArm64
```

İkinci komut yalnızca ARM64 telefonlar için paket üretir. Her iki komut da aynı çıktı yolunu kullanır.

## Modeli güncelleme

Görsel tahminler [TinyCLIP ViT-8M/16](https://huggingface.co/onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX) ve ONNX Runtime ile üretilir. [Model lisansı](app/src/main/assets/TinyCLIP-LICENSE.txt) APK’ya dahildir. [ML Kit Latin metin tanıma](https://developers.google.com/ml-kit/vision/text-recognition/v2/android) modeli uygulamaya gömülüdür.

Açıklamaları değiştirirsen `scenes.tsv` içinde ilk sütuna aranabilir Türkçe kelimeleri, ikinci sütuna İngilizce görsel açıklamasını yaz. Python ortamına `onnx`, `onnxruntime`, `numpy` ve `tokenizers==0.22.2` kurduktan sonra proje kökünde `python tools/build_scene_model.py` çalıştır. Araç kaynak dosyaların SHA-256 değerlerini doğrular. Metin vektörlerini önceden hesaplar ve telefona yalnızca görsel kodlayıcı ile etiket matrisini dahil eder. Yeni açıklamalarla birlikte SceneCache sürümünü artırarak eski tahminleri geçersiz kıl.
