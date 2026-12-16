package com.nhavo.govia.core.routing.packs

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

/** A file that is not what it should be (a broken download or pack). */
class BadPackFile(reason: String) : IOException(reason)

/** The little of the tar format that the packs use: plain files with short names (port of iOS `TarFile`). */
object TarFile {
    data class Entry(val name: String, val offset: Long, val size: Int)

    fun entries(file: RandomAccessFile): List<Entry> {
        val end = file.length()
        val out = ArrayList<Entry>()
        var at = 0L
        val header = ByteArray(512)
        while (at + 512 <= end) {
            file.seek(at)
            file.readFully(header)
            if (header[0].toInt() == 0) break // the empty blocks at the end
            var sum = 0L
            for (i in 0 until 512) sum += if (i in 148 until 156) 32 else header[i].toInt() and 0xff
            val size = octal(header, 124, 136) ?: throw BadPackFile("size")
            if (octal(header, 148, 156) != sum || at + 512 + size > end) throw BadPackFile("header")
            val type = header[156].toInt()
            if (type == '0'.code || type == 0) out.add(Entry(cString(header, 0, 100), at + 512, size.toInt()))
            at += 512 + (size + 511) / 512 * 512
        }
        return out
    }

    fun read(entry: Entry, file: RandomAccessFile): ByteArray {
        file.seek(entry.offset)
        return ByteArray(entry.size).also { file.readFully(it) }
    }

    /** No empty blocks are written at the end: Valhalla does not need them, and the next tile can follow directly. */
    fun append(name: String, data: ByteArray, out: OutputStream) {
        val header = ByteArray(512)
        fun put(text: String, at: Int) = text.toByteArray(Charsets.US_ASCII).copyInto(header, at)
        fun octal(value: Long, digits: Int) = value.toString(8).padStart(digits, '0')
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        if (nameBytes.size >= 100) throw BadPackFile("name")
        nameBytes.copyInto(header, 0)
        put("0000644", 100)
        put("0000000", 108)
        put("0000000", 116)
        put(octal(data.size.toLong(), 11), 124)
        put("00000000000", 136)
        put("        ", 148)
        put("0", 156)
        put("ustar", 257)
        put("00", 263)
        val sum = header.sumOf { it.toInt() and 0xff }
        put(octal(sum.toLong(), 6) + "\u0000 ", 148)
        out.write(header)
        out.write(data)
        out.write(ByteArray((512 - data.size % 512) % 512))
    }

    /** "2/000/581/466.gph" -> level + (tile << 3); null for any other name. */
    fun tileNumber(name: String): Long? {
        if (!name.endsWith(".gph")) return null
        val parts = name.dropLast(4).split("/").filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val level = parts[0].toIntOrNull() ?: return null
        if (level !in 0..2) return null
        val tile = parts.drop(1).joinToString("").toLongOrNull() ?: return null
        return level.toLong() or (tile shl 3)
    }

    fun gunzip(data: ByteArray): ByteArray = try {
        GZIPInputStream(data.inputStream()).use { input ->
            ByteArrayOutputStream(data.size * 3).also { input.copyTo(it) }.toByteArray()
        }
    } catch (e: IOException) {
        throw BadPackFile("gzip")
    }

    private fun cString(b: ByteArray, from: Int, to: Int): String {
        var end = from
        while (end < to && b[end].toInt() != 0) end++
        return String(b, from, end - from, Charsets.UTF_8)
    }

    private fun octal(b: ByteArray, from: Int, to: Int): Long? = cString(b, from, to).trim().toLongOrNull(8)
}
