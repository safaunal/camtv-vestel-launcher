# CamTV v1.5 — Telefon Üzerinden Bilgisayarsız Kurulum Rehberi (Vestel Google TV, Android 11)

APK dosyası: `dist/CamTV-Vestel-Glass-v1.5.apk` (~752 KB, imzalı, Android 10/11 uyumlu)

---

## Adım 1: Vestel Google TV'de Geliştirici Ayarlarını Aç
1. **Ayarlar → Sistem → Hakkında** bölümüne gir.
2. En alttaki **Android TV OS derlemesi** (`rtma.250416.180`) üzerine kumandayla art arda **7 kez** OK bas.
3. Geri çık → **Ayarlar → Sistem → Geliştirici seçenekleri** açılır.
4. **USB hata ayıklama** seçeneğini **Açık** yap.
5. **Ayarlar → Ağ ve İnternet** kısmından TV'nin **IP adresini** not et (örnek: `192.168.1.45`).

---

## Adım 2: APK'yı Telefondan TV'ye Gönder & Kur

### Yöntem A — Android Telefonun Varsa (En Kolay & Tek Adımda Varsayılan Yapma!)
1. Telefonuna Google Play'den **Bugjaeger Mobile ADB** veya **ADB TV** yükle.
2. Telefon ve Vestel TV **aynı Wi-Fi ağına** bağlı olsun.
3. Uygulamada TV'nin IP adresini (`192.168.1.45:5555`) girip bağlan; TV ekranında çıkan **"İzin Ver"** kutucuğunu onayla (**Bu bilgisayara her zaman izin ver** işaretli olsun).
4. **Packages → + (APK Yükle)** seçeneğinden `CamTV-Vestel-Glass-v1.5.apk` dosyasını seç → TV'ye birkaç saniyede kurulur!
5. İlk açılışta **CamTV**'yi TV'nin uygulamalar listesinden açıp test et.

### Yöntem B — iPhone Kullanıyorsan
1. TV'de **Ayarlar → Uygulamalar → Güvenlik ve Kısıtlamalar → Bilinmeyen Kaynaklar** iznini aç.
2. Aynı Wi-Fi üzerinden APK'yı TV'ye aktar (ör. ücretsiz bir Wi-Fi dosya paylaşımı veya TV tarayıcısı/Downloader ile GitHub Release linkinden) ve yükle.

---

## Adım 3: Tüm Uygulamalarda 60fps Liquid Glass Ses Çubuğunu Aç (YouTube, Nuvio, beIN dahil!)
- **TV Kumandasıyla (3 saniye):**
  - CamTV içinden **Ayarlar (dişli) → Global Ses Çubuğu (Tüm Uygulamalar · Aç)** seçeneğine tıkla → **CamTV Global Ses Çubuğu** → **Etkinleştir**.
  - *(veya doğrudan: TV Ayarlar → Sistem → Erişilebilirlik → Hizmetler → CamTV Global Ses Çubuğu → Açık)*
- **Veya Bugjaeger ADB'den tek komutla:**
  ```sh
  settings put secure enabled_accessibility_services tr.vestel.glasslauncher/tr.vestel.glasslauncher.VolumeAccessibilityService
  settings put secure accessibility_enabled 1
  ```

---

## Adım 4: CamTV'yi Varsayılan Ana Ekran Yap (İsteğe Bağlı ama Önerilir!)
Android 11 Google TV'de Home tuşunun doğrudan **CamTV**'yi açması için (Bugjaeger kabuğundan):

1. Önce CamTV'nin sorunsuz açıldığını ve **YouTube, Nuvio, beIN Connect, Canlı TV**'yi açabildiğini doğrula.
2. Varsayılan Google TV arayüzünü **silmeden sadece devre dışı bırak**:
   ```sh
   pm disable-user --user 0 com.google.android.apps.tv.launcherx
   pm disable-user --user 0 com.google.android.tungsten.setupwraith
   ```
3. Kumandadaki **Ana Ekran (Home)** tuşuna bas → doğrudan **CamTV** açılır!

### İstediğin Zaman Tek Komutla Eski Vestel/Google TV Arayüzüne Dönüş
```sh
pm enable com.google.android.apps.tv.launcherx
pm enable com.google.android.tungsten.setupwraith
```
Hiçbir sistem dosyası silinmediği için tamamen güvenli ve %100 geri döndürülebilir.
