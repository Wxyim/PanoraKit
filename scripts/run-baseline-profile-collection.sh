#!/usr/bin/env bash
set -euo pipefail

# Creates a fresh API-level AVD, boots it headless with the Android CLI, runs the baseline profile
# collection, and tears everything down again. Each invocation is independent so the workflow's
# retry step gets a clean emulator rather than a half-dead one.

: "${ANDROID_SDK_ROOT:?ANDROID_SDK_ROOT must be set}"
: "${EMULATOR_API_LEVEL:?EMULATOR_API_LEVEL must be set}"
: "${PROFILE_ABI:?PROFILE_ABI must be set}"

android="$ANDROID_SDK_ROOT/cmdline-tools/latest/bin/android"
adb="$ANDROID_SDK_ROOT/platform-tools/adb"
avd_name="${AVD_NAME:-test}"
target_tag="${EMULATOR_TAG:-google_apis}"
target_abi="${EMULATOR_ABI:-$PROFILE_ABI}"
report_dir="build/reports/baseline-profile"

export ANDROID_USER_HOME="${ANDROID_USER_HOME:-$HOME/.android}"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"

mkdir -p "$report_dir"

MON_PID=""
LOG_PID=""
EMULATOR_STARTED=0

cleanup() {
  local rc=$?
  trap - EXIT
  if [ -n "$LOG_PID" ]; then kill "$LOG_PID" >/dev/null 2>&1 || true; fi
  if [ -n "$MON_PID" ]; then kill "$MON_PID" >/dev/null 2>&1 || true; fi
  if [ "$EMULATOR_STARTED" = "1" ]; then
    timeout 30 "$android" --sdk="$ANDROID_SDK_ROOT" emulator stop "$avd_name" >/dev/null 2>&1 || true
    for _ in {1..30}; do
      if [ -z "$(timeout 5 "$adb" devices 2>/dev/null | awk 'NR > 1 && $2 == "device" { print $1 }')" ]; then
        break
      fi
      sleep 1
    done
    timeout 10 "$adb" kill-server >/dev/null 2>&1 || true
  fi
  exit "$rc"
}
trap cleanup EXIT

# The old emulator-runner action created its AVD at the start of every attempt; remove any
# leftover from a previous attempt before creating the fresh one.
"$android" --sdk="$ANDROID_SDK_ROOT" emulator remove "$avd_name" --force >/dev/null 2>&1 || true

# ANDROID_CLI_EMULATOR_CREATE_V2 enables the Android CLI AVD builder with --api/--tag/--abi and
# hardware overrides. The hardware mirrors the previous action configuration: 4G RAM, 1G app heap,
# 4 cores, an 8G data partition (the API 37 image defaults to 800 MiB and fills up during boot),
# no cameras or audio, and SwiftShader so the headless runner needs no host GPU.
ANDROID_CLI_EMULATOR_CREATE_V2=1 "$android" --sdk="$ANDROID_SDK_ROOT" emulator create "$avd_name" \
  --profile medium_phone \
  --api "$EMULATOR_API_LEVEL" \
  --tag "$target_tag" \
  --abi "$target_abi" \
  --ram 4G \
  --heap 1024M \
  --internal-storage 8G \
  --cores 4 \
  --camera-back none \
  --camera-front none \
  --config hw.gpu.mode=swiftshader \
  --config hw.audioInput=no \
  --config hw.audioOutput=no \
  --config fastboot.forceFastBoot=no

echo "Starting emulator $avd_name (API $EMULATOR_API_LEVEL)"
EMULATOR_STARTED=1
QEMU_AUDIO_DRV=none ANDROID_CLI_EMULATOR_BOOT_TIMEOUT_MS=600000 \
  "$android" --sdk="$ANDROID_SDK_ROOT" emulator start "$avd_name" --headless --cold

serial="$("$adb" devices | awk 'NR > 1 && $2 == "device" { print $1; exit }')"
if [ -z "$serial" ]; then
  echo "::error::No emulator device is online after boot"
  exit 1
fi
export ANDROID_SERIAL="$serial"

# The previous emulator-runner action disabled animations before running its script. Gradle also
# disables them for instrumentation tests, but the UiAutomator journeys interact with system UI and
# window transitions too, so keep the device-wide scales off.
"$adb" shell settings put global window_animation_scale 0
"$adb" shell settings put global transition_animation_scale 0
"$adb" shell settings put global animator_duration_scale 0

# Host memory sampler: the known emulator flake kills the emulator process on the host with no
# guest-side trace, so this is the run's only record of how close the host was to its limit.
( while true; do date -u +%H:%M:%S; free -m | head -2; ps -eo rss,comm --sort=-rss | head -8; sleep 15; done ) > "$report_dir/host-memory.txt" 2>&1 &
MON_PID=$!

# Logcat is streamed for the whole collection, not dumped afterwards: when the AVD dies mid-run, a
# post-run dump finds no device and captures nothing, while a stream keeps every line up to the
# death, including the generator's per-leg `journey ...` trail.
stdbuf -oL -eL "$adb" logcat -b all -v threadtime > "$report_dir/logcat.txt" 2>&1 &
LOG_PID=$!

set +e
./gradlew :app:generateBaselineProfile \
  -Pabi.app.list="$PROFILE_ABI" \
  -Pstartup.gate.enabled=false \
  -Prelease.signing.required=false \
  -Dorg.gradle.jvmargs="-Xmx4g -XX:MaxMetaspaceSize=1g -XX:+UseG1GC -XX:+ParallelRefProcEnabled -Dfile.encoding=UTF-8" \
  --no-daemon
rc=$?
set -e

# Gradle can return BUILD SUCCESSFUL with 0 tests when the device test fails before running (e.g.
# the APK never installs), and the baseline-profile plugin then deletes the source profile files it
# failed to regenerate. Check the produced files explicitly so a silent no-op fails this attempt
# (and triggers the retry) instead of reaching the commit step.
if [ "$rc" -eq 0 ]; then
  for p in baseline-prof.txt startup-prof.txt; do
    found=0
    for d in \
      app/src/main/baselineProfiles \
      app/src/main/generated/baselineProfiles \
      app/src/release/baselineProfiles; do
      if [ -s "$d/$p" ]; then
        found=1
      fi
    done
    if [ "$found" -ne 1 ]; then
      echo "::error::Gradle succeeded but produced no $p"
      rc=1
    fi
  done
fi

kill "$LOG_PID" "$MON_PID" >/dev/null 2>&1 || true
LOG_PID=""
MON_PID=""
sleep 1
if [ ! -s "$report_dir/logcat.txt" ]; then
  timeout 60 "$adb" logcat -b all -d > "$report_dir/logcat.txt" || true
fi

exit "$rc"
