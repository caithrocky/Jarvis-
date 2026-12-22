package com.example.assistant

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.abs

data class QrMatrix(
    val size: Int,
    val modules: BooleanArray
) {
    fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code Generator (Versions 1..6, Error Correction M, Byte Mode).
 * Produces genuine, camera-scannable QR codes with zero external dependencies.
 */
object QrCodeForge {

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val dataCodewords: Int,
        val ecPerBlock: Int,
        val blocks: Int,
        val alignCenters: IntArray
    )

    private val VERSION_SPECS = listOf(
        VersionSpec(1, 21, 16, 10, 1, intArrayOf()),
        VersionSpec(2, 25, 28, 16, 1, intArrayOf(6, 18)),
        VersionSpec(3, 29, 44, 26, 1, intArrayOf(6, 22)),
        VersionSpec(4, 33, 64, 18, 2, intArrayOf(6, 26)),
        VersionSpec(5, 37, 86, 24, 2, intArrayOf(6, 30)),
        VersionSpec(6, 41, 108, 16, 4, intArrayOf(6, 34))
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    fun generateWifiPayload(ssid: String, password: String, security: String = "WPA"): String {
        val escSsid = ssid.replace("\\", "\\\\").replace(";", "\\;").replace(":", "\\:")
        val escPass = password.replace("\\", "\\\\").replace(";", "\\;").replace(":", "\\:")
        return "WIFI:T:$security;S:$escSsid;P:$escPass;;"
    }

    fun encode(text: String): QrMatrix {
        val rawBytes = text.trim().ifBlank { "https://zyrax.ai" }.toByteArray(Charsets.UTF_8)
        val spec = VERSION_SPECS.firstOrNull { rawBytes.size + 2 <= it.dataCodewords }
            ?: VERSION_SPECS.last()
        val payloadBytes = if (rawBytes.size + 2 > spec.dataCodewords) {
            rawBytes.copyOf(spec.dataCodewords - 2)
        } else {
            rawBytes
        }

        val dataCodewords = encodeByteDataCodewords(payloadBytes, spec.dataCodewords)
        val finalStream = buildErrorCorrectedStream(dataCodewords, spec)

        val size = spec.size
        val baseModules = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)

        drawFunctionPatterns(spec, baseModules, isFunction)
        placeDataBits(finalStream, size, baseModules, isFunction)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = baseModules
        for (mask in 0..7) {
            val trial = baseModules.copyOf()
            applyMask(trial, isFunction, size, mask)
            drawFormatBits(trial, isFunction, size, mask)
            val penalty = evaluateMaskPenalty(trial, size)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestModules = trial
            }
        }
        // Ensure format bits are accurate on winning matrix
        drawFormatBits(bestModules, isFunction, size, bestMask)
        return QrMatrix(size, bestModules)
    }

    fun renderToBitmap(
        matrix: QrMatrix,
        pixelSize: Int = 640,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE
    ): Bitmap {
        val quietModules = matrix.size + 8
        val cell = (pixelSize / quietModules).coerceAtLeast(4)
        val outSize = cell * quietModules
        val bmp = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(backgroundColor)
        val paint = Paint().apply {
            color = foregroundColor
            style = Paint.Style.FILL
            isAntiAlias = false
        }
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix.get(x, y)) {
                    val left = ((x + 4) * cell).toFloat()
                    val top = ((y + 4) * cell).toFloat()
                    canvas.drawRect(left, top, left + cell, top + cell, paint)
                }
            }
        }
        return bmp
    }

    private fun encodeByteDataCodewords(data: ByteArray, capacity: Int): IntArray {
        val bits = ArrayList<Int>(capacity * 8)
        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add((value ushr i) and 1)
        }
        // Byte mode = 0100, 8-bit character count (versions 1..9)
        appendBits(0b0100, 4)
        appendBits(data.size, 8)
        for (b in data) appendBits(b.toInt() and 0xFF, 8)

        val maxBits = capacity * 8
        val terminator = minOf(4, maxBits - bits.size)
        repeat(terminator) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        val out = IntArray(capacity)
        var idx = 0
        while (idx * 8 < bits.size && idx < capacity) {
            var byteVal = 0
            for (b in 0 until 8) {
                byteVal = (byteVal shl 1) or bits[idx * 8 + b]
            }
            out[idx++] = byteVal
        }
        var padIdx = 0
        while (idx < capacity) {
            out[idx++] = if (padIdx % 2 == 0) 0xEC else 0x11
            padIdx++
        }
        return out
    }

    private fun buildErrorCorrectedStream(data: IntArray, spec: VersionSpec): IntArray {
        val blocks = spec.blocks
        val blockLen = data.size / blocks
        val gen = rsGeneratorPoly(spec.ecPerBlock)
        val dataBlocks = Array(blocks) { b ->
            data.copyOfRange(b * blockLen, (b + 1) * blockLen)
        }
        val ecBlocks = Array(blocks) { b ->
            rsRemainder(dataBlocks[b], gen)
        }
        val total = data.size + blocks * spec.ecPerBlock
        val result = IntArray(total)
        var pos = 0
        for (i in 0 until blockLen) {
            for (b in 0 until blocks) result[pos++] = dataBlocks[b][i]
        }
        for (i in 0 until spec.ecPerBlock) {
            for (b in 0 until blocks) result[pos++] = ecBlocks[b][i]
        }
        return result
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsRemainder(data: IntArray, generator: IntArray): IntArray {
        val ecLen = generator.size - 1
        val buf = IntArray(data.size + ecLen)
        System.arraycopy(data, 0, buf, 0, data.size)
        for (i in data.indices) {
            val factor = buf[i]
            if (factor != 0) {
                for (j in 1 until generator.size) {
                    buf[i + j] = buf[i + j] xor gfMul(generator[j], factor)
                }
            }
        }
        return buf.copyOfRange(data.size, buf.size)
    }

    private fun setFunc(
        modules: BooleanArray,
        isFunc: BooleanArray,
        size: Int,
        x: Int,
        y: Int,
        dark: Boolean
    ) {
        if (x in 0 until size && y in 0 until size) {
            modules[y * size + x] = dark
            isFunc[y * size + x] = true
        }
    }

    private fun drawFunctionPatterns(
        spec: VersionSpec,
        modules: BooleanArray,
        isFunc: BooleanArray
    ) {
        val size = spec.size
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = maxOf(abs(dx), abs(dy))
                    val x = cx + dx
                    val y = cy + dy
                    if (x in 0 until size && y in 0 until size) {
                        setFunc(modules, isFunc, size, x, y, dist != 2 && dist != 4)
                    }
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        for (i in 0 until size) {
            if (!isFunc[6 * size + i]) setFunc(modules, isFunc, size, i, 6, i % 2 == 0)
            if (!isFunc[i * size + 6]) setFunc(modules, isFunc, size, 6, i, i % 2 == 0)
        }

        val centers = spec.alignCenters
        for (cy in centers) {
            for (cx in centers) {
                if ((cx == 6 && cy == 6) ||
                    (cx == 6 && cy == size - 7) ||
                    (cx == size - 7 && cy == 6)
                ) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val d = maxOf(abs(dx), abs(dy))
                        setFunc(modules, isFunc, size, cx + dx, cy + dy, d != 1)
                    }
                }
            }
        }

        // Reserve format info & dark module
        for (i in 0..8) {
            if (i != 6) {
                setFunc(modules, isFunc, size, 8, i, false)
                setFunc(modules, isFunc, size, i, 8, false)
            }
        }
        for (i in size - 8 until size) {
            setFunc(modules, isFunc, size, 8, i, false)
            setFunc(modules, isFunc, size, i, 8, false)
        }
        setFunc(modules, isFunc, size, 8, 4 * spec.version + 9, true)
    }

    private fun placeDataBits(
        codewords: IntArray,
        size: Int,
        modules: BooleanArray,
        isFunc: BooleanArray
    ) {
        val totalBits = codewords.size * 8
        var bitIndex = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right--
            for (vert in 0 until size) {
                val upward = ((right + 1) and 2) == 0
                val y = if (upward) size - 1 - vert else vert
                for (j in 0..1) {
                    val x = right - j
                    if (!isFunc[y * size + x]) {
                        val dark = if (bitIndex < totalBits) {
                            ((codewords[bitIndex ushr 3] ushr (7 - (bitIndex and 7))) and 1) != 0
                        } else false
                        modules[y * size + x] = dark
                        bitIndex++
                    }
                }
            }
            right -= 2
        }
    }

    private fun applyMask(modules: BooleanArray, isFunc: BooleanArray, size: Int, mask: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (isFunc[y * size + x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> ((y / 2) + (x / 3)) % 2 == 0
                    5 -> ((x * y) % 2) + ((x * y) % 3) == 0
                    6 -> (((x * y) % 2) + ((x * y) % 3)) % 2 == 0
                    else -> (((x + y) % 2) + ((x * y) % 3)) % 2 == 0
                }
                if (invert) modules[y * size + x] = !modules[y * size + x]
            }
        }
    }

    private fun drawFormatBits(modules: BooleanArray, isFunc: BooleanArray, size: Int, mask: Int) {
        // Error correction M = 00 -> 5-bit data = (00 shl 3) or mask
        val data = mask and 0x7
        var rem = data shl 10
        val poly = 0x537
        for (i in 4 downTo 0) {
            if ((rem ushr (i + 10)) != 0) rem = rem xor (poly shl i)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) setFunc(modules, isFunc, size, 8, i, ((bits ushr i) and 1) != 0)
        setFunc(modules, isFunc, size, 8, 7, ((bits ushr 6) and 1) != 0)
        setFunc(modules, isFunc, size, 8, 8, ((bits ushr 7) and 1) != 0)
        setFunc(modules, isFunc, size, 7, 8, ((bits ushr 8) and 1) != 0)
        for (i in 9..14) setFunc(modules, isFunc, size, 14 - i, 8, ((bits ushr i) and 1) != 0)

        for (i in 0..7) setFunc(modules, isFunc, size, size - 1 - i, 8, ((bits ushr i) and 1) != 0)
        for (i in 8..14) setFunc(modules, isFunc, size, 8, size - 15 + i, ((bits ushr i) and 1) != 0)
    }

    private fun evaluateMaskPenalty(modules: BooleanArray, size: Int): Int {
        var penalty = 0
        // Rule 1: horizontal & vertical runs >= 5
        for (y in 0 until size) {
            var runColor = false
            var runLen = 0
            for (x in 0 until size) {
                val c = modules[y * size + x]
                if (x > 0 && c == runColor) {
                    runLen++
                    if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                } else {
                    runColor = c
                    runLen = 1
                }
            }
        }
        for (x in 0 until size) {
            var runColor = false
            var runLen = 0
            for (y in 0 until size) {
                val c = modules[y * size + x]
                if (y > 0 && c == runColor) {
                    runLen++
                    if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                } else {
                    runColor = c
                    runLen = 1
                }
            }
        }
        // Rule 2: 2x2 uniform blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (c == modules[y * size + x + 1] &&
                    c == modules[(y + 1) * size + x] &&
                    c == modules[(y + 1) * size + x + 1]
                ) penalty += 3
            }
        }
        return penalty
    }
}
