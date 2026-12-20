package com.cressu.screendock.renderer

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log

private const val TAG = "AirplayVideo"

/**
 * Queries MediaCodecList for the decoders mirroring uses. Decisions live in [DecoderSizing].
 * Adapted from jqssun/android-airplay-server PR #31 (GPL-3.0).
 */
object DecoderCaps {
    const val MIME_AVC = MediaFormat.MIMETYPE_VIDEO_AVC
    const val MIME_HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC

    /** True when any decoder (hardware or software) handles H.265. */
    fun hasDecoder(mime: String): Boolean = decoders(mime, MediaCodecList.ALL_CODECS).isNotEmpty()

    /** What the receiver tells senders it can take (size, rate and whether H.265 is offered). */
    data class Advertised(val width: Int, val height: Int, val fps: Int, val h265: Boolean)

    /**
     * Chooses the advertised size, frame rate and codec for the wanted panel size.
     *
     * The mode comes from the H.264 decoder (always available to the sender): native size at the
     * wanted rate, then at 30 fps unless the user chose the rate, then smaller aligned sizes
     * ([DecoderSizing.chooseMode]). H.265 is offered only when the user wants it AND the default
     * HEVC decoder is a hardware one that accepts that final size and rate; otherwise H.264 only.
     * (Support case: Galaxy A03s, Helio P35, advertised 1048x468@60 +H.265 and dropped iPhones.)
     */
    fun chooseAdvertised(width: Int, height: Int, fps: Int, fpsExplicit: Boolean, h265Wanted: Boolean): Advertised {
        val avc = defaultVideoCaps(MIME_AVC)
        val limits = DecoderSizing.combine(
            listOf(avc?.let { DecoderSizing.Limits(it.supportedWidths.upper, it.supportedHeights.upper) }),
        )
        val mode = DecoderSizing.chooseMode(
            width, height, fps, fpsExplicit, limits,
            alignW = avc?.widthAlignment ?: 1, alignH = avc?.heightAlignment ?: 1,
        ) { w, h, f -> accepts(avc, w, h, f) }
        val h265 = h265Wanted && hevcUsable(mode)
        Log.i(TAG, "advertised mode: ${width}x$height@$fps (fps ${if (fpsExplicit) "chosen" else "default"}) -> " +
            "${mode.width}x${mode.height}@${mode.fps} h265=$h265 (wanted=$h265Wanted)")
        return Advertised(mode.width, mode.height, mode.fps, h265)
    }

    /** True when the default HEVC decoder is a hardware one. */
    fun hevcHardware(): Boolean = decoders(MIME_HEVC, MediaCodecList.REGULAR_CODECS).firstOrNull()?.let(::isHardware) == true

    /** True when the default HEVC decoder is hardware and accepts [mode]. */
    private fun hevcUsable(mode: DecoderSizing.Mode): Boolean {
        val info = decoders(MIME_HEVC, MediaCodecList.REGULAR_CODECS).firstOrNull() ?: return false
        val hardware = isHardware(info)
        val caps = runCatching { info.getCapabilitiesForType(MIME_HEVC).videoCapabilities }.getOrNull()
        val ok = DecoderSizing.advertiseH265(true, hardware, accepts(caps, mode.width, mode.height, mode.fps))
        if (!ok) Log.i(TAG, "H.265 not advertised: decoder ${info.name} hardware=$hardware, " +
            "accepts ${mode.width}x${mode.height}@${mode.fps}=${accepts(caps, mode.width, mode.height, mode.fps)}")
        return ok
    }

    private fun accepts(caps: MediaCodecInfo.VideoCapabilities?, w: Int, h: Int, fps: Int): Boolean =
        caps == null || runCatching { caps.areSizeAndRateSupported(w, h, fps.toDouble()) }.getOrDefault(true)

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isHardwareAccelerated
        else !DecoderSizing.isSoftwareName(info.name)

    /** Name of the decoder createDecoderByType would pick (first regular decoder for [mime]). */
    fun defaultDecoderName(mime: String): String? = decoders(mime, MediaCodecList.REGULAR_CODECS).firstOrNull()?.name

    /** Other decoders to try when the default cannot start (see [DecoderSizing.fallbackOrder]). */
    fun fallbackDecoders(mime: String, failedName: String?): List<String> =
        DecoderSizing.fallbackOrder(
            decoders(mime, MediaCodecList.ALL_CODECS).map {
                DecoderSizing.Candidate(it.name, softwareOnly(it))
            },
            failedName,
        )

    private fun defaultVideoCaps(mime: String): MediaCodecInfo.VideoCapabilities? = try {
        decoders(mime, MediaCodecList.REGULAR_CODECS).firstOrNull()
            ?.getCapabilitiesForType(mime)?.videoCapabilities
    } catch (t: Throwable) {
        Log.w(TAG, "decoder capabilities unavailable for $mime", t)
        null
    }

    private fun decoders(mime: String, kind: Int): List<MediaCodecInfo> = try {
        MediaCodecList(kind).codecInfos.filter { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
    } catch (t: Throwable) {
        Log.w(TAG, "MediaCodecList query failed for $mime", t)
        emptyList()
    }

    private fun softwareOnly(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isSoftwareOnly
        else DecoderSizing.isSoftwareName(info.name)
}
