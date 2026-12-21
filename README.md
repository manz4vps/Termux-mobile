# VS Mobile

VS Code (code-server) di Android: proot + Ubuntu/Debian. APK kecil, distro & code-server diunduh saat dipilih.

1. Push repo ini ke GitHub (repo **public**).
2. Tab **Actions** -> **Build Assets (rootfs + code-server)** -> **Run workflow**. Cukup sekali (ulangi kalau mau refresh distro/code-server).
3. Build APK jalan otomatis tiap push. Hasilnya di **Releases**: `b1.apk`, `b2.apk`, ...
4. Install APK, pilih distro, tunggu download + ekstrak.

Tips Android 12+: kalau server sering mati, lewat adb:
`adb shell settings put global settings_enable_monitor_phantom_procs false`
