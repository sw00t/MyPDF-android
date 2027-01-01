/*
 * MyReader, a private document viewer for Android.
 * Copyright (C) 2026 MyReader contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.sw00t.myreader.pdf

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.FileDescriptor
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException

/**
 * Turns a content URI into a seekable, read-only file descriptor.
 *
 * Privacy rule: the document is never written to app storage. If the provider
 * hands back a real file we read it in place. If it only offers a stream (a
 * pipe, a cloud provider, an archive) we copy it into an anonymous in-memory
 * file (memfd) that has no path and disappears when closed.
 */
internal object PdfSource {

    /** Upper bound for stream sources that must be buffered in RAM. */
    const val MAX_IN_MEMORY_BYTES: Long = 256L * 1024 * 1024

    private const val COPY_BUFFER_BYTES = 64 * 1024

    @Throws(IOException::class)
    fun open(resolver: ContentResolver, uri: Uri, isCancelled: () -> Boolean = { false }): ParcelFileDescriptor {
        val direct = try {
            resolver.openFileDescriptor(uri, "r")
        } catch (_: FileNotFoundException) {
            // Some providers only implement openInputStream. Fall through.
            null
        }
        if (direct != null) {
            if (isSeekableRegularFile(direct.fileDescriptor)) return direct
            direct.close()
        }
        val input = resolver.openInputStream(uri)
            ?: throw FileNotFoundException("Provider returned no stream")
        return input.use { copyToMemory(it, MAX_IN_MEMORY_BYTES, isCancelled) }
    }

    private fun isSeekableRegularFile(fd: FileDescriptor): Boolean = try {
        OsConstants.S_ISREG(Os.fstat(fd).st_mode)
    } catch (_: ErrnoException) {
        false
    }

    @Throws(IOException::class)
    private fun copyToMemory(input: InputStream, limit: Long, isCancelled: () -> Boolean): ParcelFileDescriptor {
        val memory = inMemory()
        val memFd = memory.fileDescriptor
        var done = false
        try {
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            var total = 0L
            while (true) {
                // Stop early if the reader opened something else meanwhile.
                if (isCancelled()) throw CancellationException("Open cancelled")
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) throw DocumentTooLargeException(limit)
                var written = 0
                while (written < read) {
                    written += Os.write(memFd, buffer, written, read - written)
                }
            }
            buffer.fill(0)
            Os.lseek(memFd, 0, OsConstants.SEEK_SET)
            done = true
            return memory
        } catch (e: ErrnoException) {
            throw IOException("Failed to buffer document", e)
        } finally {
            if (!done) memory.close()
        }
    }

    /** An empty in-memory file. It has no path and disappears when closed. */
    @Throws(IOException::class)
    fun inMemory(): ParcelFileDescriptor {
        val fd = try {
            Os.memfd_create("myreader", OsConstants.MFD_CLOEXEC)
        } catch (e: ErrnoException) {
            throw IOException("memfd_create failed", e)
        }
        try {
            return ParcelFileDescriptor.dup(fd)
        } finally {
            try {
                Os.close(fd)
            } catch (_: ErrnoException) {
                // Nothing useful to do; the dup (if any) keeps the data alive.
            }
        }
    }

    /**
     * True if [target] already holds exactly what [source] does, so it is the
     * original itself or a duplicate of it. A new, empty file does not.
     */
    fun hasSameContent(resolver: ContentResolver, target: Uri, source: ParcelFileDescriptor): Boolean = try {
        resolver.openInputStream(target)?.use { input ->
            val theirs = ByteArray(COPY_BUFFER_BYTES)
            val ours = ByteArray(COPY_BUFFER_BYTES)
            var at = 0L
            var same = true
            while (same) {
                val read = input.readUpTo(theirs)
                if (read == 0) break
                same = readAt(source, ours, read, at) == read && theirs.copyOf(read).contentEquals(ours.copyOf(read))
                at += read
            }
            same && at > 0 && at == Os.fstat(source.fileDescriptor).st_size
        } ?: false
    } catch (_: Exception) {
        // Cannot be read, as with some cloud providers for a file they just made.
        false
    }

    /** Writes all of [copy] to [target], replacing anything already there. */
    @Throws(IOException::class)
    fun write(copy: ParcelFileDescriptor, resolver: ContentResolver, target: Uri) {
        val destination = try {
            resolver.openFileDescriptor(target, "wt")
        } catch (_: Exception) {
            // Some providers do not support truncate mode.
            resolver.openFileDescriptor(target, "w")
        } ?: throw IOException("No descriptor")
        try {
            if (isSeekableRegularFile(destination.fileDescriptor)) Os.ftruncate(destination.fileDescriptor, 0)
        } catch (e: ErrnoException) {
            destination.close()
            throw IOException("Could not empty the target", e)
        }
        ParcelFileDescriptor.AutoCloseOutputStream(destination).use { out ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            var at = 0L
            while (true) {
                val read = readAt(copy, buffer, buffer.size, at)
                if (read == 0) break
                out.write(buffer, 0, read)
                at += read
            }
        }
    }

    private fun readAt(file: ParcelFileDescriptor, into: ByteArray, count: Int, at: Long): Int {
        var total = 0
        try {
            while (total < count) {
                val read = Os.pread(file.fileDescriptor, into, total, count - total, at + total)
                if (read <= 0) break
                total += read
            }
        } catch (e: ErrnoException) {
            throw IOException("Read failed", e)
        }
        return total
    }
}

/** Fills [into] as far as the stream goes. Returns how many bytes were read. */
internal fun InputStream.readUpTo(into: ByteArray): Int {
    var total = 0
    while (total < into.size) {
        val read = read(into, total, into.size - total)
        if (read < 0) break
        total += read
    }
    return total
}
