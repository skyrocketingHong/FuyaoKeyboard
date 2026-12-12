/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipException

/**
 * The entry list of a zip file, read from its central directory.
 *
 * [java.util.zip.ZipEntry] does not expose the Unix mode stored there, so the package checks rely on this class
 * for the modes and for the list of entries. Entry names are decoded as UTF-8, like [java.util.zip.ZipFile] does.
 */
class ZipCentralDirectory(val entries: List<Entry>) {

    class Entry(
        /** Name exactly as stored in the archive. */
        val name: String,
        val flags: Int,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val size: Long,
        val localHeaderOffset: Long,
        private val hostSystem: Int,
        val externalAttributes: Long
    ) {
        val isDirectory: Boolean get() = name.endsWith("/")
        val isEncrypted: Boolean get() = (flags and 0x1) != 0

        /** Unix mode from the external attributes; 0 for entries not created on Unix, which carry none. */
        val unixMode: Int get() = if (hostSystem == HOST_UNIX) (externalAttributes ushr 16).toInt() else 0

        val isSymlink: Boolean get() = hostSystem == HOST_UNIX && (unixMode and 0xF000) == S_IFLNK

        /**
         * [name] after [canonicalRelativePath]: a clean relative path, empty for the archive root, null when
         * unsafe.
         */
        val path: String? = canonicalRelativePath(name)
    }

    /** Entry name to Unix mode for every entry. */
    fun unixModes(): Map<String, Int> = entries.associate { it.name to it.unixMode }

    companion object {
        private const val HOST_UNIX = 3
        private const val S_IFLNK = 0xA000
        private const val END_OF_CENTRAL_DIRECTORY_SIGNATURE = 0x06054b50L
        private const val CENTRAL_DIRECTORY_HEADER_SIGNATURE = 0x02014b50L
        private const val END_OF_CENTRAL_DIRECTORY_SIZE = 22
        private const val CENTRAL_DIRECTORY_HEADER_SIZE = 46
        private const val MAX_COMMENT_LENGTH = 0xffff
        private const val MAX_CENTRAL_DIRECTORY_BYTES = 64L shl 20

        /**
         * Reads the central directory of [file].
         * @throws ZipException when the file is not a single-disk, non-ZIP64 archive
         */
        fun read(file: File): ZipCentralDirectory = RandomAccessFile(file, "r").use { raf ->
            val fileLength = raf.length()
            if (fileLength < END_OF_CENTRAL_DIRECTORY_SIZE) throw ZipException("Not a zip file: $file")
            val tailLength = minOf(fileLength, (MAX_COMMENT_LENGTH + END_OF_CENTRAL_DIRECTORY_SIZE).toLong()).toInt()
            val tail = ByteArray(tailLength)
            raf.seek(fileLength - tailLength)
            raf.readFully(tail)
            val endRecord = findEndOfCentralDirectory(tail)
                ?: throw ZipException("End of central directory record not found in $file")
            val entryCount = u16(tail, endRecord + 10)
            val directorySize = u32(tail, endRecord + 12)
            val directoryOffset = u32(tail, endRecord + 16)
            val multiDisk = u16(tail, endRecord + 4) != 0 || u16(tail, endRecord + 6) != 0 ||
                u16(tail, endRecord + 8) != entryCount
            if (multiDisk) {
                throw ZipException("Multi-disk zip archives are not supported: $file")
            }
            if (entryCount == 0xffff || directorySize == 0xffffffffL || directoryOffset == 0xffffffffL) {
                throw ZipException("ZIP64 archives are not supported: $file")
            }
            if (directoryOffset + directorySize > fileLength - tailLength + endRecord) {
                throw ZipException("Central directory lies outside the file: $file")
            }
            if (directorySize > MAX_CENTRAL_DIRECTORY_BYTES) {
                throw ZipException("Central directory too large in $file: $directorySize bytes")
            }
            val directory = ByteArray(directorySize.toInt())
            raf.seek(directoryOffset)
            raf.readFully(directory)

            val entries = ArrayList<Entry>(entryCount)
            var offset = 0
            repeat(entryCount) {
                if (offset + CENTRAL_DIRECTORY_HEADER_SIZE > directory.size ||
                    u32(directory, offset) != CENTRAL_DIRECTORY_HEADER_SIGNATURE
                ) {
                    throw ZipException("Invalid central directory header at offset $offset in $file")
                }
                val nameLength = u16(directory, offset + 28)
                val entryEnd = offset + CENTRAL_DIRECTORY_HEADER_SIZE + nameLength +
                    u16(directory, offset + 30) + u16(directory, offset + 32)
                if (entryEnd > directory.size) {
                    throw ZipException("Truncated central directory header at offset $offset in $file")
                }
                entries += Entry(
                    name = decodeName(directory, offset + CENTRAL_DIRECTORY_HEADER_SIZE, nameLength, file),
                    flags = u16(directory, offset + 8),
                    method = u16(directory, offset + 10),
                    crc = u32(directory, offset + 16),
                    compressedSize = u32(directory, offset + 20),
                    size = u32(directory, offset + 24),
                    localHeaderOffset = u32(directory, offset + 42),
                    hostSystem = u16(directory, offset + 4) ushr 8,
                    externalAttributes = u32(directory, offset + 38)
                )
                offset = entryEnd
            }
            ZipCentralDirectory(entries)
        }

        /** Position of the end record: the last signature that is followed by a comment of the announced length. */
        private fun findEndOfCentralDirectory(tail: ByteArray): Int? {
            var lastSeen: Int? = null
            val firstPossible = maxOf(0, tail.size - END_OF_CENTRAL_DIRECTORY_SIZE - MAX_COMMENT_LENGTH)
            for (position in tail.size - END_OF_CENTRAL_DIRECTORY_SIZE downTo firstPossible) {
                if (u32(tail, position) != END_OF_CENTRAL_DIRECTORY_SIGNATURE) continue
                if (position + END_OF_CENTRAL_DIRECTORY_SIZE + u16(tail, position + 20) == tail.size) return position
                if (lastSeen == null) lastSeen = position
            }
            return lastSeen
        }

        private fun decodeName(bytes: ByteArray, offset: Int, length: Int, file: File): String =
            try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, length))
                    .toString()
            } catch (e: CharacterCodingException) {
                throw ZipException("Entry name in $file is not valid UTF-8").apply { initCause(e) }
            }

        /** Little-endian unsigned 16-bit value. */
        private fun u16(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

        /** Little-endian unsigned 32-bit value. */
        private fun u32(bytes: ByteArray, offset: Int): Long =
            (u16(bytes, offset).toLong() or (u16(bytes, offset + 2).toLong() shl 16)) and 0xffffffffL
    }
}
