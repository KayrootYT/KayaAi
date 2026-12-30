package com.kayai.assistant.ai

/** Pure templates for the two most common general device workflows. */
object KayaTaskTemplates {
    enum class Kind { SHOPPING, TRIP, GENERIC }

    data class ShoppingPlan(
        val item: String,
        val quantity: String,
        val budget: String,
        val variant: String,
        val delivery: String,
    )

    data class TripPlan(
        val origin: String,
        val destination: String,
        val dates: String,
        val travelers: String,
        val budget: String,
        val stay: String,
        val preferences: String,
    )

    fun kind(request: String): Kind {
        val q = request.lowercase()
        return when {
            listOf("shop", "shopping", "buy", "purchase", "find", "search", "compare", "product", "order", "खरीद").any { it in q } -> Kind.SHOPPING
            listOf("trip", "travel", "vacation", "hotel", "flight", "itinerary", "यात्रा", "ट्रिप", "टूर").any { it in q } -> Kind.TRIP
            else -> Kind.GENERIC
        }
    }

    fun missingShopping(request: String): List<String> {
        val q = request.lowercase()
        return buildList {
            if (!q.contains(Regex("\\b(phone|laptop|shoe|shirt|watch|bag|book|gift|headphone|kurta|dress|item|product|kharid)\\b"))) add("item")
            if (!q.contains(Regex("\\b(1|2|3|4|one|two|three|four|quantity|piece|pieces)\\b"))) add("quantity")
            if (!q.contains(Regex("\\b(budget|rupee|rs|₹|under|below|price|price range)\\b"))) add("budget")
            if (!q.contains(Regex("\\b(color|size|brand|variant|model|storage|ram|colour)\\b"))) add("variant")
        }
    }

    fun missingTrip(request: String): List<String> {
        val q = request.lowercase()
        return buildList {
            if (!q.contains(Regex("\\b(from|origin|start|delhi|mumbai|pune|kolkata|chennai|bengaluru|jaipur)\\b"))) add("origin")
            if (!q.contains(Regex("\\b(to|destination|goa|manali|jaipur|dubai|paris|singapore|delhi|mumbai)\\b"))) add("destination")
            if (!q.contains(Regex("\\b(date|dates|january|february|march|april|may|june|july|august|september|october|november|december|\u096a\u096b\u096c|tomorrow|next week|weekend)\\b"))) add("dates")
            if (!q.contains(Regex("\\b(1|2|3|4|one|two|three|four|people|person|traveler|travellers|members|family)\\b"))) add("travelers")
            if (!q.contains(Regex("\\b(budget|rupee|rs|₹|under|below|total|per person)\\b"))) add("budget")
        }
    }

    fun instructions(request: String): String {
        fun missingLine(fields: List<String>): String = if (fields.isEmpty()) {
            "Key details look present; still confirm any ambiguity before searching."
        } else {
            "Missing details (ask only if needed before searching): ${fields.joinToString(", ")}."
        }
        return when (kind(request)) {
            Kind.SHOPPING -> """
                Use Shopping Workflow: ask for item, quantity, budget, preferred brand/variant/size/color, and delivery area only if missing.
                ${missingLine(missingShopping(request))}
                Prepare options and compare prices/specs. Never purchase or enter checkout details without explicit confirmation.
            """.trimIndent()
            Kind.TRIP -> """
                Use Trip Workflow: ask for origin, destination, dates, traveler count, total/per-person budget, transport preference, stay preference, and activities.
                ${missingLine(missingTrip(request))}
                Search and prepare a complete itinerary. Never reserve hotel/flight/activity or pay without explicit confirmation.
            """.trimIndent()
            Kind.GENERIC -> "Answer the user's request directly and completely in this same reply. Use screen/phone action tags only when the user explicitly asks to operate the phone/app or asks about the current screen. Stop at login, secrets, checkout, booking, payment or external commitments."
        }
    }
}
