# Üçüncü Taraf Bildirimleri

MIT lisansı Siftly’nin kendi kaynak kodu ve özgün varlıkları içindir.
Aşağıdaki bileşenler kendi koşullarına tabidir. APK’da bu liste ve beraberindeki
lisans metinleri `assets/licenses/` altında bulunur.

| Dağıtılan bileşen | Lisans ve kaynak |
| --- | --- |
| AndroidX: Core, AppCompat, ConstraintLayout, CardView, Lifecycle, Fragment, RecyclerView, Room ve Media3 | Apache-2.0, `APACHE-2.0.txt`. Doğrudan bağımlılıkların sürümleri `app/build.gradle` dosyasındadır. [AndroidX](https://android.googlesource.com/platform/frameworks/support) · [Media3 1.2.1](https://github.com/androidx/media/tree/1.2.1) |
| Media3 UI içindeki Roboto Medium rakam altkümesi | [Media3 1.2.1 ile gelen font](https://github.com/androidx/media/blob/1.2.1/libraries/ui/src/main/res/font/roboto_medium_numbers.ttf), Google Inc. © 2011; [Roboto 2 lisansı](https://github.com/googlefonts/roboto-2/blob/main/LICENSE), Apache-2.0 |
| Material Components 1.11.0 | [Apache-2.0](https://github.com/material-components/material-components-android/blob/1.11.0/LICENSE), `APACHE-2.0.txt` |
| Glide 4.16.0 | [Proje lisansı ve üçüncü taraf bildirimleri](https://github.com/bumptech/glide/blob/v4.16.0/LICENSE), `GLIDE-4.16.0.txt` |
| BlurView 3.2.0 | [Apache-2.0](https://github.com/Dimezis/BlurView/blob/version-3.2.0/LICENSE.md), `BLURVIEW-3.2.0.txt` |
| Kotlin / Kotlinx Coroutines 1.7.3 | [Kotlin](https://github.com/JetBrains/kotlin/tree/v1.9.0/license), Apache-2.0, `APACHE-2.0.txt`; [Coroutines](https://github.com/Kotlin/kotlinx.coroutines/blob/1.7.3/LICENSE.txt), `KOTLINX-COROUTINES-1.7.3.txt` |
| ONNX Runtime Android 1.22.0 | [MIT](https://github.com/microsoft/onnxruntime/blob/v1.22.0/LICENSE) ve [üçüncü taraf bildirimleri](https://github.com/microsoft/onnxruntime/blob/v1.22.0/ThirdPartyNotices.txt), `ONNXRUNTIME-1.22.0-MIT.txt` ve `ONNXRUNTIME-1.22.0-THIRD-PARTY.txt` |
| Google ML Kit Text Recognition 16.0.1 | [Google ML Kit şartları](https://developers.google.com/ml-kit/terms); bu SDK Siftly’nin MIT lisansı kapsamında değildir |
| Imperial Script | [SIL OFL 1.1](https://github.com/google/fonts/blob/main/ofl/imperialscript/OFL.txt), `IMPERIAL_SCRIPT_OFL.txt` |
| Lexend | [SIL OFL 1.1](https://github.com/google/fonts/blob/main/ofl/lexend/OFL.txt), `LEXEND_OFL.txt` |

## Arayüz simgeleri

Bu Android vektörlerinin çizim yolları, [Pictogrammers Material Design Icons](https://pictogrammers.com/docs/general/license/)
kataloğundaki şu simgelerle eşleşir (Apache-2.0; `MDI-SVG.txt` ve
`APACHE-2.0.txt`). PNG logolar bu listenin kapsamı dışındadır:

| Android vektörü | MDI simgesi |
| --- | --- |
| `ic_check.xml` | `check` |
| `ic_close.xml` | `close` |
| `ic_edit.xml` | `pencil` |
| `ic_favorite.xml` | `heart` (ayrıca `cards-heart`) |
| `ic_home.xml` | `home` |
| `ic_settings.xml` | `cog` |
| `ic_trash.xml` | `trash-can-outline` |

[Karşılaştırılan MDI kaynak sürümü](https://github.com/Templarian/MaterialDesign-SVG/tree/9e04201d4557e729822fb57f62a316c3dea1d4a8/svg).

## Sahne modeli

Paketlenen `scenes.onnx` dosyasının SHA-256 özeti:
`c4e5d006ccfcd40efd95707de0221d651880a428a6f5adcdbfae9078448d4d2a`.
Microsoft’un [TinyCLIP lisans metni](https://github.com/microsoft/Cream/blob/main/TinyCLIP/LICENSE)
APK’da `assets/TinyCLIP-LICENSE.txt` olarak korunur.

Yayımlayan yazarın [TinyCLIP-ViT-8M-16-Text-3M-YFCC15M model kartı](https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M)
ve karşılaştırılan [ONNX dönüşümü](https://huggingface.co/onnx-community/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M-ONNX/tree/9463a9c508a344c837ffefe9d724f3827bf2dc79/onnx)
MIT olarak işaretlenmiştir. Statik karşılaştırmada, Siftly’nin dosyasındaki 311
sabit tensörün 310’u ve 805 düğümün 802’si söz konusu dönüşümün
`model_int8.onnx` dosyasıyla birebir eşleşti. Bu, dosyaların aynılığı,
ilk indirme kaynağı veya dönüştürme geçmişinin doğrulanması değildir.
Eşleşmeyen `labels` matrisinin kaynağı bu depoda belgelenmemiştir.
TinyCLIP projesinin upstream [CLIP](https://github.com/openai/CLIP),
[OpenCLIP](https://github.com/mlfoundations/open_clip),
[CoFi](https://github.com/princeton-nlp/CoFiPruning) ve
[PyTorch](https://github.com/pytorch/pytorch) atıfları, bu kütüphanelerin APK’da ayrıca dağıtıldığını göstermez.

## Sesler ve geliştirme araçları

- `siftly_*.wav` sesleri, üçüncü taraf örneği veya kayıt kullanılmadan
  `tools/generate_sounds.py` ile sentezlenmiştir.
- Kaynağı belgelenmemiş eski üç MP3 yeni derlemelerin kaynaklarından filtrelenir.
  Bu değişiklik önceki APK’ları veya Git geçmişini değiştirmez.
- JUnit, AndroidX Test, Espresso ve KSP derleme veya test bağımlılıklarıdır;
  uygulamanın normal APK çalışma zamanı bağımlılıkları değillerdir.
