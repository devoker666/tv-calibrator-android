package app.tvcal.kit

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.test.assertTrue
import kotlin.test.fail

/** Fixtures are written by tools/make_fixtures.py from the Mac app's Python engine. */
object Fixture {
    fun load(name: String): JsonElement {
        val stream = Fixture::class.java.classLoader.getResourceAsStream("fixtures/$name.json")
            ?: throw IllegalStateException("Missing fixture $name.json")
        return Json.parseToJsonElement(stream.use { it.readBytes().toString(Charsets.UTF_8) })
    }

    fun <T> decode(type: DeserializationStrategy<T>, obj: JsonElement): T = KitJson.decodeFromJsonElement(type, obj)
}

/** A JSON number as a Double; null for JSON null, a missing key, or anything that isn't a number. */
fun num(any: JsonElement?): Double? {
    if (any == null || any is JsonNull || any !is JsonPrimitive || any.isString) return null
    return any.doubleOrNull
}

fun str(any: JsonElement?): String? = (any as? JsonPrimitive)?.takeIf { it.isString }?.content

fun bool(any: JsonElement?): Boolean? = (any as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

fun vec3(any: JsonElement?): Vec3 {
    val a = any as JsonArray
    return Vec3(num(a[0])!!, num(a[1])!!, num(a[2])!!)
}

fun point(any: JsonElement?): Point2 {
    val a = any as JsonArray
    return Point2(num(a[0])!!, num(a[1])!!)
}

fun dict(any: JsonElement?): Map<String, JsonElement> = (any as? JsonObject) ?: emptyMap()
fun list(any: JsonElement?): List<JsonElement> = (any as? JsonArray) ?: emptyList()

/** Equal within a relative tolerance (and an absolute one near zero). null == null; NaN matches null. */
fun assertClose(a: Double?, b: Double?, tol: Double = 1e-6, message: String = "") {
    val x = if (a?.isNaN() == true) null else a
    val y = if (b?.isNaN() == true) null else b
    if (x == null && y == null) return
    if (x != null && y != null) {
        assertTrue(abs(x - y) <= tol * maxOf(1.0, abs(x), abs(y)), "$message: $x vs $y")
    } else {
        fail("$message: $x vs $y")
    }
}

fun assertClose(a: Vec3, b: Vec3, tol: Double = 1e-6, message: String = "") {
    for (i in 0 until 3) assertClose(a[i], b[i], tol, "$message[$i]")
}

fun assertClose(a: Point2, b: Point2, tol: Double = 1e-6, message: String = "") {
    assertClose(a.x, b.x, tol, "$message.x")
    assertClose(a.y, b.y, tol, "$message.y")
}
