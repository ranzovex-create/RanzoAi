#!/system/bin/sh
# Disable from Magisk, or create /data/adb/modules/max_assistant/disable from recovery.
PKG=com.aistudio.maxvoiceassistant.kxlpqa
SERVICE=$PKG/com.example.service.JarvisVoiceService
STOP=/data/adb/max_assistant_stopped
until [ "$(getprop sys.boot_completed)" = "1" ] && [ -d /sdcard/Android ]; do sleep 10; done
(
  fails=0
  while true; do
    sleep 60
    [ -e /data/adb/modules/max_assistant/disable ] && exit 0
    [ -e $STOP ] && continue
    pm path $PKG >/dev/null 2>&1 || continue
    if dumpsys activity services $PKG | grep -q JarvisVoiceService; then fails=0; continue; fi
    # Give up after 5 failed starts so a crashing app cannot drain the battery.
    [ $fails -ge 5 ] && continue
    fails=$((fails + 1))
    cmd appops set $PKG RECORD_AUDIO allow
    dumpsys deviceidle whitelist +$PKG >/dev/null
    am start-foreground-service --user 0 -n $SERVICE -a ACTION_START_JARVIS_SERVICE
  done
) &
