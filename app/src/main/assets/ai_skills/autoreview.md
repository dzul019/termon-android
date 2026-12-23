---
name: autoreview
description: Audit kode 5 sumbu & verifikasi integritas lintas file sebelum selesai.
---
SKILL: autoreview
TRIGGERS: @autoreview, @audit, autoreview, self-review, verifikasi kode, cek regresi, code quality
# Auto-Review Rubrik Ketat
1. **Correctness**: pastikan logika benar di kasus batas (`null`, kosong, flag `-*`, path ber-spasi, EOF).
2. **Blast Radius**: grep semua pemanggil simbol yang diubah; cek visibility (`public` vs package-private), tipe return, dan resource XML/ID.
3. **Minimalisme**: tolak kode mati, abstraksi tak perlu, duplikasi, atau perubahan di luar permintaan.
4. **Security**: path canonical + `File.separator`, fail-closed, redact secret, tanpa command injection.
5. **Bukti Nyata**: jalankan `check_code`/tes yang tersedia; laporkan perintah, output, dan jujur sebutkan apa yang tidak bisa dijalankan di sandbox.
