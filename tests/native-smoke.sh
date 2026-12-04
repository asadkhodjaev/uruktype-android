#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
cmake -S app/src/main/cpp -B "$tmp/build" -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=ON
cmake --build "$tmp/build" --target localnote --parallel 4
# Public test voice is synthesized to avoid using any user audio.
if command -v espeak-ng >/dev/null; then speaker=espeak-ng
elif command -v espeak >/dev/null; then speaker=espeak
else sudo apt-get update -qq && sudo apt-get install -y espeak-ng; speaker=espeak-ng; fi
"$speaker" -v ru -s 135 -w "$tmp/ru.wav" 'Это тест. Проверка распознавания русской речи.'
python3 - "$tmp/ru.wav" "$tmp/ru.pcm" <<'PY'
import sys,wave,struct,math
with wave.open(sys.argv[1],'rb') as f:
    assert f.getnchannels()==1 and f.getsampwidth()==2
    rate=f.getframerate()
    samples=struct.unpack('<%dh'%f.getnframes(),f.readframes(f.getnframes()))
n=round(len(samples)*16000/rate)
out=[]
for i in range(n):
    p=i*rate/16000; a=min(int(p),len(samples)-1); b=min(a+1,len(samples)-1)
    out.append(round(samples[a]+(samples[b]-samples[a])*(p-a)))
open(sys.argv[2],'wb').write(struct.pack('<%dh'%n,*out))
PY
curl --fail --location --retry 2 --max-time 180 --output "$tmp/multi.bin" 'https://huggingface.co/ggerganov/whisper.cpp/resolve/0b364b566045a405be7225ee1e415a073e04da77/ggml-small-q5_1.bin'
echo "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb  $tmp/multi.bin" | sha256sum -c
javac -encoding UTF-8 -d "$tmp/classes" app/src/main/java/uz/localnote/NativeWhisper.java tests/NativeSmoke.java
timeout 220 java -Djava.library.path="$tmp/build" -cp "$tmp/classes" uz.localnote.NativeSmoke "$tmp/multi.bin" "$tmp/ru.pcm" ru
