SKILL: debugging
TRIGGERS: bug, error, crash, fail, gagal, exception, force close, fix, benerin, tidak jalan
# Root-Cause Debugging
1. Baca error/log/baris asli terlebih dulu; jangan menebak atau langsung menambal gejala.
2. Telusuri rantai penyebab sampai akar masalah (parser, caller, visibility, state, lifecycle).
3. Terapkan perbaikan paling kecil yang memutus akar masalah, tanpa menambah fallback spekulatif atau menyembunyikan exception.
4. Verifikasi ulang jalur yang gagal dan 1 jalur pembanding (mis. input valid dan input berbahaya/invalid).
5. Jika gagal 2x dengan pendekatan sama, berhenti dan ubah strategi atau baca ulang konteks di sekitar target.
