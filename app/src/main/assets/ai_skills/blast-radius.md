---
name: blast-radius
description: Cari dampak perubahan di luar diff (pemanggil, visibility, XML/ID, kontrak API) sebelum selesai.
---
SKILL: blast-radius
TRIGGERS: @blast-radius, blast-radius, dampak, lintas file, lintas package, breaking change, regresi
# Blast Radius Check
1. Setelah merencanakan atau mengedit simbol (class, method, field, ID XML, konstanta), `grep` seluruh pemanggilnya di codebase.
2. Verifikasi kompatibilitas **lintas package**: field/method package-private tidak boleh diakses dari package lain (`javac` pasti gagal).
3. Cek kontrak implisit: authority `FileProvider` vs `AndroidManifest.xml`, key `SharedPreferences`/vault, ID view XML vs `findViewById`, dan format parser/regex.
4. Batasi perubahan seminimal mungkin; jika harus mengubah kontrak publik, perbarui seluruh pemanggilnya dalam 1 batch bersih dan catat risiko yang tidak bisa diuji di sandbox.
