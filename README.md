# ManzShell

Terminal Linux (Ubuntu/Debian) di Android lewat proot, tanpa root. Ringan di RAM.

Isi app (tab di bagian atas, ala sshx):

- **＋** buka terminal baru (bisa banyak, tiap terminal punya tab sendiri)
- **📁 File**: file manager untuk workspace, home, seluruh isi Linux, dan penyimpanan HP (salin, pindah, ganti nama, hapus, edit teks, buka folder di terminal)
- **🔌 Port**: port yang terbuka dari server di terminal (buka di browser, salin URL, cek bisa diakses dari perangkat lain), plus daftar proses dan pemakaian RAM
- **⚙ Setelan**: font terminal, background, layar menyala, izin file, ganti distro, cek update
- **● ms**: ping ke router (ketuk untuk detail)

Jalan di HP 64-bit (arm64) dan 32-bit (armv7).

## Pasang

1. Push repo ini ke GitHub (repo **public**).
2. Tab **Actions** -> **Build Assets (rootfs)** -> **Run workflow**. Cukup sekali (ulangi kalau mau refresh distro). Hasilnya `manifest.json` (64-bit) dan `manifest-armhf.json` (32-bit).
3. Build APK jalan otomatis tiap push. Hasilnya di **Releases**: `b1.apk`, `b2.apk`, ...
4. Install APK, pilih distro, tunggu download + ekstrak.

Folder project: `/root/workspace` (di HP: `VSMobile`). Penyimpanan HP: `/sdcard` (butuh izin "akses semua file").

## Biar tidak dimatikan di background

Izinkan "tanpa batasan baterai" untuk ManzShell (app memintanya sekali, atau lewat Setelan). HP Xiaomi/Oppo/Vivo/Samsung biasanya punya pengaturan tambahan: aktifkan "Autostart" dan kunci app di recent apps.
Android 12+: kalau proses sering mati, lewat adb:
`adb shell settings put global settings_enable_monitor_phantom_procs false`
