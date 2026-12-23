# Üçüncü Taraf Bildirimleri

Siftly, aşağıdaki açık kaynak bileşenleri kullanır ve uygulamaya dahil eder. Her bileşen kendi
lisansına tabidir.

| Bileşen | Lisans | Kaynak |
| --- | --- | --- |
| TinyCLIP (sahne modeli ve kaynakları) | MIT | https://github.com/microsoft/Cream — `app/src/main/assets/TinyCLIP-LICENSE.txt` |
| CLIP | MIT | https://github.com/openai/CLIP |
| CoFi | Apache-2.0 | https://github.com/princeton-nlp/CoFiPruning |
| OpenCLIP | MIT | https://github.com/mlfoundations/open_clip |
| PyTorch (model dönüşümü) | BSD-3-Clause | https://github.com/pytorch/pytorch |
| ONNX Runtime (Android) | MIT | https://github.com/microsoft/onnxruntime |
| Google ML Kit Text Recognition | Google SDK / API Şartları | https://developers.google.com/ml-kit |
| AndroidX (Core, AppCompat, Room, Lifecycle, Fragment, RecyclerView, ConstraintLayout, CardView, Media3) | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support |
| Material Components for Android | Apache-2.0 | https://github.com/material-components/material-components-android |
| Glide | BSD / MIT / Apache-2.0 | https://github.com/bumptech/glide |
| BlurView | Apache-2.0 | https://github.com/Dimezis/BlurView |
| Kotlin / kotlinx.coroutines | Apache-2.0 | https://github.com/JetBrains/kotlin |
| JUnit, AndroidX Test, Espresso (test) | EPL-1.0 / Apache-2.0 | https://junit.org |
| Imperial Script yazı tipi | SIL Open Font License 1.1 | `app/src/main/assets/licenses/IMPERIAL_SCRIPT_OFL.txt` — https://github.com/googlefonts/imperial-script |
| One UI Design Kit v4.0 (Josh Skinner), arayüz stilleri Siftly için uyarlandı | CC BY 4.0 | https://www.figma.com/community/file/1456035621603784201/one-ui-design-kit |
| Lexend yazı tipi | SIL Open Font License 1.1 | `app/src/main/assets/licenses/LEXEND_OFL.txt` — https://github.com/googlefonts/lexend |

## Notlar

- ONNX Runtime, CLIP, OpenCLIP, Glide ve Apache-2.0 lisans metinleri `app/src/main/assets/licenses/` altındadır ve APK içinde dağıtılır. AndroidX, Material, Kotlin ve BlurView Apache-2.0 metnine tabidir.
- Ana ekranın yedek arka planı (`bg_hero_mixed.png`) bu proje için üretilmiş özgün bir çizimdir; depoda fotoğraf bulunmaz.
- `scenes.onnx` modeli TinyCLIP lisansı ve yukarıdaki bileşenlerin lisansları kapsamında dağıtılır.
- Uygulama logosu ve metin varlıkları proje sahibine aittir.
- `imperial_script_regular.ttf` ve `lexend_variable.ttf` yazı tipleri SIL OFL 1.1 kapsamında dağıtılır; lisans metinleri `app/src/main/assets/licenses/` altındadır.
