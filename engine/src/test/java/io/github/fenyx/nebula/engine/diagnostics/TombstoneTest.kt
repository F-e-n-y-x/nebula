package io.github.fenyx.nebula.engine.diagnostics

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TombstoneTest {
    /** A tiny protobuf writer, to build records like Android's. */
    private class Msg {
        val out = ByteArrayOutputStream()
        private fun varint(n: Long) { var v = n; while (v and 0x7f.inv() != 0L) { out.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }; out.write(v.toInt()) }
        fun num(field: Int, v: Long) = apply { varint(field.toLong() shl 3); varint(v) }
        fun fixed64(field: Int) = apply { varint((field.toLong() shl 3) or 1); out.write(ByteArray(8)) }
        fun bytes(field: Int, b: ByteArray) = apply { varint((field.toLong() shl 3) or 2); varint(b.size.toLong()); out.write(b) }
        fun str(field: Int, s: String) = bytes(field, s.toByteArray())
        fun msg(field: Int, m: Msg) = bytes(field, m.out.toByteArray())
        fun build(): ByteArray = out.toByteArray()
    }

    private fun frame(pc: Long, file: String, fn: String = "") = Msg().num(1, pc).num(2, pc + 0x7000000000).apply { if (fn.isNotEmpty()) str(4, fn).num(5, 12) }.str(6, file).str(8, "abcd")
    private fun thread(id: Long, name: String, vararg frames: Msg) = Msg().num(1, id).msg(2, Msg().num(1, id).str(2, name).apply { frames.forEach { msg(4, it) } })

    private fun crash() = Msg()
        .str(2, "samsung/build").num(5, 100).num(6, 102)
        .msg(10, Msg().num(1, 11).str(2, "SIGSEGV").num(8, 1).num(9, 0x48))
        .msg(16, thread(100, "main", frame(1, "/system/lib64/libc.so", "poll")))
        .msg(16, thread(102, "FramegenSelfTes", frame(0x10, "/apex/com.android.runtime/lib64/bionic/libc.so", "abort"), frame(0x1a2b, "/vendor/lib64/hw/vulkan.adreno.so"), frame(0x33, "/data/app/libmoonlight-framegen.so", "present")))
        .fixed64(99)

    @Test fun `the crashing thread's calls, signal and address are read`() {
        val t = Tombstone.parse(crash().build())!!
        assertEquals("SIGSEGV", t.signal)
        assertEquals(0x48L, t.faultAddress)
        assertEquals("FramegenSelfTes", t.threadName)
        assertEquals(listOf("libc.so", "vulkan.adreno.so", "libmoonlight-framegen.so"), t.frames.map { it.library })
        assertEquals("the C library only passes the crash on", "SIGSEGV in vulkan.adreno.so", t.summary)
        val text = t.text()
        assertTrue(text, text.startsWith("SIGSEGV at 0x48, thread FramegenSelfTes\n"))
        assertTrue(text, text.contains("#01 pc 00001a2b /vendor/lib64/hw/vulkan.adreno.so (BuildId: abcd)"))
        assertTrue(text, text.contains("(present+12)"))
    }

    @Test fun `an abort message is kept and long traces are cut`() {
        val t = Tombstone.parse(Msg().num(6, 5).msg(10, Msg().str(2, "SIGABRT")).str(14, "FORTIFY: bad").msg(16, thread(5, "w", *Array(30) { frame(it.toLong(), "/x/a.so") })).build())!!
        assertNull(t.faultAddress)
        assertTrue(t.text().contains("abort: FORTIFY: bad"))
        assertTrue(t.text(10).endsWith("… 20 more"))
    }

    @Test fun `anything else is refused, not guessed`() {
        assertNull(Tombstone.parse(ByteArray(0)))
        assertNull(Tombstone.parse("*** *** *** text tombstone".toByteArray()))
        val whole = crash().build()
        assertNull("cut off", Tombstone.parse(whole.copyOf(whole.size - 3)))
    }
}
