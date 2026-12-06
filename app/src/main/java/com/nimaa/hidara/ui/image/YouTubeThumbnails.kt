package com.nimaa.hidara.ui.image

import android.graphics.Bitmap
import android.graphics.Color
import coil3.Image
import coil3.intercept.Interceptor
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation

/**
 * Cover art for songs that are videos (covers, remixes, "slowed" uploads): their thumbnail is the video's own
 * frame at i.ytimg.com, and the biggest size is not always there; asking for it can answer 404 or YouTube's
 * grey 120 × 90 stand-in. So the sizes are tried from the biggest down and the first real picture wins.
 *
 * The 4:3 sizes (640 × 480 and 480 × 360) carry black bars above and below a 16:9 video, which a square
 * crop would keep; those bars are trimmed off.
 */
class YouTubeThumbnails : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val data = chain.request.data as? String ?: return chain.proceed()
        val id = ID.find(data)?.groupValues?.get(1) ?: return chain.proceed()
        var last: ImageResult? = null
        for (size in SIZES) {
            val request = chain.request.newBuilder()
                .data("https://i.ytimg.com/vi/$id/$size.jpg")
                .apply { if (size in LETTERBOXED) transformations(TrimBars) }
                .build()
            val result = chain.withRequest(request).proceed()
            last = result
            if (result is SuccessResult && !placeholder(result.image, size)) return result
        }
        return last ?: chain.proceed()
    }

    private fun placeholder(image: Image, size: String): Boolean = size != "default" && image.width <= 120 && image.height <= 90

    private companion object {
        val ID = Regex("""i\.ytimg\.com/vi(?:_webp)?/([A-Za-z0-9_-]{6,})/""")
        val SIZES = listOf("maxresdefault", "sddefault", "hqdefault", "mqdefault", "default")
        val LETTERBOXED = setOf("sddefault", "hqdefault")
    }
}

/** Cuts the black bars off the top and bottom of a letterboxed frame, when there are any. */
internal object TrimBars : Transformation() {
    override val cacheKey: String = "trim-bars-1"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        if (h < 90 || w < 120) return input
        val band = (h / 8).coerceAtLeast(1)
        if (!dark(input, 0, band) || !dark(input, h - band, h)) return input
        // Bars are an eighth of a 4:3 frame each; a hair more keeps the soft edge out
        val cut = band + (h / 100).coerceAtLeast(1)
        return Bitmap.createBitmap(input, 0, cut, w, h - 2 * cut)
    }

    /** Whether the rows [from, to) are black enough to be a bar: sampled, not every pixel. */
    private fun dark(bitmap: Bitmap, from: Int, to: Int): Boolean {
        var sum = 0L
        var count = 0
        val stepX = (bitmap.width / 24).coerceAtLeast(1)
        val stepY = ((to - from) / 6).coerceAtLeast(1)
        var y = from
        while (y < to) {
            var x = 0
            while (x < bitmap.width) {
                val p = bitmap.getPixel(x, y)
                sum += (Color.red(p) + Color.green(p) + Color.blue(p)) / 3
                count++
                x += stepX
            }
            y += stepY
        }
        return count > 0 && sum / count < 14
    }
}
