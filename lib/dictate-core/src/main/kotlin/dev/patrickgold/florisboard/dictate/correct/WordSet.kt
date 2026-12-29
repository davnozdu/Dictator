package dev.patrickgold.florisboard.dictate.correct

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Looks words up in a file of the Rust crate `fst`, version 3, the way LLM-dict writes its dictionaries: an
 * automaton that shares beginnings and ends, 4 MB for the 3 million forms of Russian. Nothing is unpacked, so
 * [data] can be a file mapped into memory.
 *
 * A node is known by the position of its last byte and is read backwards from there. That byte says which of
 * the three layouts below it has.
 */
class WordSet(data: ByteBuffer) {
    private val data: ByteBuffer = data.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    private val root: Int

    init {
        require(this.data.capacity() > 36 && this.data.getLong(0) == VERSION) { "not an fst file of version $VERSION" }
        root = this.data.getLong(this.data.capacity() - 12).toInt()
    }

    private fun byte(at: Int) = data.get(at).toInt() and 0xff

    private fun number(at: Int, size: Int): Int {
        var value = 0L
        for (i in size - 1 downTo 0) value = value shl 8 or byte(at + i).toLong()
        return value.toInt()
    }

    operator fun contains(word: String): Boolean {
        var node = root
        for (input in word.toByteArray()) {
            node = next(node, input.toInt() and 0xff)
            if (node < 0) return false
        }
        // Node 0 is the shared last one: nothing follows and a word ends there.
        return node == 0 || byte(node) and 0xC0 == FINAL
    }

    /** Where [input] leads from [node], or -1. */
    private fun next(node: Int, input: Int): Int {
        if (node == 0) return -1
        val state = byte(node)
        if (state and 0x80 != 0) {
            val common = state and 0x3f
            var at = node
            if ((if (common == 0) byte(--at) else COMMON[common - 1].code) != input) return -1
            // The only way on leads to the node written just before this one.
            if (state and 0x40 != 0) return at - 1
            val sizes = byte(--at)
            return target(at, sizes shr 4, end = at - (sizes shr 4) - (sizes and 15))
        }
        var at = node
        var count = state and 0x3f
        if (count == 0) {
            count = byte(--at)
            if (count == 1) count = 256
        }
        val sizes = byte(--at)
        val pointer = sizes shr 4
        val output = sizes and 15
        val index = if (count > INDEXED) 256 else 0
        val inputs = at - index - count
        val which = if (index > 0) {
            byte(at - index + input).also { if (it >= count) return -1 }
        } else {
            count - 1 - ((0 until count).firstOrNull { byte(inputs + it) == input } ?: return -1)
        }
        val end = inputs - count * (pointer + output) - (if (state and 0xC0 == FINAL) output else 0)
        return target(inputs - which * pointer, pointer, end)
    }

    /** The pointer that ends before [at], counted back from the [end] of its node; 0 stands for the last node. */
    private fun target(at: Int, size: Int, end: Int): Int {
        val back = number(at - size, size)
        return if (back == 0) 0 else end - back
    }

    private companion object {
        const val VERSION = 3L
        const val FINAL = 0x40
        const val INDEXED = 32
        const val COMMON = "te/oasripcnw.hlm-du012g=:bf3y5&_4v9678k%?xCDASFIBEjPTzRNM+LOqHG"
    }
}
