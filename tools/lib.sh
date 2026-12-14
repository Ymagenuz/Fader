# Helpers shared by the on-device measurement scripts. Sourced, not run.
#
# Levels come from the "Signal power history" that `dumpsys media.audio_flinger` keeps for the
# output thread, which is the signal after all effects, as it is handed to the Bluetooth stack.

ADB=${ADB:-${ANDROID_HOME:+$ANDROID_HOME/platform-tools/}adb}

dbg() { "$ADB" shell am broadcast -n app.fader/.debug.DebugReceiver "$@" >/dev/null; }

# Prints the recent 50 ms power readings (dBFS, oldest first) of the output thread that is
# playing to Bluetooth, or nothing if there is none.
readings() {
  "$ADB" shell dumpsys media.audio_flinger | tr -d '\r' | awk '
    /^Output thread/ { emit(); dev = ""; standby = ""; all = ""; fine = 0; inthread = 1 }
    /^(Input thread|-)/ { emit(); inthread = 0 }
    inthread && /Output devices?:/ { dev = $0 }
    inthread && /^  Standby:/ { standby = $2 }
    inthread && /Signal power history \(resolution: 50/ { fine = 1; all = ""; next }
    inthread && fine && /^ +[0-9][0-9]-[0-9][0-9] [0-9:.]+:/ {
      line = $0; sub(/^ +[0-9-]+ [0-9:.]+:/, "", line); gsub(/[\[\]]/, " ", line)
      sub(/sum\(.*/, "", line); all = all " " line; next
    }
    inthread && fine { fine = 0 }
    function emit() {
      if (!inthread || done) return
      if (dev ~ /BLUETOOTH|BLE/ && standby == "no") { print all; done = 1 }
    }
    END { emit() }'
}

# Mean of the last four readings, or "nan" if the output is not playing to Bluetooth.
level() {
  readings | awk '{ if (NF < 4) { print "nan"; exit }
    s = 0; for (i = NF - 3; i <= NF; i++) { if ($i !~ /^-?[0-9.]+$/) { print "nan"; exit } s += $i }
    printf "%.1f\n", s / 4; found = 1 } END { if (!NR) print "nan" }'
}

on_bluetooth() {
  "$ADB" shell dumpsys audio | tr -d '\r' | grep -A 7 '^- STREAM_MUSIC' | grep -qE 'Devices:.*(bt_|ble_)'
}
