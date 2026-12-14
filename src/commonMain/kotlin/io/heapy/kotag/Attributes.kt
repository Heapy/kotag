package io.heapy.kotag

/**
 * Attributes are read much more often than they are written. Store pairs densely in
 * insertion order. Only unusually large tags need a separate index for duplicates.
 */
internal class Attributes(
    private val firstKey: String,
    private val firstValue: String,
) : AbstractMap<String, String>() {
    private var pairs = emptyPairs
    private var index: HashMap<String, Int>? = null
    private var length = 0

    override val size: Int get() = 1 + length / 2

    private fun find(key: String): Int {
        index?.let { return it[key] ?: -1 }
        var i = 0
        while (i < length) {
            if (pairs[i] == key) return i
            i += 2
        }
        return -1
    }

    override fun containsKey(key: String): Boolean = firstKey == key || find(key) >= 0
    override fun get(key: String): String? {
        if (key == firstKey) return firstValue
        val i = find(key)
        return if (i < 0) null else pairs[i + 1]
    }

    internal fun add(key: String, value: String) {
        if (containsKey(key)) return
        if (length == pairs.size) {
            if (length == 32) {
                val map = HashMap<String, Int>()
                for (i in 0 until length step 2) map[pairs[i]!!] = i
                index = map
            }
            pairs = if (length == 0) arrayOfNulls(4) else pairs.copyOf(length * 2)
        }
        index?.put(key, length)
        pairs[length++] = key
        pairs[length++] = value
    }

    inline fun forEachPair(action: (String, String) -> Unit) {
        action(firstKey, firstValue)
        var i = 0
        while (i < length) {
            action(pairs[i]!!, pairs[i + 1]!!)
            i += 2
        }
    }

    override fun hashCode(): Int {
        var sum = 0
        forEachPair { key, value -> sum += key.hashCode() xor value.hashCode() }
        return sum
    }

    override val entries: Set<Map.Entry<String, String>>
        get() = object : AbstractSet<Map.Entry<String, String>>() {
            override val size: Int get() = this@Attributes.size
            override fun iterator(): Iterator<Map.Entry<String, String>> =
                object : Iterator<Map.Entry<String, String>> {
                    private var i = -1
                    override fun hasNext(): Boolean = i < length
                    override fun next(): Map.Entry<String, String> {
                        if (!hasNext()) throw NoSuchElementException()
                        if (i == -1) {
                            i = 0
                            return Attribute(firstKey, firstValue)
                        }
                        return Attribute(pairs[i++]!!, pairs[i++]!!)
                    }
                }
        }

    private class Attribute(override val key: String, override val value: String) : Map.Entry<String, String> {
        override fun equals(other: Any?): Boolean = other is Map.Entry<*, *> && key == other.key && value == other.value
        override fun hashCode(): Int = key.hashCode() xor value.hashCode()
        override fun toString(): String = "$key=$value"
    }
}

private val emptyPairs = emptyArray<String?>()

internal inline fun Map<String, String>.forEachAttribute(action: (String, String) -> Unit) {
    if (this is Attributes) forEachPair(action)
    else for ((name, value) in this) action(name, value)
}
