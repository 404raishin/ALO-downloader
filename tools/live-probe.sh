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
