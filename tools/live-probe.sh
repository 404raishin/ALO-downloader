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
# as an anonymous guest, to tell an X-side change from an ALO bug.
x_links=(
  "https://x.com/SpaceX/status/2077785645645209727"
  "https://twitter.com/BrooklynNets/status/1349794411333394432"
  "https://x.com/NASA/status/1880000000000000000"
)
for url in "${x_links[@]}"; do
  out=$(timeout 120 yt-dlp --no-config -v --simulate --no-playlist --print "%(extractor)s %(id)s %(height)sp" "$url" 2>&1 | grep -iE "error|warning|twitter\]|^twitter" | tail -n 6 | tr '\n' ' ')
  echo "PROBE-X yt-dlp | $url | $out"
done
for v in 1.32.17 latest; do
  python -m venv "/tmp/gdl-$v" >/dev/null
  if [ "$v" = latest ]; then "/tmp/gdl-$v/bin/pip" install --quiet -U gallery-dl; else "/tmp/gdl-$v/bin/pip" install --quiet "gallery-dl==$v"; fi
  ver=$("/tmp/gdl-$v/bin/gallery-dl" --version)
  for url in "${x_links[@]}"; do
    out=$(timeout 120 "/tmp/gdl-$v/bin/gallery-dl" --config-ignore -v --simulate "$url" 2>&1 | grep -iE "error|warning|abort|unavailable|graphql|\.(jpg|mp4|png)" | tail -n 6 | tr '\n' ' ')
    echo "PROBE-X gallery-dl $ver | $url | $out"
  done
done
