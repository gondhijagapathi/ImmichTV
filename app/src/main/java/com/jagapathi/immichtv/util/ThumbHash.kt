package com.jagapathi.immichtv.util

import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A decoded placeholder: [width] x [height] pixels, row by row, as ARGB ints. */
class ThumbHashImage(val width: Int, val height: Int, val argb: IntArray, val hasAlpha: Boolean = true)

/**
 * Decodes [ThumbHash](https://evanw.github.io/thumbhash/) placeholders, the blurry previews Immich
 * sends with every asset so a grid can show something before the thumbnails arrive. Ported from
 * the reference Java implementation by Evan Wallace (MIT licensed).
 */
object ThumbHash {

    private class Scratch {
        val lAc = FloatArray(28)
        val pAc = FloatArray(6)
        val qAc = FloatArray(6)
        val aAc = FloatArray(15)
    }

    private val scratch = ThreadLocal.withInitial(::Scratch)

    // w and h are in 1..32 and nx/ny are in 3..7, so at most ~16 distinct cosine tables ever exist.
    // AtomicReferenceArray ensures newly filled FloatArrays are safely published across ARM threads.
    private val cosTables = AtomicReferenceArray<FloatArray>(33 * 8)
    private val cos2Tables = AtomicReferenceArray<FloatArray>(33 * 8)

    private fun cosTable(size: Int, count: Int): FloatArray {
        val key = size * 8 + count
        cosTables.get(key)?.let { return it }
        return FloatArray(size * count) { i ->
            cos(PI / size * (i / count + 0.5f) * (i % count)).toFloat()
        }.also { cosTables.compareAndSet(key, null, it) }
    }

    private fun cos2Table(size: Int, count: Int): FloatArray {
        val key = size * 8 + count
        cos2Tables.get(key)?.let { return it }
        val base = cosTable(size, count)
        return FloatArray(base.size) { i -> base[i] * 2f }.also { cos2Tables.compareAndSet(key, null, it) }
    }

    /** Decodes a hash into an image at most 32px on its longer side. */
    fun decode(hash: ByteArray): ThumbHashImage {
        require(hash.size >= 5) { "ThumbHash is too short" }
        val header24 = (hash[0].toInt() and 255) or
            ((hash[1].toInt() and 255) shl 8) or
            ((hash[2].toInt() and 255) shl 16)
        val header16 = (hash[3].toInt() and 255) or ((hash[4].toInt() and 255) shl 8)
        val lDc = (header24 and 63) / 63f
        val pDc = ((header24 shr 6) and 63) / 31.5f - 1f
        val qDc = ((header24 shr 12) and 63) / 31.5f - 1f
        val lScale = ((header24 shr 18) and 31) / 31f
        val hasAlpha = (header24 shr 23) != 0
        require(!hasAlpha || hash.size >= 6) { "ThumbHash is too short" }
        val pScale = ((header16 shr 3) and 63) / 63f
        val qScale = ((header16 shr 9) and 63) / 63f
        val isLandscape = (header16 shr 15) != 0
        require((header16 and 7) > 0) { "ThumbHash has invalid dimensions" }
        val lx = max(3, if (isLandscape) (if (hasAlpha) 5 else 7) else header16 and 7)
        val ly = max(3, if (isLandscape) header16 and 7 else if (hasAlpha) 5 else 7)
        val aDc = if (hasAlpha) (hash[5].toInt() and 15) / 15f else 1f
        val aScale = if (hasAlpha) ((hash[5].toInt() shr 4) and 15) / 15f else 0f

        // Read the varying factors, boosting saturation by 1.25x to make up for quantization.
        val acStart = if (hasAlpha) 6 else 5
        var acIndex = 0
        val buffers = scratch.get()!!
        val lAc = buffers.lAc
        val pAc = buffers.pAc
        val qAc = buffers.qAc
        val aAc = if (hasAlpha) buffers.aAc else null
        acIndex = decodeChannel(lAc, channelCount(lx, ly), hash, acStart, acIndex, lScale)
        acIndex = decodeChannel(pAc, 5, hash, acStart, acIndex, pScale * 1.25f)
        acIndex = decodeChannel(qAc, 5, hash, acStart, acIndex, qScale * 1.25f)
        if (aAc != null) decodeChannel(aAc, 14, hash, acStart, acIndex, aScale)

        val ratio = approximateAspectRatio(hash)
        val w = (if (ratio > 1f) 32f else 32f * ratio).roundToInt()
        val h = (if (ratio > 1f) 32f / ratio else 32f).roundToInt()
        val argb = IntArray(w * h)
        val nx = max(lx, if (hasAlpha) 5 else 3)
        val ny = max(ly, if (hasAlpha) 5 else 3)
        val cosX = cosTable(w, nx)
        val cosY2 = cos2Table(h, ny)
        val p0 = pAc[0]; val p1 = pAc[1]; val p2 = pAc[2]; val p3 = pAc[3]; val p4 = pAc[4]
        val q0 = qAc[0]; val q1 = qAc[1]; val q2 = qAc[2]; val q3 = qAc[3]; val q4 = qAc[4]

        var pixelIndex = 0
        for (y in 0 until h) {
            val fy = y * ny
            val fy2_0 = cosY2[fy]
            val fy2_1 = cosY2[fy + 1]
            val fy2_2 = cosY2[fy + 2]
            for (x in 0 until w) {
                val fx = x * nx
                var l = lDc
                var j = 0
                for (cy in 0 until ly) {
                    val fy2 = cosY2[fy + cy]
                    var cx = if (cy > 0) 0 else 1
                    val cxEnd = (lx * (ly - cy) + ly - 1) / ly
                    while (cx < cxEnd) {
                        l += lAc[j++] * cosX[fx + cx] * fy2
                        cx++
                    }
                }

                // Unrolled 3x3 chroma (5 AC terms: (1,0), (2,0), (0,1), (1,1), (0,2)) in exact reference order.
                val f0 = cosX[fx + 1] * fy2_0
                val f1 = cosX[fx + 2] * fy2_0
                val f2 = cosX[fx] * fy2_1
                val f3 = cosX[fx + 1] * fy2_1
                val f4 = cosX[fx] * fy2_2
                val p = pDc + p0 * f0 + p1 * f1 + p2 * f2 + p3 * f3 + p4 * f4
                val q = qDc + q0 * f0 + q1 * f1 + q2 * f2 + q3 * f3 + q4 * f4

                var a = aDc
                if (aAc != null) {
                    j = 0
                    for (cy in 0 until 5) {
                        val fy2 = cosY2[fy + cy]
                        for (cx in (if (cy > 0) 0 else 1) until 5 - cy) {
                            a += aAc[j++] * cosX[fx + cx] * fy2
                        }
                    }
                }

                val b = l - 2f / 3f * p
                val r = (3f * l - b + q) / 2f
                val g = r - q
                argb[pixelIndex++] = (a.toColorByte() shl 24) or
                    (r.toColorByte() shl 16) or
                    (g.toColorByte() shl 8) or
                    b.toColorByte()
            }
        }
        return ThumbHashImage(w, h, argb, hasAlpha)
    }

    /** The approximate width / height of the original image. */
    fun approximateAspectRatio(hash: ByteArray): Float {
        val header = hash[3].toInt()
        val hasAlpha = (hash[2].toInt() and 0x80) != 0
        val isLandscape = (hash[4].toInt() and 0x80) != 0
        val lx = if (isLandscape) (if (hasAlpha) 5 else 7) else header and 7
        val ly = if (isLandscape) header and 7 else if (hasAlpha) 5 else 7
        return lx.toFloat() / ly.toFloat()
    }

    private fun Float.toColorByte(): Int = max(0, (255f * min(1f, this)).roundToInt())

    private fun channelCount(nx: Int, ny: Int): Int {
        var n = 0
        for (cy in 0 until ny) {
            val start = if (cy > 0) 0 else 1
            val end = (nx * (ny - cy) + ny - 1) / ny
            if (end > start) n += end - start
        }
        return n
    }

    private fun decodeChannel(
        out: FloatArray,
        count: Int,
        hash: ByteArray,
        start: Int,
        startIndex: Int,
        scale: Float
    ): Int {
        var index = startIndex
        for (i in 0 until count) {
            val data = hash[start + (index shr 1)].toInt() shr ((index and 1) shl 2)
            out[i] = ((data and 15) / 7.5f - 1f) * scale
            index++
        }
        return index
    }
}
