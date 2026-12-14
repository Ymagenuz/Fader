#!/usr/bin/env bash
# Measures how closely the level sent to the Bluetooth output follows Fader's scale, band by band.
#
# For each tone frequency it plays a quiet sine through the debug build's receiver, reads the
# output level with Fader off, then moves the fader through a series of positions and prints
# how far each reading is from the scale (40 * log10(position) dB). Levels come from the
# "Signal power history" that `dumpsys media.audio_flinger` keeps for the output thread, which
# is the signal after all effects, as it is handed to the Bluetooth stack.
#
# Needs: the debug build installed, the phone on adb, audio routed to Bluetooth, nothing else
# playing, and nobody touching the volume while it runs. Takes about 20 s per frequency.
# Leaves Fader switched on at 100% when it finishes.
#
# usage: tools/band-sweep.sh [HZ...]
set -u

. "$(dirname "$0")/lib.sh"

BANDS=${*:-40 100 250 500 1000 2000 4000 8000 12000 16000 20000}
POSITIONS="1.0 0.9 0.75 0.5 0.25 0.1 0.05 0.03"
TONE_DBFS=-20

# The tone must never end up on the phone's own speaker at full level.
stop() {
  dbg --es tone off --ef position 1.0
  echo "$1" >&2
  exit 1
}

on_bluetooth || { echo "Media is not routed to a Bluetooth output; nothing played." >&2; exit 1; }

printf '%-6s %-7s |' "Hz" "off"
for p in $POSITIONS; do
  printf ' %9s' "$(awk -v p="$p" 'BEGIN { printf "%d%%(%.0f)", p * 100 + 0.5, 40 * log(p) / log(10) }')"
done
printf ' | %s\n' "muted"
echo "       dBFS    | error against the scale, in dB, at each fader position (target dB)              | dBFS"

dbg --es tone on --ef toneDb "$TONE_DBFS" --es probe off
for hz in $BANDS; do
  # Switching Fader off ramps the gain back to 0 dB before the effect is released.
  dbg --ez enabled false --ef toneHz "$hz"; sleep 3.2
  base=$(level)
  [ "$base" = nan ] && stop "No Bluetooth output is playing at $hz Hz; stopped."
  # A touch below 100% attaches the effect, which then stays for the 0 dB reading.
  dbg --ez enabled true --ef position 0.999; sleep 0.3
  dbg --ef position 1.0; sleep 1.6
  row=$(printf '%-6s %-7s |' "$hz" "$base")
  for p in $POSITIONS; do
    dbg --ef position "$p"; sleep 1.0
    now=$(level)
    [ "$now" = nan ] && stop "The Bluetooth output went away at $hz Hz; stopped."
    row="$row $(awk -v a="$now" -v b="$base" -v p="$p" 'BEGIN {
      printf "%+9.1f", a - b - 40 * log(p) / log(10) }')"
  done
  dbg --ef position 0.0; sleep 1.3
  muted=$(readings | awk '{ print $NF }')
  on_bluetooth || stop "The Bluetooth output went away at $hz Hz; stopped."
  echo "$row | $muted"
  dbg --ef position 1.0
done
dbg --es tone off
