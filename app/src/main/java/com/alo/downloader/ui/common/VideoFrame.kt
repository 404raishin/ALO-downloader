package com.alo.downloader.ui.common

import coil3.request.ImageRequest
import coil3.video.videoFramePercent

/** For a video, a frame a little way in: the very first frame is often black. */
fun ImageRequest.Builder.earlyVideoFrame(): ImageRequest.Builder = videoFramePercent(0.1)
