package io.github.fenyx.nebula.engine.diagnostics

/**
 * What a native crash record says: the signal, the abort message and the crashing thread's calls.
 * Android 12 and newer hand it out as a protobuf (debuggerd/proto/tombstone.proto) in
 * ApplicationExitInfo.getTraceInputStream; only the few fields needed here are read.
 */
data class Tombstone(
    val signal: String,
    val faultAddress: Long?,
    val abortMessage: String,
    val threadName: String,
    val frames: List<Frame>,
) {
    data class Frame(val relPc: Long, val function: String, val offset: Long, val file: String, val buildId: String) {
        val library: String get() = file.substringAfterLast('/').ifEmpty { "unknown" }
    }

    /** "SIGSEGV in vulkan.adreno.so": the first library that isn't the C library passing the crash on. */
    val summary: String
        get() {
            val lib = frames.firstOrNull { it.library !in PLUMBING }?.library ?: frames.firstOrNull()?.library
            return signal.ifEmpty { "native crash" } + (lib?.let { " in $it" } ?: "")
        }

    /** Signal, abort message and at most [maxFrames] calls, one per line, like the text Android logs. */
    fun text(maxFrames: Int = 24): String = buildString {
        append(signal.ifEmpty { "unknown signal" })
        faultAddress?.let { append(" at 0x%x".format(it)) }
        append(", thread ").appendLine(threadName.ifEmpty { "?" })
        if (abortMessage.isNotEmpty()) appendLine("abort: $abortMessage")
        frames.take(maxFrames).forEachIndexed { i, f ->
            append("#%02d pc %08x %s".format(i, f.relPc, f.file.ifEmpty { "unknown" }))
            if (f.function.isNotEmpty()) append(" (${f.function}+${f.offset})")
            if (f.buildId.isNotEmpty()) append(" (BuildId: ${f.buildId})")
            appendLine()
        }
        if (frames.size > maxFrames) appendLine("… ${frames.size - maxFrames} more")
    }.trimEnd()

    companion object {
        private val PLUMBING = setOf("libc.so", "libc++_shared.so", "libc++abi.so", "libc++.so", "[vdso]")

        /** Null when [bytes] isn't a tombstone (cut off, or another format). */
        fun parse(bytes: ByteArray): Tombstone? = runCatching {
            var tid = 0L
            var signal = ""
            var fault: Long? = null
            var abort = ""
            val threads = HashMap<Long, Pair<String, List<Frame>>>()
            Reader(bytes).each { field, r ->
                when (field) {
                    6 -> tid = r.number()
                    10 -> {
                        var hasFault = false
                        var address = 0L
                        r.message().each { f, m ->
                            when (f) {
                                2 -> signal = m.string()
                                8 -> hasFault = m.number() != 0L
                                9 -> address = m.number()
                                else -> m.skip()
                            }
                        }
                        if (hasFault) fault = address
                    }
                    14 -> abort = r.string()
                    16 -> {
                        var id = 0L
                        var thread = "" to emptyList<Frame>()
                        r.message().each { f, m ->
                            when (f) {
                                1 -> id = m.number()
                                2 -> thread = thread(m.message())
                                else -> m.skip()
                            }
                        }
                        threads[id] = thread
                    }
                    else -> r.skip()
                }
            }
            if (signal.isEmpty() && threads.isEmpty()) return null
            val (name, frames) = threads[tid] ?: ("" to emptyList())
            Tombstone(signal, fault, abort, name, frames)
        }.getOrNull()

        private fun thread(r: Reader): Pair<String, List<Frame>> {
            var name = ""
            val frames = ArrayList<Frame>()
            r.each { field, m ->
                when (field) {
                    2 -> name = m.string()
                    4 -> frames += frame(m.message())
                    else -> m.skip()
                }
            }
            return name to frames
        }

        private fun frame(r: Reader): Frame {
            var pc = 0L
            var function = ""
            var offset = 0L
            var file = ""
            var build = ""
            r.each { field, m ->
                when (field) {
                    1 -> pc = m.number()
                    4 -> function = m.string()
                    5 -> offset = m.number()
                    6 -> file = m.string()
                    8 -> build = m.string()
                    else -> m.skip()
                }
            }
            return Frame(pc, function, offset, file, build)
        }
    }

    /** The protobuf wire format: varints, fixed numbers and length-prefixed blocks. */
    private class Reader(private val b: ByteArray, private var at: Int = 0, private val end: Int = b.size) {
        private var wire = 0

        fun each(field: (Int, Reader) -> Unit) {
            while (at < end) {
                val key = varint()
                wire = (key and 7).toInt()
                field((key ushr 3).toInt(), this)
            }
        }

        private fun varint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                require(at < end && shift < 64) { "cut off" }
                val x = b[at++].toInt()
                v = v or ((x and 0x7f).toLong() shl shift)
                if (x >= 0) return v
                shift += 7
            }
        }

        private fun block(): IntRange {
            require(wire == 2) { "not a block" }
            val n = varint()
            require(n in 0..(end - at).toLong()) { "cut off" }
            val from = at
            at += n.toInt()
            return from until at
        }

        fun number(): Long {
            require(wire == 0) { "not a number" }
            return varint()
        }

        fun string(): String = block().let { String(b, it.first, it.last + 1 - it.first, Charsets.UTF_8) }

        fun message(): Reader = block().let { Reader(b, it.first, it.last + 1) }

        fun skip() {
            when (wire) {
                0 -> varint()
                1 -> at += 8
                2 -> block()
                5 -> at += 4
                else -> throw IllegalArgumentException("wire type $wire")
            }
            require(at <= end) { "cut off" }
        }
    }
}
