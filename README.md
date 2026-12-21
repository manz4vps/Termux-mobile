# VS Mobile

Linux (Ubuntu/Debian) di Android lewat proot. Dua mode:

- **Terminal**: shell bash langsung, ringan di RAM. Jalan di HP 64-bit dan 32-bit.
- **VS Code**: code-server di dalam distro (lebih berat, hanya HP 64-bit).

APK kecil, distro & code-server diunduh saat dipilih.

1. Push repo ini ke GitHub (repo **public**).
2. Tab **Actions** -> **Build Assets (rootfs + code-server)** -> **Run workflow**. Cukup sekali (ulangi kalau mau refresh distro/code-server). Hasilnya termasuk `manifest.json` (64-bit) dan `manifest-armhf.json` (32-bit).
3. Build APK jalan otomatis tiap push. Hasilnya di **Releases**: `b1.apk`, `b2.apk`, ...
4. Install APK, pilih mode, pilih distro, tunggu download + ekstrak.

Folder project: `/root/workspace` (di HP: `VSMobile`). Penyimpanan HP: `/sdcard` (butuh izin "akses semua file").

Tips Android 12+: kalau proses sering mati, lewat adb:
`adb shell settings put global settings_enable_monitor_phantom_procs false`

Biar tidak dimatikan di background: izinkan "tanpa batasan baterai" untuk VS Mobile (app memintanya sekali, atau lewat menu ⋮ > Baterai & background).
HP Xiaomi/Oppo/Vivo/Samsung biasanya punya pengaturan tambahan: aktifkan "Autostart" dan kunci app di recent apps.
