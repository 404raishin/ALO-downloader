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
