#!/usr/bin/env bash
# A deterministic six second stream, stored only in the instrumentation APK.
set -euo pipefail
cd "$(dirname "$0")/.."
target=app/src/androidTest/assets/stage
mkdir -p "$target"
cd "$target"
ffmpeg -loglevel error -y \
  -f lavfi -i 'color=c=0x161616:s=1280x720:r=24,drawgrid=w=80:h=80:t=2:c=0x323232' \
  -f lavfi -i 'color=c=0x60DE9E:s=80x720:r=24' \
  -f lavfi -i 'anullsrc=r=44100:cl=stereo' \
  -filter_complex 'overlay=x=(W-w)*(0.5+0.45*sin(t*1.6)):y=0' -t 6 \
  -c:v libx264 -preset ultrafast -pix_fmt yuv420p -profile:v baseline -g 24 -sc_threshold 0 \
  -c:a aac -f hls -hls_time 1 -hls_list_size 0 original.m3u8
# Independently verify the source frames before testing Android's output.
python3 - <<'PY'
import subprocess
for second in (0, 3):
    row = subprocess.check_output([
        'ffmpeg', '-v', 'error', '-i', 'original.m3u8', '-ss', str(second), '-vframes', '1',
        '-vf', 'scale=320:180', '-pix_fmt', 'rgb24', '-f', 'rawvideo', '-'
    ])[320*40*3:320*41*3]
    stripe = [x for x in range(320) if row[x*3+1] > row[x*3]+30]
    assert len(stripe) > 10 and (second != 3 or max(stripe) < 90), stripe[:12]
    print('Verified source stripe', second, min(stripe), max(stripe))
PY
# A client that chooses by bandwidth or starts small will hit a missing file.
cat > master.m3u8 <<'HLS'
#EXTM3U
#EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=320x180
small.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=1280x720
original.m3u8
HLS
sed 's/^original.m3u8$/missing.m3u8/;s/^small.m3u8$/original.m3u8/' master.m3u8 > unavailable.m3u8
