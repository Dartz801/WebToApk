# WebToApk — generator website jadi APK

Isi URL, nama, dan ikon di GitHub, tunggu ±3–5 menit, lalu APK siap diunduh dari **Releases**.
Satu repo ini bisa dipakai untuk membuat banyak aplikasi; cukup bedakan **Package ID**-nya.

## Fitur aplikasi hasil generate

- Splash screen dengan ikon aplikasi, progress bar saat halaman dimuat
- Tarik ke bawah untuk refresh (bisa dimatikan)
- Tombol kembali menelusuri riwayat halaman, tekan 2× untuk keluar
- Video bisa layar penuh (otomatis landscape)
- Unduh file lewat Download Manager (masuk folder Download)
- Upload file / foto dari form di situs
- Link `tel:`, `mailto:`, WhatsApp, Play Store, dsb. dibuka di aplikasi aslinya
- Halaman "Tidak ada koneksi" dengan tombol coba lagi
- Opsi layar penuh, mode desktop, warna tema
- Login/cookie tersimpan
- **Config jarak jauh**: ganti link situs, CSS, atau JavaScript tanpa build ulang

## Persiapan (sekali saja)

1. Buat repo baru di GitHub, misalnya `Dartz801/WebToApk`.
2. Upload **semua isi folder ini** (termasuk folder `.github`).
3. Buka **Settings → Secrets and variables → Actions → New repository secret**, lalu buat 4 secret
   sesuai isi file `ISI_SECRETS_GITHUB.txt` di folder `WebToApk_KUNCI`.
   Folder kunci itu **jangan** di-upload; simpan sebagai cadangan.
   > Tanpa secret ini APK tetap jadi, tapi setiap build memakai kunci berbeda,
   > jadi update tidak bisa dipasang menimpa versi lama.

## Membuat APK

1. Buka tab **Actions → Generate APK → Run workflow** (bisa dari HP lewat browser atau aplikasi GitHub).
2. Isi:
   - **URL website**: alamat situs
   - **Nama aplikasi**
   - **Package ID**: unik per aplikasi, contoh `com.yudha.tokoku`. Pakai ID yang sama kalau mau update aplikasi yang sudah terpasang.
   - **Ikon**: link gambar, atau upload gambar ke folder `icons/` lalu isi `icons/namafile.png`. Kosongkan untuk mengambil ikon otomatis dari situs.
   - Opsi lain sesuai kebutuhan.
3. Tunggu centang hijau, lalu unduh APK dari **Releases** (atau dari bagian *Artifacts* di halaman run).

Untuk update aplikasi: jalankan lagi dengan **Package ID sama** dan versi lebih tinggi.

## Ganti link tanpa build ulang (config jarak jauh)

1. Salin `remote/contoh-config.json`, ubah isinya, simpan di repo (misalnya `remote/tokoku.json`).
2. Buka file itu di GitHub, klik **Raw**, salin URL-nya.
3. Isi URL Raw tersebut di kolom **remote_config_url** saat generate APK.

Setiap kali aplikasi dibuka, config diambil ulang. Kalau `url` di file itu diganti ke domain lain,
aplikasi otomatis pindah ke alamat baru. Kolom yang bisa diisi: `url`, `custom_css`, `custom_js`,
`fullscreen`, `pull_to_refresh`, `zoom`, `keep_screen_on`. Opsi tampilan baru berlaku setelah aplikasi dibuka ulang.

GitHub menyimpan cache file Raw sekitar 5 menit, jadi perubahan bisa butuh beberapa menit sampai terbaca.
