package com.alo.downloader.ui.common

import coil3.request.ImageRequest

/** Nothing to ask for: [MediaPictures] always takes an early frame. */
fun ImageRequest.Builder.earlyVideoFrame(): ImageRequest.Builder = this
