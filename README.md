# VS Mobile

VS Code (code-server) offline di Android: proot + rootfs Ubuntu/Debian + code-server, semua dibundel di APK.

1. Push repo ini ke GitHub (repo **public** supaya auto-update jalan).
2. Tab **Actions** → build jalan otomatis tiap push (atau Run workflow).
3. APK ada di **Releases**: `b1.apk`, `b2.apk`, ...
4. Install b1. Build berikutnya: app menawarkan update sendiri saat dibuka.

Tips Android 12+: kalau server sering mati sendiri, lewat adb:
`adb shell settings put global settings_enable_monitor_phantom_procs false`
