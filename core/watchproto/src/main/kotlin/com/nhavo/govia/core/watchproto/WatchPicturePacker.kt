package com.nhavo.govia.core.watchproto

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Packs a big map picture for the watch ("2D HD" mode) into text messages. Port of govia-ios
 * `WatchPicturePacker.swift` (6293e0e). The watch's decoder is `common/pic_decode.js`; change both together.
 *
 * The watch writes a single RGB565 `.bin` file (`v: 2`) from this compact stream:
 * - high 4 bits: 0..12 = that many pixels of a palette colour, 13 / 14 / 15 = pixels copied from the row above,
 *   straight up / one to the left / one to the right.
 * - low 4 bits: number of pixels - 1. 15 means 16 plus the following bytes; a byte of 255 says one more byte follows.
 * Those bytes are then Huffman coded. The first message starts with the code length of each of the 256 byte values
 * (4 bits each); every message goes on with its number of coded bytes (2 bytes) and their codes.
 */
@OptIn(ExperimentalEncodingApi::class)
object WatchPicturePacker {
    /** With base64 and the JSON around it a message stays under Wear Engine's limit (1028 bytes are refused). */
    const val BYTES_PER_MESSAGE = 700

    /** The watch looks codes up in a table of 2^maxBits entries. */
    private const val MAX_BITS = 10

    /** [pixels]: palette numbers (0..12), row by row. [width] and [height] are even. */
    fun pack(pixels: ByteArray, width: Int): List<ByteArray> = coded(runs(pixels, width))

    private fun coded(runs: List<ByteArray>): List<ByteArray> {
        val count = IntArray(256)
        for (run in runs) for (b in run) count[b.toInt() and 255]++
        val lengths = codeLengths(count)
        // Codes in order of length, then of value, each the next free one: the watch fills its table the same way.
        val codes = IntArray(256)
        var next = 0
        for (l in 1..MAX_BITS) {
            for (v in 0 until 256) if (lengths[v] == l) {
                codes[v] = next shr (MAX_BITS - l)
                next += 1 shl (MAX_BITS - l)
            }
        }
        val messages = mutableListOf<ByteArray>()
        var bytes = java.io.ByteArrayOutputStream()
        for (i in 0 until 256 step 2) bytes.write(lengths[i] shl 4 or lengths[i + 1])
        var bits = 0
        var held = 0
        var number = 0
        var countAt = 0
        fun open() { countAt = bytes.size(); bytes.write(0); bytes.write(0) }
        fun close() {
            if (held > 0) bytes.write((bits shl (8 - held)) and 255)
            val out = bytes.toByteArray()
            out[countAt] = (number shr 8).toByte()
            out[countAt + 1] = (number and 255).toByte()
            messages += out
            bytes = java.io.ByteArrayOutputStream()
            bits = 0; held = 0; number = 0
        }
        open()
        for (run in runs) {
            // A run is never split over two messages.
            var size = 0
            for (b in run) size += lengths[b.toInt() and 255]
            if (bytes.size() * 8 + held + size > BYTES_PER_MESSAGE * 8) {
                close()
                open()
            }
            for (b in run) {
                val v = b.toInt() and 255
                bits = bits shl lengths[v] or codes[v]
                held += lengths[v]
                number += 1
                while (held >= 8) {
                    held -= 8
                    bytes.write((bits shr held) and 255)
                }
                bits = bits and ((1 shl held) - 1)
            }
        }
        close()
        return messages
    }

    /** Huffman code lengths of at most [MAX_BITS]; 0 for values that do not occur. */
    private fun codeLengths(count: IntArray): IntArray {
        var weight = count.copyOf()
        while (true) {
            val lengths = IntArray(256)
            class Node(val w: Int, val values: List<Int>)
            var nodes = weight.indices.filter { weight[it] > 0 }.map { Node(weight[it], listOf(it)) }.toMutableList()
            if (nodes.size == 1) lengths[nodes[0].values[0]] = 1
            while (nodes.size > 1) {
                nodes = nodes.sortedByDescending { it.w }.toMutableList()
                val a = nodes.removeAt(nodes.size - 1)
                val b = nodes.removeAt(nodes.size - 1)
                for (v in a.values + b.values) lengths[v] += 1
                nodes.add(Node(a.w + b.w, a.values + b.values))
            }
            if ((lengths.maxOrNull() ?: 0) <= MAX_BITS) return lengths
            // Flatter weights give shorter codes for the rare values.
            weight = IntArray(256) { if (weight[it] > 0) weight[it] / 2 + 1 else 0 }
        }
    }

    /** The shortest list of runs for the image, found from the last pixel backwards. */
    private fun runs(px: ByteArray, w: Int): List<ByteArray> {
        val n = px.size
        // Pixels from here on that equal the pixel before (0), above (1), above left (2) and above right (3).
        val back = intArrayOf(1, w, w + 1, w - 1)
        val strideN = n + 1
        val same = IntArray(4 * strideN)
        val cost = IntArray(strideN)
        val op = ByteArray(n)
        val length = IntArray(n)
        for (i in n - 1 downTo 0) {
            // Above left of the first column would be two rows up, which the watch no longer holds.
            for (k in 0 until 4) {
                if (i >= back[k] && px[i] == px[i - back[k]] && !(k == 2 && i % w == 0)) {
                    same[k * strideN + i] = same[k * strideN + i + 1] + 1
                }
            }
            var bestCost = Int.MAX_VALUE
            var bestOp = 0
            var bestLen = 1
            for (k in 0 until 4) {
                val most = if (k == 0) 1 + same[i + 1] else same[k * strideN + i]
                // The longest run, or slightly less when that lets the next one start better.
                var l = most
                val stop = maxOf(0, most - 4)
                while (l > stop) {
                    val c = (if (l < 16) 1 else 2 + (l - 16) / 255) + cost[i + l]
                    if (c < bestCost) {
                        bestCost = c
                        bestOp = if (k == 0) px[i].toInt() and 255 else 12 + k
                        bestLen = l
                    }
                    l--
                }
            }
            cost[i] = bestCost
            op[i] = bestOp.toByte()
            length[i] = bestLen
        }
        val out = mutableListOf<ByteArray>()
        var i = 0
        while (i < n) {
            val l = length[i]
            val o = op[i].toInt() and 255
            if (l < 16) {
                out += byteArrayOf((o shl 4 or (l - 1)).toByte())
            } else {
                var rest = l - 16
                val run = mutableListOf((o shl 4 or 15).toByte())
                while (rest >= 255) { run += 255.toByte(); rest -= 255 }
                run += rest.toByte()
                out += run.toByteArray()
            }
            i += l
        }
        return out
    }

    /**
     * The messages for one picture: its place and colours, the numbered pieces of the stream, and the place again,
     * because without it the pieces are useless. They may arrive in any order.
     * @param fresh pictures sent earlier are no longer wanted.
     */
    fun messages(id: Int, stream: List<ByteArray>, palette: List<Int>, place: String, fresh: Boolean): List<String> {
        val colors = palette.joinToString("") { it.toString(16).padStart(6, '0') }
        val head = "{\"t\":\"pic\",\"id\":$id,\"n\":${stream.size},\"v\":2,${if (fresh) "\"f\":1," else ""}\"p\":\"$colors\",$place}"
        return listOf(head) +
            stream.mapIndexed { i, d -> "{\"t\":\"pc\",\"id\":$id,\"i\":$i,\"d\":\"${Base64.encode(d)}\"}" } +
            listOf(head)
    }
}
