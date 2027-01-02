package com.kayai.assistant.device

/** Classification of a banking/UPI app. */
enum class KayaBankingCategory {
    UPI,      // UPI-focused app (PhonePe, GPay, Paytm, BHIM)
    BANK,     // Traditional bank app
    WALLET,   // Prepaid wallet
    NBFC,     // Non-banking financial company
}

/** Result of classifying an app as banking/financial or not. */
data class BankingAppClassification(
    val category: KayaBankingCategory,
    val exact: Boolean,   // true when matched by known package name; false when heuristic guess
)

/**
 * Classifies an installed app as banking/financial or not.
 * Exact matches use a known package-name allowlist; heuristic guesses use label keywords.
 * Returns null for non-financial apps (games, utilities, etc.).
 */
object KayaBankingApps {

    private val knownUpiPackages = mapOf(
        "com.phonepe.app" to "PhonePe",
        "com.phonepe" to "PhonePe",
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "com.paytm.android.app" to "Paytm",
        "net.one97.paytm" to "Paytm",
        "in.org.npci.upiapp" to "BHIM",
        "com.amazon.mp" to "Amazon Pay",
        "com.amazon.mShop.android.shopping" to "Amazon Pay",
        "com.cred.app" to "Cred",
        "com.bhim" to "BHIM UPI",
    )

    private val knownBankPackages = mapOf(
        "com.hdfc" to "HDFC Bank",
        "com.icicibank" to "ICICI Bank",
        "com.sbi" to "State Bank of India",
        "com.axisbank" to "Axis Bank",
        "com.kotak" to "Kotak Bank",
        "com.barclays" to "Barclays",
        "com.hsbc" to "HSBC",
        "com.standardchartered" to "Standard Chartered",
    )

    private val financialLabelKeywords = listOf(
        "bank", "upi", "pay", "payment", "wallet", "bhim", "phonepe", "paytm",
        "gpay", "google pay", "amazon pay", "cred", "hdfc", "icici", "sbi", "axis",
        "kotak", "बैंक", "भुगतान", "यूपीआई", "वॉलेट", "पेमेंट", "फोनपे", "पेटीएम",
    )

    private fun isFinancialLabel(label: String): Boolean =
        financialLabelKeywords.any { kw -> kw.lowercase() in label.lowercase() }

    /**
     * Classifies an app by package name and label.
     * Returns [BankingAppClassification] for banking/financial apps, null otherwise.
     * [exact] is true when the package name is in the known allowlist.
     */
    fun classify(packageName: String, label: String): Pair<KayaBankingCategory, Boolean>? {
        val pkg = packageName.lowercase()
        val lbl = label.lowercase()

        // Exact known UPI package matches
        knownUpiPackages.forEach { (knownPkg, knownLabel) ->
            if (pkg == knownPkg || pkg.startsWith(knownPkg + ".")) {
                return KayaBankingCategory.UPI to true
            }
        }

        // Exact known bank package matches
        knownBankPackages.forEach { (knownPkg, knownLabel) ->
            if (pkg == knownPkg || pkg.startsWith(knownPkg + ".")) {
                return KayaBankingCategory.BANK to true
            }
        }

        // Heuristic: label contains financial keywords but package is unknown
        if (isFinancialLabel(lbl)) {
            // UPI hints in label
            if (listOf("upi", "phonepe", "paytm", "gpay", "google pay", "amazon pay", "bhim", "cred").any { kw -> kw in lbl }) {
                return KayaBankingCategory.UPI to false
            }
            // Bank hints in label
            if (listOf("bank", "hdfc", "icici", "sbi", "axis", "kotak", "barclays", "hsbc", "standard chartered").any { kw -> kw in lbl }) {
                return KayaBankingCategory.BANK to false
            }
            return KayaBankingCategory.WALLET to false
        }

        return null
    }
}
