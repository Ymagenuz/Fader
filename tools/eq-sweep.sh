#!/usr/bin/env bash
# Measures how closely the equalizer's response at the Bluetooth output follows its curve.
#
# For each tone frequency it plays a quiet sine through the debug build's receiver, reads the
# output level with Fader off, then applies a series of equalizer settings and prints how far
# each reading is from what the app says the curve should leave at that frequency (headroom
# included). The fader stays at 99.9%, so the effect is attached even with a flat curve; its
# -0.02 dB is part of the target.
#
# Needs: the debug build installed, the phone on adb, audio routed to Bluetooth, nothing else
# playing, and nobody touching the volume while it runs. Takes about 10 s per frequency.
# Leaves Fader switched on at 100% with the equalizer off and flat when it finishes; the
# Bluetooth output's own equalizer settings are not kept.
#
# usage: tools/eq-sweep.sh [HZ...]
set -u

. "$(dirname "$0")/lib.sh"

# Band centres and the points halfway between them, on a log scale.
FREQS=${*:-31 44 63 88 125 177 250 354 500 707 1000 1414 2000 2828 4000 5657 8000 11314 16000}
FLAT=0,0,0,0,0,0,0,0,0,0
PATTERNS="flat=$FLAT
1k+6=0,0,0,0,0,6,0,0,0,0
1k-6=0,0,0,0,0,-6,0,0,0,0
bass=6,5.5,4,2,0.5,0,0,0,0,0
zigzag=6,-6,6,-6,6,-6,6,-6,6,-6"
POSITION=0.999
TONE_DBFS=-20

# Sends a broadcast and prints the result data, which is where `curveAt` puts its answer.
ask() {
  "$ADB" shell am broadcast -n app.fader/.debug.DebugReceiver "$@" | tr -d '\r' |
    sed -n 's/.*data="\([^"]*\)".*/\1/p'
}

# The tone must never end up on the phone's own speaker at full level.
stop() {
  dbg --es tone off --ez eq false --es eqGains "$FLAT" --ef position 1.0
  echo "$1" >&2
  exit 1
}

on_bluetooth || { echo "Media is not routed to a Bluetooth output; nothing played." >&2; exit 1; }

printf '%-6s %-7s |' "Hz" "off"
for p in $PATTERNS; do printf ' %15s' "${p%%=*}"; done
echo
echo "       dBFS    | error against the curve in dB (target dB)"

fader_db=$(awk -v p="$POSITION" 'BEGIN { printf "%.3f", 40 * log(p) / log(10) }')
dbg --es tone on --ef toneDb "$TONE_DBFS" --es probe off
for hz in $FREQS; do
  # Switching Fader off ramps back to the untouched level before the effect is released.
  dbg --ez enabled false --ef toneHz "$hz"; sleep 3.2
  base=$(level)
  [ "$base" = nan ] && stop "No Bluetooth output is playing at $hz Hz; stopped."
  dbg --ez enabled true --ef position "$POSITION" --ez eq true --es eqGains "$FLAT"; sleep 1.6
  row=$(printf '%-6s %-7s |' "$hz" "$base")
  for p in $PATTERNS; do
    target=$(ask --es eqGains "${p#*=}" --ef curveAt "$hz")
    sleep 1.0
    now=$(level)
    [ "$now" = nan ] && stop "The Bluetooth output went away at $hz Hz; stopped."
    row="$row $(awk -v a="$now" -v b="$base" -v t="$target" -v f="$fader_db" 'BEGIN {
      printf "%+7.1f(%+6.1f)", a - b - f - t, t }')"
  done
  echo "$row"
done
dbg --es tone off --ez eq false --es eqGains "$FLAT" --ef position 1.0
