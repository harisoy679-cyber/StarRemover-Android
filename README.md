# Star Remover (ONNX) – Android

Build otomatis lewat GitHub Actions (tab Actions -> Build APK -> Artifacts), atau buka di Android Studio.

Di aplikasi: pilih model StarNet `.onnx` -> pilih gambar -> pilih mode daya -> "Hapus bintang" -> simpan.

Hemat daya / suhu:
- Mode Hemat / Seimbang / Cepat (jumlah thread + jeda antar tile).
- Penjagaan suhu: HP melambat saat status termal MODERATE dan berhenti menunggu dingin saat SEVERE.
- Thread tidak busy-wait, arena memori dimatikan, prioritas thread rendah.
- Gambar > 20 MP otomatis diperkecil agar RAM aman. Tombol Batalkan tersedia.
- Untuk tambahan ringan: gunakan model FP16/INT8 jika tersedia.

Catatan: model ONNX tidak disertakan. Kompatibilitas ukuran input, layout tensor, dan normalisasi tetap bergantung pada model yang dipilih.

Build APK otomatis dijalankan melalui GitHub Actions setiap ada push ke branch utama.
