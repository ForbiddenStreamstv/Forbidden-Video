package com.nuvio.tv.core.player

import android.media.MediaCodecList
import com.nuvio.tv.domain.model.Stream

/**
 * Forbidden Video: what resolutions this TV's video decoders can actually play, so streams it
 * can't decode (e.g. 8K "AI upscale" files on a 4K box) are hidden instead of failing to play.
 */
object DeviceVideoSupport {

    private val supports8k: Boolean by lazy { anyDecoderSupports(7680, 4320) }
    private val supports4k: Boolean by lazy { anyDecoderSupports(3840, 2160) }

    private fun anyDecoderSupports(width: Int, height: Int): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder }
            .any { info ->
                info.supportedTypes.any { type ->
                    (type.equals("video/hevc", true) || type.equals("video/avc", true) ||
                        type.equals("video/av01", true) || type.equals("video/x-vnd.on2.vp9", true)) &&
                        runCatching {
                            info.getCapabilitiesForType(type).videoCapabilities?.isSizeSupported(width, height) == true
                        }.getOrDefault(false)
                }
            }
    }.getOrDefault(true)

    private val eightK = Regex("""(?i)(\b4320p\b|\b8k\b|\b7680x4320\b)""")
    private val fourK = Regex("""(?i)(\b2160p\b|\b4k\b|\buhd\b|\b3840x2160\b)""")

    /** True if the stream looks like a resolution this TV can't decode. */
    fun isTooBigForThisTv(stream: Stream): Boolean {
        val text = listOfNotNull(stream.name, stream.title, stream.description, stream.quality,
            stream.behaviorHints?.filename).joinToString(" ")
        if (!supports8k && eightK.containsMatchIn(text)) return true
        if (!supports4k && fourK.containsMatchIn(text)) return true
        return false
    }
}
