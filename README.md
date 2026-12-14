# Kamera

[Open Camera](https://opencamera.org.uk/) (Mark Harman) üzerine kurulu, kişisel kullanım için geliştirilen kamera uygulaması.

## APK'yı indirme
Her `main` güncellemesinde GitHub Actions APK'yı derler ve **Releases → son-surum** altına `kamera.apk` olarak koyar. Telefondan oradan indirip kurmak yeterli. Uygulama ayrı bir paket adıyla (`io.github.faruq451.kamera`) kurulduğu için Open Camera'nın yanında yan yana durabilir.

## Open Camera'dan farkları
- Ayrı paket adı ve uygulama adı ("Kamera")
- Sabit imza anahtarı (`app/kamera-debug.keystore`): yeni sürüm eskisinin üzerine kurulur, ayarlar kaybolmaz. Bu anahtar gizli değildir, sadece kişisel kullanım içindir.
- Varsayılan ayar değişiklikleri: bkz. git geçmişi

## Lisans
Open Camera gibi GPL v3 (veya sonrası) — bkz. `gpl-3.0.txt`. Orijinal kaynak: https://sourceforge.net/p/opencamera/code/
