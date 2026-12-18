#!/usr/bin/env bash
# Asks desktop yt-dlp (the same version family the app bundles) about each public test link,
# from the CI runner itself. If this fails too, the site refused the runner's IP; if this
# works but LiveShareTest fails, the bug is in ALO.
set -u
links=(
  "https://www.youtube.com/watch?v=jNQXAC9IVRw"
  "https://youtube.com/shorts/aDONt3ylEos"
  "https://x.com/SpaceX/status/2077785645645209727"
  "https://twitter.com/BrooklynNets/status/1349794411333394432?s=20"
  "https://www.instagram.com/reel/De3BWMGKafR/"
  "https://www.facebook.com/cnn/videos/10155529876156509/"
  "https://www.facebook.com/reel/1195289147628387"
  "https://www.facebook.com/watch/?v=647537299265662"
  "https://www.tiktok.com/@leenabhushan/video/6748451240264420610"
  "https://vimeo.com/76979871"
  "https://www.reddit.com/r/videos/comments/6rrwyj/that_small_heart_attack/"
)
for url in "${links[@]}"; do
  out=$(timeout 120 yt-dlp --no-config --simulate --no-playlist --print "%(extractor)s %(id)s %(height)sp" "$url" 2>&1 | tail -n 2 | tr '\n' ' ')
  echo "PROBE | $url | $out"
done

# X / Twitter: desktop yt-dlp and gallery-dl (the version bundled in ALO, then the newest)
# as an anonymous guest, to tell an X-side change from an ALO bug. All links run at the
# same time, because X may rate-limit many requests from one address.
x_links=(
  "https://twitter.com/starwars/status/665052190608723968"
  "https://twitter.com/captainamerica/status/719944021058060289"
  "https://twitter.com/BrooklynNets/status/1349794411333394432"
  "https://x.com/SpaceX/status/2077785645645209727"
  "https://twitter.com/primevideouk/status/1578401165338976258"
  "https://twitter.com/CAF_Online/status/1349365911120195585"
  "https://twitter.com/SamsungMobileSA/status/1348609186725289984"
  "https://twitter.com/SouthamptonFC/status/1347577658079641604"
  "https://x.com/historyinmemes/status/1790637656616943991"
  "https://x.com/TopHeroes_/status/2001950365332455490"
)
probe_x() {  # label, then the command without the URL
  local label=$1; shift
  local i=0
  for url in "${x_links[@]}"; do
    i=$((i + 1))
    ( export XDG_CACHE_HOME; XDG_CACHE_HOME=$(mktemp -d)  # own cache: parallel gallery-dl runs would lock one shared database
      out=$(timeout 120 "$@" "$url" 2>&1 | grep -iE "error|abort|unavailable|\.(jpg|mp4|png|m3u8)|^[a-z:]+ [0-9]+ " | grep -v "ffmpeg not found" | tail -n 4 | tr '\n' ' ' | cut -c1-400)
      echo "PROBE-X $label | ${url##*/} | $out" ) &
  done
  wait
}
probe_x "yt-dlp $(yt-dlp --version)" yt-dlp --no-config --simulate --no-playlist --print "%(extractor)s %(id)s %(height)sp %(duration)ss"
for v in 1.32.17 latest; do
  python -m venv "/tmp/gdl-$v" >/dev/null
  if [ "$v" = latest ]; then "/tmp/gdl-$v/bin/pip" install --quiet -U gallery-dl; else "/tmp/gdl-$v/bin/pip" install --quiet "gallery-dl==$v"; fi
  ver=$("/tmp/gdl-$v/bin/gallery-dl" --version)
  probe_x "gallery-dl $ver" "/tmp/gdl-$v/bin/gallery-dl" --config-ignore -g
done

# Telegram public video speed: one connection vs four HTTP ranges at once (temporary diagnostic).
tg_probe() {
  local page urls best=0 url=""
  for ch in telegram durov tginfo; do
    page=$(curl -s -A "Mozilla/5.0" "https://t.me/s/$ch")
    urls+=" $(grep -oE 'https://cdn[0-9]*\.(telesco\.pe|cdn-telegram\.org)/file/[^"'"'"' ]+\.mp4[^"'"'"' ]*' <<<"$page" | sort -u | head -8)"
  done
  for u in $urls; do
    len=$(curl -sI -A "Mozilla/5.0" "$u" | grep -i '^content-length' | tr -dc 0-9)
    [ -n "$len" ] && [ "$len" -gt "$best" ] && best=$len && url=$u
  done
  echo "PROBE-TG largest=$best bytes ranges=$(curl -sI -A 'Mozilla/5.0' "$url" | grep -i '^accept-ranges' | tr -d '\r')"
  [ -z "$url" ] && return
  t0=$(date +%s.%N); curl -s -A "Mozilla/5.0" -o /tmp/tg1 "$url"; t1=$(date +%s.%N)
  echo "PROBE-TG one-connection $(stat -c %s /tmp/tg1) bytes in $(echo "$t1 - $t0" | bc) s"
  part=$(( (best + 3) / 4 ))
  t0=$(date +%s.%N)
  for i in 0 1 2 3; do s=$((i * part)); e=$((s + part - 1)); curl -s -A "Mozilla/5.0" -r "$s-$e" -o "/tmp/tg4.$i" "$url" & done; wait
  t1=$(date +%s.%N)
  cat /tmp/tg4.0 /tmp/tg4.1 /tmp/tg4.2 /tmp/tg4.3 > /tmp/tg4
  echo "PROBE-TG four-ranges $(stat -c %s /tmp/tg4) bytes in $(echo "$t1 - $t0" | bc) s same=$(cmp -s /tmp/tg1 /tmp/tg4 && echo yes || echo no)"
  rm -f /tmp/tg1 /tmp/tg4 /tmp/tg4.*
}
tg_probe
