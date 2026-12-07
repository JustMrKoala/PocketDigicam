package com.pocketdigicam.encode

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * Writes encoded packets into an MP4. Packets that arrive before every expected track has been
 * added are held in memory and written once the muxer starts, so the first keyframe is never lost.
 * Thread-safe: video is written from the GL thread and audio from the capture thread.
 */
class MovieWriter(fd: FileDescriptor, private var expectedTracks: Int) {
    private val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val lock = Any()
    private var tracksAdded = 0
    private var started = false
    private var released = false
    private val pending = ArrayList<Pending>()

    private class Pending(val track: Int, val data: ByteArray, val info: MediaCodec.BufferInfo)

    /** Adds a track and returns its index. Starts the muxer once all expected tracks exist. */
    fun addTrack(format: MediaFormat): Int {
        synchronized(lock) {
            val index = muxer.addTrack(format)
            tracksAdded++
            maybeStart()
            return index
        }
    }

    /** Call when the number of tracks changes, e.g. audio could not start. */
    fun setExpectedTracks(count: Int) {
        synchronized(lock) {
            expectedTracks = count
            maybeStart()
        }
    }

    fun writeSample(track: Int, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (released) return
            if (started) {
                muxer.writeSampleData(track, buffer, info)
            } else {
                val copy = ByteArray(info.size)
                buffer.duplicate().apply {
                    position(info.offset)
                    limit(info.offset + info.size)
                }.get(copy)
                val meta = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
                pending.add(Pending(track, copy, meta))
            }
        }
    }

    /** Stops the muxer if it started, and releases it. Safe to call more than once. */
    fun finish() {
        synchronized(lock) {
            if (released) return
            released = true
            if (started) {
                try {
                    muxer.stop()
                } catch (_: IllegalStateException) {
                    // No samples were written; the file is discarded by the caller.
                }
            }
            muxer.release()
        }
    }

    private fun maybeStart() {
        if (started || released || tracksAdded < expectedTracks || expectedTracks == 0) return
        muxer.start()
        started = true
        for (p in pending) {
            muxer.writeSampleData(p.track, ByteBuffer.wrap(p.data), p.info)
        }
        pending.clear()
    }
}
