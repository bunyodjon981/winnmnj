package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class PeVersionInfo(
    val productName: String? = null,
    val fileDescription: String? = null,
    val companyName: String? = null,
    val fileVersion: String? = null,
    val originalFilename: String? = null
)

data class PeDialogInfo(
    val title: String,
    val controlTexts: List<String>
)

data class PeResourceBundle(
    val iconBitmap: Bitmap? = null,
    val versionInfo: PeVersionInfo = PeVersionInfo(),
    val menuItems: List<String> = emptyList(),
    val dialogs: List<PeDialogInfo> = emptyList(),
    val manifestDescription: String? = null
)

object PeResourceParser {

    private const val RT_ICON = 3
    private const val RT_MENU = 4
    private const val RT_DIALOG = 5
    private const val RT_VERSION = 16
    private const val RT_MANIFEST = 24

    fun parseResources(bytes: ByteArray): PeResourceBundle {
        if (bytes.size < 64) return PeResourceBundle()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if ((buf.getShort(0).toInt() and 0xFFFF) != 0x5A4D) return PeResourceBundle()

        val peOffset = buf.getInt(0x3C)
        if (peOffset < 0 || peOffset + 24 > bytes.size || buf.getInt(peOffset) != 0x00004550) {
            return PeResourceBundle()
        }

        val coff = peOffset + 4
        val machine = buf.getShort(coff).toInt() and 0xFFFF
        val numSections = buf.getShort(coff + 2).toInt() and 0xFFFF
        val sizeOfOpt = buf.getShort(coff + 16).toInt() and 0xFFFF
        val opt = coff + 20
        if (opt + 2 > bytes.size) return PeResourceBundle()

        val magic = buf.getShort(opt).toInt() and 0xFFFF
        val is64 = (magic == 0x020B || machine == 0x8664)
        // DataDirectory[2] = Resource Table
        val resDirEntryOffset = opt + (if (is64) 128 else 112)
        if (resDirEntryOffset + 8 > bytes.size) return PeResourceBundle()

        val rsrcRva = buf.getInt(resDirEntryOffset).toLong() and 0xFFFFFFFFL
        if (rsrcRva == 0L) return PeResourceBundle()

        data class SecMap(val va: Long, val vsize: Long, val rawPtr: Long, val rawSize: Long)
        val sections = mutableListOf<SecMap>()
        val secTable = opt + sizeOfOpt
        for (i in 0 until numSections.coerceAtMost(64)) {
            val off = secTable + i * 40
            if (off + 40 > bytes.size) break
            val va = buf.getInt(off + 12).toLong() and 0xFFFFFFFFL
            val vsize = buf.getInt(off + 8).toLong() and 0xFFFFFFFFL
            val rsize = buf.getInt(off + 16).toLong() and 0xFFFFFFFFL
            val rptr = buf.getInt(off + 20).toLong() and 0xFFFFFFFFL
            sections.add(SecMap(va, maxOf(vsize, rsize), rptr, rsize))
        }

        fun rvaToFileOffset(rva: Long): Int? {
            for (s in sections) {
                if (rva >= s.va && rva < s.va + s.vsize) {
                    val fileOff = s.rawPtr + (rva - s.va)
                    if (fileOff >= 0 && fileOff < bytes.size) return fileOff.toInt()
                }
            }
            return null
        }

        val rsrcRootFileOffset = rvaToFileOffset(rsrcRva) ?: return PeResourceBundle()

        var bestIcon: Bitmap? = null
        var bestIconArea = 0
        var versionInfo = PeVersionInfo()
        val menuItems = mutableListOf<String>()
        val dialogs = mutableListOf<PeDialogInfo>()
        var manifestDesc: String? = null

        fun readDirEntries(dirFileOffset: Int): List<Pair<Int, Int>> {
            if (dirFileOffset < 0 || dirFileOffset + 16 > bytes.size) return emptyList()
            val numNamed = buf.getShort(dirFileOffset + 12).toInt() and 0xFFFF
            val numIds = buf.getShort(dirFileOffset + 14).toInt() and 0xFFFF
            val total = (numNamed + numIds).coerceAtMost(128)
            val entries = mutableListOf<Pair<Int, Int>>()
            for (i in 0 until total) {
                val entryOff = dirFileOffset + 16 + i * 8
                if (entryOff + 8 > bytes.size) break
                val nameOrId = buf.getInt(entryOff)
                val offsetToData = buf.getInt(entryOff + 4)
                entries.add(nameOrId to offsetToData)
            }
            return entries
        }

        fun collectDataBlobs(nodeOffsetFromRoot: Int, depth: Int = 0): List<ByteArray> {
            if (depth > 4) return emptyList()
            val fileOff = rsrcRootFileOffset + (nodeOffsetFromRoot and 0x7FFFFFFF)
            if ((nodeOffsetFromRoot and Int.MIN_VALUE) == 0) {
                // Leaf: IMAGE_RESOURCE_DATA_ENTRY
                if (fileOff < 0 || fileOff + 16 > bytes.size) return emptyList()
                val dataRva = buf.getInt(fileOff).toLong() and 0xFFFFFFFFL
                val size = buf.getInt(fileOff + 4).coerceIn(0, 2 * 1024 * 1024)
                val dataOff = rvaToFileOffset(dataRva) ?: return emptyList()
                if (dataOff + size > bytes.size || size == 0) return emptyList()
                return listOf(bytes.copyOfRange(dataOff, dataOff + size))
            }
            val result = mutableListOf<ByteArray>()
            for ((_, childOff) in readDirEntries(fileOff)) {
                result.addAll(collectDataBlobs(childOff, depth + 1))
                if (result.size >= 24) break
            }
            return result
        }

        for ((typeId, typeOffset) in readDirEntries(rsrcRootFileOffset)) {
            if ((typeId and Int.MIN_VALUE) != 0) continue // only standard numeric resource types
            val blobs = collectDataBlobs(typeOffset)
            when (typeId) {
                RT_ICON -> {
                    for (blob in blobs) {
                        val bmp = decodeIconBlob(blob)
                        if (bmp != null) {
                            val area = bmp.width * bmp.height
                            if (area >= bestIconArea) {
                                bestIconArea = area
                                bestIcon = bmp
                            }
                        }
                    }
                }
                RT_VERSION -> {
                    blobs.firstOrNull()?.let { versionInfo = parseVersionInfo(it) }
                }
                RT_MENU -> {
                    blobs.forEach { menuItems.addAll(extractUtf16Strings(it)) }
                }
                RT_DIALOG -> {
                    blobs.forEach { blob ->
                        val strs = extractUtf16Strings(blob)
                        if (strs.isNotEmpty()) {
                            dialogs.add(
                                PeDialogInfo(
                                    title = strs.first(),
                                    controlTexts = strs.drop(1).distinct().take(16)
                                )
                            )
                        }
                    }
                }
                RT_MANIFEST -> {
                    blobs.firstOrNull()?.let { blob ->
                        val xml = blob.toString(Charsets.UTF_8)
                        val match = Regex("<description>([^<]+)</description>").find(xml)
                        manifestDesc = match?.groupValues?.getOrNull(1)?.trim()
                    }
                }
            }
        }

        return PeResourceBundle(
            iconBitmap = bestIcon,
            versionInfo = versionInfo,
            menuItems = menuItems.distinct().take(12),
            dialogs = dialogs.take(6),
            manifestDescription = manifestDesc
        )
    }

    private fun decodeIconBlob(blob: ByteArray): Bitmap? {
        if (blob.size < 16) return null
        // Check PNG magic: 89 50 4E 47
        if (blob[0] == 0x89.toByte() && blob[1] == 0x50.toByte() &&
            blob[2] == 0x4E.toByte() && blob[3] == 0x47.toByte()
        ) {
            return try {
                BitmapFactory.decodeByteArray(blob, 0, blob.size)
            } catch (_: Exception) {
                null
            }
        }

        // Check DIB BITMAPINFOHEADER (biSize == 40)
        val b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
        val biSize = b.getInt(0)
        if (biSize == 40 && blob.size > 40) {
            val width = b.getInt(4)
            val totalHeight = b.getInt(8)
            val height = kotlin.math.abs(totalHeight) / 2 // ICO DIB height includes XOR + AND mask
            val bitCount = b.getShort(14).toInt() and 0xFFFF
            if (width in 16..256 && height in 16..256 && bitCount == 32) {
                val pixelCount = width * height
                val pixelDataOffset = 40
                if (pixelDataOffset + pixelCount * 4 <= blob.size) {
                    val pixels = IntArray(pixelCount)
                    for (y in 0 until height) {
                        val srcRow = height - 1 - y
                        for (x in 0 until width) {
                            val idx = pixelDataOffset + (srcRow * width + x) * 4
                            val blue = blob[idx].toInt() and 0xFF
                            val green = blob[idx + 1].toInt() and 0xFF
                            val red = blob[idx + 2].toInt() and 0xFF
                            val alpha = blob[idx + 3].toInt() and 0xFF
                            pixels[y * width + x] = (alpha shl 24) or (red shl 16) or (green shl 8) or blue
                        }
                    }
                    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
                }
            }
        }
        return null
    }

    private fun parseVersionInfo(blob: ByteArray): PeVersionInfo {
        val strings = extractUtf16Strings(blob)
        fun findAfter(key: String): String? {
            val idx = strings.indexOfFirst { it.equals(key, ignoreCase = true) }
            if (idx >= 0 && idx + 1 < strings.size) {
                val candidate = strings[idx + 1]
                if (candidate !in listOf("ProductName", "FileDescription", "CompanyName", "FileVersion", "OriginalFilename", "InternalName", "LegalCopyright")) {
                    return candidate
                }
            }
            return null
        }
        return PeVersionInfo(
            productName = findAfter("ProductName"),
            fileDescription = findAfter("FileDescription"),
            companyName = findAfter("CompanyName"),
            fileVersion = findAfter("FileVersion"),
            originalFilename = findAfter("OriginalFilename")
        )
    }

    private fun extractUtf16Strings(blob: ByteArray): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var i = 0
        while (i + 1 < blob.size) {
            val ch = ((blob[i + 1].toInt() and 0xFF) shl 8) or (blob[i].toInt() and 0xFF)
            if (ch in 32..126 || ch in 0x0400..0x04FF) {
                sb.append(ch.toChar())
            } else {
                if (sb.length >= 2) {
                    result.add(sb.toString().trim())
                }
                sb.clear()
            }
            i += 2
        }
        if (sb.length >= 2) {
            result.add(sb.toString().trim())
        }
        return result.filter { it.isNotBlank() && it != "VS_VERSION_INFO" }
    }
}
