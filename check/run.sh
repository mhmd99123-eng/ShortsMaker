#!/bin/bash
set -x
OUT=$1; PKG=com.mohammed.shorts; D=/data/data/$PKG; mkdir -p "$OUT"
curl -sfL -o /tmp/jfk.mp3 https://github.com/ggml-org/whisper.cpp/raw/master/samples/jfk.mp3
ffmpeg -v error -y -f s16le -ar 16000 -ac 1 -i check/ar.pcm16 /tmp/ar.wav
ffmpeg -v error -y -f lavfi -i testsrc2=s=1280x720:r=30:d=20 -i /tmp/jfk.mp3 -i /tmp/ar.wav -filter_complex "[1:a]aresample=48000,aformat=channel_layouts=stereo,apad=whole_dur=12[a];[2:a]aresample=48000,aformat=channel_layouts=stereo,apad=whole_dur=8[b];[a][b]concat=n=2:v=0:a=1[x]" -map 0:v -map "[x]" -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -t 20 /tmp/v.mp4
ffmpeg -v error -y -f lavfi -i "sine=f=880:d=5" -c:a aac -f mp4 /tmp/m1
adb root; sleep 4; adb wait-for-device
adb shell wm size 1080x2316; adb shell wm density 450
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher || true
adb shell settings put global hide_error_dialogs 1 || true
adb install -r -g app/build/outputs/apk/release/app-release.apk || exit 1
adb push /tmp/v.mp4 /sdcard/Movies/v.mp4
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies/v.mp4; sleep 4
adb shell content call --method scan_volume --uri content://media --arg external_primary || true; sleep 3
ID=$(adb shell content query --uri content://media/external/video/media --projection _id | grep -oE "_id=[0-9]+" | tail -1 | cut -d= -f2 | tr -d '\r')
echo "video id $ID"
adb logcat -c
timeout 1500 python3 check/drive.py "$OUT" "$ID"
adb logcat -d -v time | grep -E "AndroidRuntime|FATAL|ANR in|mohammed|Transformer|am_crash|am_kill|lowmemory" | grep -v " [DI]/AndroidRuntime" | tail -300 > "$OUT/logcat.txt"
adb shell cat $D/files/errors.log > "$OUT/errors.txt" 2>/dev/null; adb shell ls -laR $D/files | head -60 > "$OUT/files.txt"
for f in $(adb shell ls /sdcard/Movies/ShortsMaker | tr -d '\r'); do adb pull /sdcard/Movies/ShortsMaker/$f "$OUT/$f"; ffprobe -v error -show_entries stream=codec_type,width,height,avg_frame_rate,duration,channels -of compact "$OUT/$f" | tee "$OUT/$f.txt"; done
true
