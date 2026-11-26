package app.tvcal.kit

// Swift's min / max for Doubles. For ordinary numbers they give what Kotlin's do, but not when a value is
// NaN: Kotlin answers NaN, Swift keeps its first argument (and so does the Python engine). The engine's
// answers must not depend on the language it runs in, so the ported code uses these.

internal fun swiftMax(x: Double, y: Double): Double = if (y >= x) y else x

internal fun swiftMax(x: Double, y: Double, z: Double): Double = swiftMax(swiftMax(x, y), z)

internal fun swiftMin(x: Double, y: Double): Double = if (y < x) y else x

/** Swift's `Sequence.max()`: the first of the largest values; null when empty. */
internal fun Iterable<Double>.swiftMaxOrNull(): Double? {
    val it = iterator()
    if (!it.hasNext()) return null
    var result = it.next()
    while (it.hasNext()) {
        val e = it.next()
        if (result < e) result = e
    }
    return result
}
