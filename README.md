# Lezzet Asistanı

> *Her Dilekte Bir Lezzet*

**Lezzet Asistanı**, elinizdeki malzemelere göre yapay zeka (Google Gemini API) destekli **Yemek**, **Meze**, **Tatlı** ve **Kokteyl** tarifleri öneren modern bir Android uygulamasıdır.

## Özellikler

- **4 Kategori Desteği:** Yemek, Meze, Tatlı ve Kokteyl (Alkollü / Alkolsüz / Fark Etmez filtresi)
- **Akıllı Malzeme Girişi ve Geçmiş:**
  - Virgülle veya tek tek hızlı malzeme ekleme
  - Her aramadan sonra aktif seçim alanının otomatik temizlenmesi (ikinci aramaların öncekiyle karışmaması için)
  - Kalıcı **Geçmişte Seçtiklerin** listesi ile önceki malzemeleri tek dokunuşla yeniden seçebilme
- **Detaylı Tarif Görünümü:**
  - Süre, mutfak türü, kişi sayısı ve kokteyller için bardak/süsleme/alkol bilgileri
  - Dokunulabilir malzeme kontrol listesi ve tek tuşla tarif paylaşımı
- **Uygulama İçi Güncelleme:**
  - GitHub Releases üzerinden yeni sürümleri otomatik kontrol etme
  - Tarayıcıya yönlendirmeden doğrudan uygulama içi ilerleme göstergeli APK indirme ve kurulum

## Kurulum

1. Depoyu klonlayın:
   ```bash
   git clone https://github.com/mczarali/LezzetAsistan.git
   ```
2. Proje kök dizininde `local.properties` dosyasını açın (yoksa oluşturun) ve Android SDK yolu ile Gemini API anahtarınızı ekleyin:
   ```properties
   sdk.dir=C\:\\Users\\KULLANICI\\AppData\\Local\\Android\\Sdk
   GEMINI_API_KEY=your_gemini_api_key_here
   ```
3. Release imzalama için isteğe bağlı olarak `local.properties` veya ortam değişkenlerine ekleyebilirsiniz:
   ```properties
   RELEASE_KEYSTORE_PATH=path/to/keystore.jks
   RELEASE_KEYSTORE_PASSWORD=...
   RELEASE_KEY_ALIAS=...
   RELEASE_KEY_PASSWORD=...
   ```
4. Projeyi derleyin ve birim testlerini çalıştırın:
   ```bash
   ./gradlew testDebugUnitTest
   ```

> [!IMPORTANT]
> Üretim dağıtımında `GEMINI_API_KEY` değerini doğrudan APK içine gömmek yerine bir backend proxy üzerinden kullanmanız önerilir.
