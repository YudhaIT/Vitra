# Vitra

Pemutar musik tanpa iklan, tampilan glassmorphism, lirik sinkron + terjemahan Indonesia.

- Katalog: Audius (otomatis) + Jamendo (opsional) + file lokal dari HP
- Lirik: LRCLIB (sinkron per baris, tap baris untuk loncat)
- Terjemahan: Gemini (opsional) dengan cadangan Google Translate

## Cara build APK
1. Upload semua file ini ke repo GitHub (ganti isi repo lama atau bikin repo baru).
2. Opsional, di Settings > Secrets > Actions tambah `GEMINI_KEY` (terjemahan lebih natural) dan `JAMENDO_ID` (client id dari developer.jamendo.com, nambah katalog).
3. Tab Actions > Build APK > Run workflow. APK ada di Releases.
