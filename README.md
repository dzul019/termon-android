<div align="center">
  <img src="assets/termon-logo.png" alt="Logo Termon" width="116" height="116" />
  <h1>Termon Source</h1>
  <p><strong>Kode sumber lengkap Termon: utilitas performa Android, Game Space, keamanan perangkat, dan AI Agent lokal berbasis BYOK.</strong></p>
  <p>
    <img src="https://img.shields.io/badge/Android-8.0%2B-18181b?style=flat-square" alt="Android 8+" />
    <img src="https://img.shields.io/badge/Java%20%2B%20C%2FC%2B%2B%20NDK-r23-18181b?style=flat-square" alt="Java NDK" />
    <img src="https://img.shields.io/badge/License-MIT-0ea5e9?style=flat-square" alt="MIT License" />
    <a href="https://sociabuzz.com/dzul019/tribe"><img src="https://img.shields.io/badge/Dukung%20via-SociaBuzz%20(QRIS%20%26%20Global)-16a34a?style=flat-square" alt="Dukung Termon" /></a>
  </p>
</div>

Repositori ini berisi seluruh kode sumber aplikasi Android **Termon** (`com.ilmi.termon`) yang dibangun dengan Java/XML, AIDL Shizuku, dan modul native C/C++ (JNI/NDK). Arsitektur dirancang ringan agar tetap stabil di perangkat RAM 3 GB sekaligus skalabel untuk perangkat Non-Root, Shizuku, dan Root.

## Model Keamanan & Privasi

- **100% lokal tanpa backend server developer**: Tidak ada server perantara, akun pengguna, analitik, atau telemetri yang dikirim ke pihak pengembang.
- **Penyimpanan kredensial terenkripsi**: API key dan token disimpan secara lokal dengan enkripsi berbasis Android Keystore melalui `SecurePrefs`.
- **Traffic jaringan keluar yang transparan**: Koneksi keluar hanya terjadi ke endpoint BYOK (Bring Your Own Key) yang dikonfigurasi sendiri oleh pengguna, ditambah layanan Edge TTS (hanya jika narasi suara diaktifkan) dan GitHub API (hanya saat pengguna memakai tool `gh_pull` atau `gh_push`).

## Transparansi Izin & Mode Akses

Seluruh izin di bawah ini sesuai dengan deklarasi aktual di `app/src/main/AndroidManifest.xml`. Izin SMS seperti `READ_SMS` atau `SEND_SMS` **tidak dideklarasikan** di manifest. Semua izin sensitif dan mode akses tingkat lanjut (Accessibility, Notification Listener, MediaProjection, Overlay, Shizuku, dan Root) bersifat **100% opt-in dan nonaktif secara default**.

| Izin / Layanan | Fungsi | Status Default |
| --- | --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE` | Komunikasi ke endpoint AI BYOK pengguna, Edge TTS (opsional), GitHub API (`gh_pull`/`gh_push`), dan status/pengaturan Wi-Fi lokal | Aktif saat fitur jaringan dipakai |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `POST_NOTIFICATIONS` | Layanan pemantauan suhu/performa latar belakang, pemulihan layanan saat boot, dan notifikasi status | Opt-in sesuai layanan yang diaktifkan |
| `SYSTEM_ALERT_WINDOW` | Overlay HUD real-time (FPS/suhu/RAM) dan sidebar Game Space | Opt-in (nonaktif secara default) |
| `PACKAGE_USAGE_STATS` | Deteksi aplikasi/game aktif untuk menerapkan profil performa otomatis | Opt-in (nonaktif secara default) |
| `WRITE_SETTINGS`, `ACCESS_NOTIFICATION_POLICY`, `MODIFY_AUDIO_SETTINGS`, `VIBRATE`, `SET_ALARM` | Pengaturan kecerahan, mode DND, audio EQ Game Space, umpan balik haptik, dan pengingat | Opt-in untuk izin sistem khusus |
| `RECORD_AUDIO`, `FOREGROUND_SERVICE_MICROPHONE` | Input suara/voice note AI dan audio saat perekaman layar | Opt-in saat fitur suara/rekam dipakai |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Perekaman layar dan tangkapan layar untuk Vision AI | Opt-in per sesi via dialog sistem |
| `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion 28`) | Menyimpan rekaman layar ke penyimpanan eksternal pada Android 9 (API 28) ke bawah | Hanya diminta di Android 9 ke bawah saat merekam layar |
| `BIND_ACCESSIBILITY_SERVICE` (`TermonAccessibilityService`) | Membaca struktur UI dan menjalankan aksi layar untuk AI Agent | Opt-in (nonaktif secara default) |
| `BIND_NOTIFICATION_LISTENER_SERVICE` (`TermonNotificationListener`) | Membaca notifikasi masuk untuk konteks dan ringkasan AI | Opt-in (nonaktif secara default) |
| Shizuku (`ShizukuProvider`) & Root (`su`) | Mode akses lanjutan untuk jendela melayang VirtualDisplay, kontrol governor/thermal, dan bypass charging | Opt-in (nonaktif secara default; mode Non-Root tetap berjalan penuh) |

## Peta Modul & Fungsi File

### 1. Root Package (`com.ilmi.termon`)
- `App.java`: Inisialisasi global aplikasi, adaptive density scaling, `CortexMemory`/`SmartMemory`/`HabitMemory`, pemindaian kapabilitas di background, serta pelepasan cache bitmap & screenshot via `onTrimMemory()`.
- `NativeBridge.java`: Jembatan JNI ke pustaka C/C++ untuk pembacaan sensor thermal, GPU, profil proses, dan eksekusi daemon native.
- `RootShell.java`: Eksekutor perintah shell root persisten untuk operasi sistem yang membutuhkan hak akses tinggi.
- `BootReceiver.java`: Penerima siaran boot sistem untuk memulihkan status layanan dan jadwal saat perangkat dinyalakan ulang.
- `Prefs.java` & `Logger.java`: Penyimpanan preferensi terpusat dan pencatat log runtime internal aplikasi.
- `SplashActivity.java`: Layar pembuka aplikasi dan routing awal ke Onboarding atau Dashboard.

### 2. AI Agent Core, Memori & Sandbox (`com.ilmi.termon.agent`)
- `AgentBrain.java`: Otak orkestrasi utama AI Agent (multi-step tool loop, streaming SSE, 5-worker parallel sub-agents dengan 6 rute dispatcher `code:/web:/gh:/yt:/url:/angle:`, deduplikasi tool dalam satu turn, dan KV-cache prefix stabilization).
- `AgentIntelligenceHarness.java`: Harness kecerdasan agen yang menyediakan tool-result cache ber-revisi `SANDBOX_REV` (96 entri), `DoomLoopGuard` anti-pengulangan error, `buildRecoveryHint()` untuk pemulihan otomatis saat patch/file gagal, dan aktivasi tool pack dinamis.
- `AISandboxTerminal.java`: Terminal sandbox terisolasi per sesi chat untuk `read`, `write`, `patch`, `outline`, `grep`, `find`, `check_code`, `rollback`, `inspect_zip`, `gh_pull`, `gh_push`, dan shell terbatas ber-timeout keras 6 detik dengan proteksi path traversal & SSRF.
- `CodebaseIntelligence.java`: Mesin analisis struktur kode lokal, pencarian kemiripan nama file, grafik dependensi (`dep_impact`), dan deteksi titik pusat modul (`code_hubs`).
- `AISkillLibrary.java` & `CustomSkillStore.java`: Pemuat skill bawaan (YAML frontmatter) dan penyimpanan custom skill `@tag` dengan batas panjang konteks.
- `SkillSecurityScanner.java` & `SafetyGuard.java`: Pemindai keamanan 9 kategori untuk memblokir prompt injection, pencurian kredensial, atau payload berbahaya (fail-closed) sebelum skill aktif, serta pengaman konfirmasi aksi sensitif.
- `ChatSessionStore.java`: Penyimpanan riwayat sesi obrolan terkompresi GZIP dengan penulisan atomik aman, kunci konkurensi, dan batas ukuran konten/trace.
- `CortexMemory.java` & `SmartMemory.java`: Memori jangka panjang & pendek lintas sesi untuk menyimpan fakta penting pengguna secara otomatis.
- `TokenUsageTracker.java` & `RateLimiter.java`: Pencatat pemakaian token (termasuk cache read/create) dan pembatas laju permintaan API yang thread-safe.
- `BotController.java`, `TaskPipelineTracker.java`: Pengendali bot lokal dan pelacakan pipeline tugas bertahap.

### 3. AI Client, Konfigurasi & Suara (`com.ilmi.termon.ai` & `com.ilmi.termon.config`)
- `WorkerAI.java`: Klien HTTP/SSE multi-provider (Gemini, OpenAI, Claude, Groq, OpenRouter, DeepSeek, Custom) dengan dukungan prompt caching (`cache_control` / `prompt_cache_key`), manajemen koneksi paralel, retry `Retry-After` + backoff + jitter, dan isolasi override untuk Model Pendamping.
- `AIClient.java` & `DeviceState.java`: Pembungkus klien ringkas dan pembaca status perangkat real-time untuk konteks AI.
- `CloudTtsPlayer.java`, `EdgeTtsClient.java`, `SpokenNarrator.java`: Mesin teks-ke-suara streaming (Edge Neural TTS dengan verifikasi TLS hostname dan fallback otomatis ke TTS perangkat) serta pemecah narasi Bahasa Indonesia.
- `HabitMemory.java`: Pencatat kebiasaan interaksi pengguna untuk personalisasi respons.
- `AIConfig.java`, `ScreenApiConfig.java`, `ProfileState.java`, `WorkerConfig.java`: Konfigurasi provider/model/endpoint utama dan pendamping (disimpan terenkripsi via `SecurePrefs`), serta state profil aktif perangkat.

### 4. AI Layar, Vision & Eksekusi Aksi (`com.ilmi.termon.vision`, `com.ilmi.termon.action`, `com.ilmi.termon.service`)
- `TermonAccessibilityService.java`: Layanan aksesibilitas untuk membaca hierarki UI, klik/scroll/ketik otomatis, diff cache `[UNCHANGED]`, dan cache frame screenshot Base64 berdurasi 4 detik agar hemat CPU/RAM.
- `ScreenCapture.java`, `ScreenState.java`, `VisionAgent.java`, `VisionPromptBuilder.java`: Pengambil tangkapan layar ter-downsample JPEG (anti-OOM), deteksi perubahan layar berbasis hash 64-bit FNV-1a, dan penyusun prompt vision berindeks elemen `[1]` dengan kontrak verifikasi aksi.
- `ActionExecutor.java`, `BrowserAgent.java`, `FileAgent.java`, `ClipboardManager.java`, `SmsManager.java`: Eksekutor aksi perangkat tervalidasi dengan pembatasan ketat jalur file ke direktori sandbox sesi.
- `SystemManagerService.java`, `ThermalDaemonService.java`, `TermonNotificationListener.java`, `TermonReminderReceiver.java`: Layanan manajemen sistem, daemon suhu, pembaca notifikasi, dan pemicu pengingat.

### 5. Performa Inti, Game Space & Overlay (`com.ilmi.termon.core`, `com.ilmi.termon.monitor`, `com.ilmi.termon.perception`, `com.ilmi.termon.tile`)
- `CoreController.java`, `GPUManager.java`, `AntiFpsDropEngine.java`, `DailyPerfEngine.java`, `AdaptiveRefresh.java`: Pengatur profil performa, governor CPU/GPU, stabilisasi frame rate, dan refresh rate layar.
- `ChargingManager.java`, `ChargingAnalyzer.java`, `BatteryDrainTracker.java`: Kontrol bypass charging ber-watchdog (dengan validasi path sysfs ketat), batas cas, dan analisis konsumsi baterai.
- `CapabilityScanner.java`, `AppProfileManager.java`, `GameDetector.java`, `BehaviorAnalyzer.java`: Deteksi kemampuan kernel/root/Shizuku, profil per-aplikasi, dan deteksi peluncuran game otomatis.
- `FloatingMonitorService.java`, `VirtualPopupWindow.java`, `PopupUserService.java`: Overlay HUD real-time (FPS/suhu/RAM/ping), sidebar game, dan jendela melayang VirtualDisplay via Shizuku/Root.
- `GameSpaceAudio.java`, `GameLaunchBannerOverlay.java`, `GameSessionSummaryOverlay.java`, `ScreenRecordService.java`: Audio EQ (Footstep Boost), banner peluncuran game, ringkasan sesi, dan perekam layar.
- `AudioCapture.java`, `ContextProbe.java`, `NetworkMonitor.java`, `SensorFusion.java`: Pengumpul data sensor fisik, jaringan, dan audio perangkat.
- `BypassTile.java`, `CoolingTile.java`, `GamingTile.java`, `SmartModeTile.java`: Quick Settings Tile Android untuk akses satu ketuk dari panel notifikasi.

### 6. Keamanan, Penyimpanan & Utilitas (`com.ilmi.termon.security`, `com.ilmi.termon.storage`, `com.ilmi.termon.utils`)
- `SecurePrefs.java`, `SecurityManager.java`, `SignatureChecker.java`: Enkripsi lokal untuk API key dan token menggunakan Android Keystore serta verifikasi integritas aplikasi.
- `SecurityScanner.java`, `SecurityToolkit.java`, `KernelSecurityAuditor.java`: Audit izin sensitif, deteksi sideload, cek port lokal, penghapus EXIF foto, dan audit keamanan kernel.
- `MemoryDatabase.java`, `TaskDatabase.java`, `SkillRegistry.java`, `EventLogger.java`: Basis data SQLite (mode WAL aktif) untuk memori terstruktur, tugas, skill, dan log kejadian.
- `BootAnimationManager.java`: Pembuat dan pemasang custom `bootanimation.zip` (Root) dengan validasi anti-Zip Bomb dan pengemasan ulang `STORED`.
- `BackupManager.java`, `CrashReporter.java`, `HapticFeedback.java`, `PermissionHelper.java`, `RootSession.java`, `SmartNotifications.java`: Cadangan pengaturan, pelapor crash, umpan balik haptik, helper izin, dan notifikasi pintar.

### 7. Antarmuka Pengguna (`com.ilmi.termon.ui`, `ui/fragment`, `ui/adapter`, `ui/widget`, `widget`)
- `DashboardActivity.java`, `DashboardFragment.java`, `GamingFragment.java`, `GameSpaceActivity.java`: Navigasi utama, dashboard telemetri, dan pusat kontrol Game Space.
- `AgentActivity.java`, `AgentFragment.java`, `AISettingsActivity.java`, `ChatAdapter.java`, `InteractiveCardRenderer.java`: Antarmuka chat AI dengan streaming payload cepat, syntax highlighting adaptif light/dark mode, kartu interaktif, voice note, dan pengaturan API.
- `AnimatedTermonLogoView.java`, `MiniTermonLogoView.java`, `CircularGauge.java`, `TelemetryArcView.java`, `TemperatureGraph.java`, `TermonSwitch.java`: Komponen grafis kustom hemat memori dengan dukungan `clearCache()`.
- `ThermaldWidget.java` & `ThermaldWidgetActionReceiver.java`: Widget layar utama untuk pemantauan dan kontrol cepat.

### 8. Native C/C++ & AIDL (`app/src/main/native` & `app/src/main/aidl`)
- `native-lib.cpp` & `CMakeLists.txt`: Titik masuk JNI dan konfigurasi kompilasi CMake untuk ABI `arm64-v8a` dan `armeabi-v7a`.
- `root/`: `thermal_native.cpp`, `gpu_native.cpp`, `sysman.cpp`, `sysman_extended.cpp`, `process_profiler.cpp`, `shell_bridge.cpp`, `agent_bridge.cpp`, `uinput_engine.cpp`, `security_scanner.cpp`, `encrypt.cpp`.
- `anti/`: `integrity.cpp` (pemeriksaan integritas lokal opsional untuk APK dan pustaka native; stub anti-debug, anti-Frida, anti-hook, anti-ptrace, dan self-destruct telah dihapus sepenuhnya demi auditabilitas open-source).
- `daemon/thermald_daemon.c`: Daemon pemantau suhu ringan berbasis C.
- `aidl/`: Kontrak IPC `IShellUserService` dan `IPopupUserService` untuk integrasi Shizuku tanpa root dan jendela melayang VirtualDisplay.

## Catatan Rilis v1.0.3

- **Keamanan AI Sentinel Layer**: Policy gate 3-tier fail-closed (`SentinelPolicy`) dengan dialog konfirmasi UI di luar chat, isolasi kredensial surrogate (`CredentialProxy`), log audit lokal (`AgentAuditLog`), serta redaksi URL sensitif (`reset-password`, `verify-email`, `?token=`) pada notifikasi, aksesibilitas, dan `deep_sys_logcat`.
- **Mode Tugas Otonom, Live File Diff & Efisiensi Token**: Loop otonom `Plan -> Execute -> Verify` tanpa batas langkah keras dengan detektor loop otomatis 3x, layanan latar belakang ber-tombol Stop (`AutonomousTaskService`), kompresi output non-ML Java 8 (`ToolOutputCompressor` SmartCrusher + CCR lokal `read_raw_output` + prefix caching stabil), batch compaction utuh per turn di ~75%, 5 static code tools zero-token, serta Live File Diff Viewer (`+N -M`, lazy load diff, 1-click Rollback) di sheet `Pipeline Tugas`.
- **Ekspansi AI & UI Borderless**: Bridge opsional ke Termux via intent `RUN_COMMAND` (`TermuxBridge`), fail-closed scanner pada `CustomSkillStore`, pembersihan seluruh wrapper lingkaran/kotak luar ikon (`badge_bg`, `bg_termon_icon_badge`, `header_circle_bg`), serta panah kembali ramping proporsional.
- **Lokalisasi Portugis Brasil (`pt-BR`)**: Dukungan bahasa `pt-BR` penuh berkat kontribusi [@LordFireRJ](https://github.com/LordFireRJ) (PR #1).

## Kontributor

- [@LordFireRJ](https://github.com/LordFireRJ): Terjemahan Bahasa Portugis Brasil (`pt-BR`).

### Catatan Rilis v1.0.2

- **Audit & Pengerasan Menyeluruh (160+ Perbaikan)**: Penyelesaian bug stabilitas, konkurensi, kebocoran resource, kompatibilitas Android 14/15 (`targetSdk 34`, 48-bit ARM64 VA & 16KB page size), serta pembersihan 21 file tidak terpakai.
- **Keamanan AI Agent, Aksesibilitas & CI/CD**: Gerbang konfirmasi Tier-3 dan `gh_push`, perlindungan file `trajectories.jsonl` dan `skills/`, filter notifikasi & screenshot sensitif, proteksi anti-tapjacking pada layar sensitif, verifikasi SHA-256 Gradle Wrapper, serta SHA-pinning pada GitHub Actions.

### Catatan Rilis v1.0.1

- **Resolusi Per-Game Anti-Gagal (Android 12-16 & ROM OEM)**: Perbaikan jalur `ShizukuBridge` (`device_config` + `cmd game` multi-fallback + `am force-stop` saat skala berubah) serta penghapusan false-positive `dumpsys game` global agar pengaturan resolusi game berjalan konsisten di Infinix XOS dan ROM OEM lainnya.
- **Anti-Spam Pop-Up Game Saat Bermain**: Filter overlay transien OEM/sistem, perlindungan sesi saat sidebar atau aplikasi mengambang dibuka, serta cooldown banner peluncuran game agar notifikasi resolusi/mode game tidak muncul berulang di tengah pertandingan.
- **Sidebar Game Mepet Tepi & Proporsional**: Penyesuaian window edge-to-edge (`FLAG_LAYOUT_NO_LIMITS` + `setFitInsetsTypes(0)`), kompensasi punch-hole pada padding dalam, lebar adaptif terhadap dimensi layar nyata agar header `TERMON` dan label aksi tidak terpotong, serta sinkronisasi otomatis saat rotasi layar.
- **Grafik Tren Suhu Dual CPU/GPU**: Pemisahan seri CPU dan GPU tanpa fallback baterai, touch-scrub riwayat 12 jam, dan garis baseline instan sejak sampel pertama.
- **Keamanan & Transparansi Build**: Penghapusan stub native `anti/` yang tidak terpakai dan publikasi otomatis checksum `SHA-256` pada setiap rilis GitHub Actions.

## Instalasi & Verifikasi APK

1. **Verifikasi Checksum SHA-256**: Unduh `Termon-v1.0.3-release.apk` beserta file `Termon-v1.0.3-release.apk.sha256` dari GitHub Releases, lalu cocokan nilai hash-nya dengan output log build publik pada tab **GitHub Actions**:

```bash
sha256sum -c Termon-v1.0.3-release.apk.sha256
```

2. **Instalasi Bersih**: Pasang APK melalui **ADB**, installer standar Android, atau Shizuku:

```bash
adb install Termon-v1.0.3-release.apk
```

3. **Build Sendiri dari Source**: Untuk kontrol penuh atas biner yang terpasang, kompilasi langsung dari kode sumber di repositori ini menggunakan instruksi di bawah.

## Build dari Source

Prasyarat: **JDK 17**, **Android SDK 34**, **NDK `23.1.7779620`**, dan **CMake `3.18.1`**.

Untuk build lokal tanpa keystore rilis (Debug APK):

```bash
chmod +x gradlew
./gradlew assembleDebug --no-daemon --stacktrace
```

Untuk build Release bertanda tangan (`assembleRelease`), siapkan 5 environment variable wajib: `TERMON_KEYSTORE_PATH`, `TERMON_KEYSTORE_PASS`, `TERMON_KEY_ALIAS`, `TERMON_KEY_PASS`, dan `TERMON_EXPECTED_SIG_HASH`.

GitHub Actions (`.github/workflows/build.yml`) juga sudah dikonfigurasi otomatis untuk mem-build APK Release siap install beserta checksum `SHA-256` pada setiap push ke branch `main`.

## Dukungan & Donasi

Termon dikembangkan secara mandiri dan dibuka gratis untuk komunitas. Jika proyek ini membantu aktivitas atau perangkatmu, kamu bisa ikut mendukung pengembangan Termon (mendukung **QRIS, GoPay, DANA, OVO, transfer bank lokal, serta PayPal & kartu internasional**):

- **[Dukung lewat SociaBuzz Tribe](https://sociabuzz.com/dzul019/tribe)**

## Lisensi

Proyek ini dirilis di bawah **[MIT License](LICENSE)** oleh Muhammad Dzul Ilmi (`dzul019`). Kamu bebas mempelajari, memodifikasi, dan mendistribusikan ulang kode ini dengan tetap menyertakan pemberitahuan hak cipta dan lisensi aslinya.
