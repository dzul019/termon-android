SKILL: code-review
TRIGGERS: review, audit, cek kode, periksa kode, refactor, pr, quality, blast radius, keamanan, correctness
# Code Review (Deep Security & Correctness)
1. Baca kode sumber penuh di area diff dan seluruh pemanggil lintas file/package sebelum menyimpulkan bug.
2. Periksa 4 sumbu keras: compile/visibility/signature lintas package, bug logika/NPE/race/edge case, keamanan (traversal, injeksi, secret, fail-open), dan regresi kontrak lama.
3. Pisahkan temuan: **KRITIS** (gagal compile/crash/celah nyata), **SEDANG** (salah logika/fungsional), **RINGAN** (rapih/efisiensi). Jangan laporkan false positive sebelum verifikasi baris definisinya.
4. Sertakan bukti `file:baris` + kutipan baris asli, dan tutup dengan daftar singkat bagian yang sudah benar beserta cara menguji perbaikannya.
