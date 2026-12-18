# Star Remover (ONNX) – Android

Aplikasi Android untuk menghapus bintang dari foto deep-sky menggunakan model ONNX secara lokal di perangkat.

## Model ONNX yang direkomendasikan

Gunakan **nox color FP16** untuk foto RGB:
- [Unduh nox color FP16 (model.onnx, sekitar 109.2 MB)](https://sourceforge.net/projects/nina-polaris/files/ai-models/nox-color-ai-models/1.0.0-fp16/model.onnx/download)
- [Halaman model dan lisensi](https://sourceforge.net/projects/nina-polaris/files/ai-models/nox-color-ai-models/1.0.0-fp16/)
- Model nox dibuat khusus untuk menghapus bintang pada foto astrofotografi. Kode dan bobot model berlisensi MIT.

Alternatif lebih kecil:
- [starrem2k13 FP16 (model.onnx, sekitar 62.3 MB)](https://sourceforge.net/projects/nina-polaris/files/ai-models/starrem2k13-ai-models/1.0.0-fp16/model.onnx/download)
- Model ini juga dibuat untuk pengurangan bintang pada foto deep-sky dan berlisensi MIT, tetapi arsitektur inferensinya berbeda. Untuk versi aplikasi saat ini, prioritaskan model nox color.

**Cara memakai:** unduh file `model.onnx` ke HP, buka aplikasi, pilih file model ONNX, pilih foto, lalu jalankan penghapusan bintang. Model tidak dibundel ke APK agar ukuran aplikasi tetap kecil.

## Build APK

Build otomatis melalui GitHub Actions setiap ada push ke branch utama. Buka tab **Actions**, pilih **Build APK**, lalu unduh artifact `StarRemover-debug-apk`.

## Fitur dan batasan saat ini

- Mode Hemat / Seimbang / Cepat.
- Penjagaan suhu perangkat dan tombol Batalkan.
- Gambar di atas 20 MP otomatis diperkecil untuk membatasi penggunaan RAM.
- Pemrosesan ONNX dilakukan lokal, tanpa mengunggah foto ke server.
- Pemilihan model tetap memerlukan model yang sesuai dengan bentuk tensor dan normalisasi yang didukung aplikasi.
- Input DNG belum didukung langsung; gunakan JPEG/PNG hasil konversi terlebih dahulu.
