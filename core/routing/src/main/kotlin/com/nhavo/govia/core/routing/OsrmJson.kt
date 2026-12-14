package com.nhavo.govia.core.routing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Strict reader for the OSRM answer, matching iOS `JSONDecoder` on `OSRMResponse`: a missing or
 * wrongly typed required field fails the whole answer ([RoutingException.BadAnswer]); unknown keys are ignored.
 */
internal object OsrmJson {
    class Response(val code: String, val message: String?, val routes: List<Route>?)
    class Route(val distance: Double, val duration: Double, val coordinates: List<List<Double>>, val legs: List<List<Step>>)
    class Step(val distance: Double, val name: String, val type: String, val modifier: String?, val location: List<Double>, val exit: Int? = null)

    fun decode(body: String): Response {
        val root = try {
            Json.parseToJsonElement(body)
        } catch (e: Exception) {
            throw RoutingException.BadAnswer("not JSON")
        }
        val o = obj(root, "root")
        return Response(
            code = str(o["code"], "code"),
            message = optStr(o["message"], "message"),
            routes = optArr(o["routes"], "routes")?.map { route(it) },
        )
    }

    private fun route(e: JsonElement): Route {
        val o = obj(e, "route")
        val geometry = obj(o["geometry"], "geometry")
        return Route(
            distance = num(o["distance"], "distance"),
            duration = num(o["duration"], "duration"),
            coordinates = arr(geometry["coordinates"], "coordinates").map { p -> arr(p, "coordinate").map { num(it, "coordinate") } },
            legs = arr(o["legs"], "legs").map { leg -> arr(obj(leg, "leg")["steps"], "steps").map { step(it) } },
        )
    }

    private fun step(e: JsonElement): Step {
        val o = obj(e, "step")
        val m = obj(o["maneuver"], "maneuver")
        return Step(
            distance = num(o["distance"], "distance"),
            name = str(o["name"], "name"),
            type = str(m["type"], "type"),
            modifier = optStr(m["modifier"], "modifier"),
            exit = (m["exit"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull(),
            location = arr(m["location"], "location").map { num(it, "location") },
        )
    }

    private fun bad(field: String): Nothing = throw RoutingException.BadAnswer(field)

    private fun obj(e: JsonElement?, f: String): JsonObject = e as? JsonObject ?: bad(f)

    private fun arr(e: JsonElement?, f: String): JsonArray = e as? JsonArray ?: bad(f)

    private fun optArr(e: JsonElement?, f: String): JsonArray? = if (e == null || e is JsonNull) null else arr(e, f)

    private fun str(e: JsonElement?, f: String): String {
        val p = e as? JsonPrimitive ?: bad(f)
        if (!p.isString) bad(f)
        return p.content
    }

    private fun optStr(e: JsonElement?, f: String): String? = if (e == null || e is JsonNull) null else str(e, f)

    private fun num(e: JsonElement?, f: String): Double {
        val p = e as? JsonPrimitive ?: bad(f)
        if (p.isString || p is JsonNull || p.content == "true" || p.content == "false") bad(f)
        val d = p.content.toDoubleOrNull() ?: bad(f)
        if (!d.isFinite()) bad(f)
        return d
    }
}
