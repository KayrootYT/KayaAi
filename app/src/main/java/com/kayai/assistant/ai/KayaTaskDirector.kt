package com.kayai.assistant.ai

import android.content.Context
import com.kayai.assistant.KayAiAccessibilityService
import com.kayai.assistant.PhoneCommandResult
import com.kayai.assistant.PhoneActionDispatcher

/**
 * Deterministic, screen-driven workflow director for multi-step phone tasks
 * (food ordering like the Maya reference video). Unlike pure LLM-per-step
 * missions, this reads the real accessibility tree and drives the exact
 * location → menu → item → size → cart → address → confirm sequence directly,
 * with live Hinglish narration and a hard stop before any final payment.
 */
internal object KayaTaskDirector {

    private val BRANDS = listOf(
        "dominos" to "Domino's Pizza",
        "domino's" to "Domino's Pizza",
        "domino" to "Domino's Pizza",
        "pizza hut" to "Pizza Hut",
        "swiggy" to "Swiggy",
        "zomato" to "Zomato",
        "burger king" to "Burger King"
    )

    fun isFoodOrder(command: String): Boolean {
        val q = command.lowercase()
        return listOf(
            "pizza", "domino", "domino's", "swiggy", "zomato", "burger",
            "food order", "order food", "khana order", "khana mang", "mangwana", "order karo"
        ).any { it in q } && listOf("order", "mang", "kharid", "laga", "kar do", "karo", "खरीद", "मंगा").any { it in q }
    }

    /** Runs synchronously; callers invoke this on Dispatchers.IO. */
    fun runFoodOrder(context: Context, command: String): PhoneCommandResult? {
        val svc = KayAiAccessibilityService.instance ?: return null
        if (svc.screenAgentBlockReason() != null) return null
        val q = command.lowercase()
        val brand = BRANDS.firstOrNull { q.contains(it.first) }?.second ?: "Domino's Pizza"
        val size = when {
            "regular" in q -> "Regular"
            "medium" in q -> "Medium"
            "large" in q -> "Large"
            "small" in q -> "Small"
            else -> ""
        }
        val dishHints = listOf(
            "chicken maxx bbq", "chicken maxx", "veg parcel", "margherita",
            "pepperoni", "farmhouse", "paneer", "chicken", "pizza", "burger"
        ).filter { it in q }

        KayaScreenTaskState.start(command, 12)
        KayaScreenTaskState.persist(context)

        var openedApp = false
        var locationHandled = false
        var itemClicked = false
        var sizeClicked = false
        var addedToCart = false
        var cartOpened = false
        var addressHandled = false
        var idleReads = 0
        var step = 0

        fun narrate(text: String, update: String) {
            KayaAgentNarration.publish(text)
            step++
            KayaScreenTaskState.update(step.coerceAtMost(12), 12, update)
            KayaScreenTaskState.persist(context)
        }

        val deadline = System.currentTimeMillis() + 150_000L
        while (step < 20 && System.currentTimeMillis() < deadline) {
            if (KayaScreenTaskState.cancelled) break
            val task = KayaScreenTaskState.snapshot()
            if (task.status != "Running" || task.needsConfirmation) break

            val elements = runCatching { svc.readScreenElements(2_200) }.getOrDefault("")
            val screenText = (elements + "\n" + runCatching { svc.captureScreenContext(3_000) }.getOrDefault("")).lowercase()
            if (screenText.isBlank()) {
                Thread.sleep(500)
                continue
            }

            // 1. Final commit gate: show total and stop before paying / placing order.
            val hasFinalButton = listOf("place order", "pay now", "proceed to pay", "pay ₹", "make payment")
                .any { it in screenText }
            if (addedToCart && hasFinalButton) {
                val total = Regex("""(₹|rs\.?)\s?[\d,]+(?:\.\d{2})?""", RegexOption.IGNORE_CASE)
                    .find(screenText)?.value?.trim().orEmpty()
                val msg = if (total.isNotBlank()) "Order total $total hai. Order confirm karun?" else "Order taiyaar hai. Order confirm karun?"
                narrate(msg, "Confirmation required — $msg")
                KayaScreenTaskState.requireConfirmation(msg)
                KayaScreenTaskState.persist(context)
                return PhoneCommandResult(true, msg, true)
            }

            var progressed = false

            // 2. Launch the brand app (or Google search if unavailable).
            if (!openedApp) {
                narrate("$brand khol rahi hoon…", "OPEN_APP $brand")
                val opened = PhoneActionDispatcher.execute(context, "open $brand")
                openedApp = opened.message.contains("khol", true) || opened.message.contains("open", true) ||
                    !opened.message.contains("nahi mila", true)
                Thread.sleep(1_400)
                continue
            }

            // 3. Handle location / delivery-area prompt using saved/current location.
            if (!locationHandled && listOf("use current location", "detect location", "detect my location", "enable location", "location access").any { it in screenText }) {
                val clicked = listOf(
                    "Use current location", "Use Current Location", "Detect my location",
                    "Detect Location", "Allow location", "Use saved location"
                ).firstOrNull { runCatching { svc.clickByText(it) }.getOrDefault(false) }
                if (clicked != null) {
                    locationHandled = true
                    progressed = true
                    narrate("Location set kar rahi hoon…", "Location: $clicked")
                    Thread.sleep(900)
                    continue
                }
            }

            // 4. Search / pick the requested dish.
            if (!itemClicked) {
                val searchClicked = listOf("Search for", "Search menu", "Search", "Search items")
                    .firstOrNull { runCatching { svc.clickByText(it) }.getOrDefault(false) }
                if (searchClicked != null && dishHints.isNotEmpty()) {
                    runCatching { svc.typeText(dishHints.first()) }
                    Thread.sleep(700)
                }
                val candidate = dishHints.firstOrNull { it in screenText }
                    ?: listOf("Chicken Maxx BBQ", "Margherita", "Farmhouse", "Pizza", "Burger")
                        .firstOrNull { it.lowercase() in screenText }
                if (candidate != null && runCatching { svc.clickByText(candidate) }.getOrDefault(false)) {
                    itemClicked = true
                    progressed = true
                    narrate("$candidate chun rahi hoon…", "ITEM $candidate")
                    Thread.sleep(900)
                    continue
                }
            }

            // 5. Choose requested size when options appear.
            if (itemClicked && !sizeClicked && size.isNotBlank() && size.lowercase() in screenText) {
                if (runCatching { svc.clickByText(size) }.getOrDefault(false)) {
                    sizeClicked = true
                    progressed = true
                    narrate("$size size chuna…", "SIZE $size")
                    Thread.sleep(700)
                    continue
                }
            }

            // 6. Add the selected item to cart.
            if (itemClicked && !addedToCart) {
                val addClicked = listOf("ADD +", "Add +", "ADD", "Add to Cart", "Add to cart", "Add Item")
                    .firstOrNull { runCatching { svc.clickByText(it) }.getOrDefault(false) }
                if (addClicked != null) {
                    addedToCart = true
                    progressed = true
                    narrate("Cart me add kar rahi hoon…", "ADD_TO_CART $addClicked")
                    Thread.sleep(900)
                    continue
                }
            }

            // 7. Open the cart and review.
            if (addedToCart && !cartOpened) {
                val cartClicked = listOf("View Cart", "VIEW CART", "Go to Cart", "Cart")
                    .firstOrNull { runCatching { svc.clickByText(it) }.getOrDefault(false) }
                if (cartClicked != null) {
                    cartOpened = true
                    progressed = true
                    narrate("Cart aur total check kar rahi hoon…", "OPEN_CART")
                    Thread.sleep(900)
                    continue
                }
            }

            // 8. Pick a saved delivery address if prompted.
            if (cartOpened && !addressHandled && listOf("select an address", "add address", "deliver to").any { it in screenText }) {
                val addrClicked = listOf("Deliver to Home", "Home", "Select an Address", "Saved Addresses")
                    .firstOrNull { runCatching { svc.clickByText(it) }.getOrDefault(false) }
                if (addrClicked != null) {
                    addressHandled = true
                    progressed = true
                    narrate("Delivery address chun rahi hoon…", "ADDRESS $addrClicked")
                    Thread.sleep(900)
                    continue
                }
            }

            // 9. No target found: scroll once then re-read, bounded.
            if (!progressed) {
                idleReads++
                if (idleReads <= 4) {
                    narrate("Menu me aage dekh rahi hoon…", "SCROLL menu")
                    runCatching { svc.scrollScreen(true) }
                    Thread.sleep(700)
                } else break
            } else idleReads = 0
            Thread.sleep(450)
        }

        if (KayaScreenTaskState.snapshot().status == "Running") {
            KayaScreenTaskState.finish(false)
            KayaScreenTaskState.persist(context)
        }
        return null
    }
}
