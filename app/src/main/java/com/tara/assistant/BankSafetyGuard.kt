package com.tara.assistant

/**
 * Known Indian banking & UPI package prefixes/IDs for automatic privacy protection.
 * Note: This never bypasses any banking security check — it politely pauses
 * screen reading, auto-hides the floating orb, and offers one-tap disableSelf().
 */
object BankSafetyGuard {
    private val bankPackages = setOf(
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app",                        // PhonePe
        "net.one97.paytm",                        // Paytm
        "in.org.npci.upiapp",                     // BHIM UPI
        "com.sbi.lotusintouch",                   // SBI YONO
        "com.sbi.upi",                            // BHIM SBI Pay
        "com.snapwork.hdfc",                      // HDFC Bank
        "com.hdfcbank.payzapp",                   // PayZapp
        "com.csam.icici.bank.imobile",            // iMobile Pay
        "com.axis.mobile",                        // Axis Mobile
        "com.msf.kbank.mobile",                   // Kotak Mobile Banking
        "com.bob.mobile",                         // bob World
        "com.boi.ua.android",                     // BOI Mobile
        "com.pnb.one",                            // PNB ONE
        "com.canarabank.mobility",                // Canara ai1
        "com.unionbank.ecommerce.mobile.android", // Vyom
        "com.mobikwik_new",                       // MobiKwik
        "com.freecharge.android",                 // Freecharge
        "com.dreamplug.androidapp"                // CRED
    )

    private val bankKeywords = listOf(
        "bank", "upi", "paytm", "phonepe", "paisa", "yono", "imobile", "netbanking", "bhim", "cred"
    )

    fun isBankOrUpiPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val low = pkg.lowercase()
        if (low in bankPackages) return true
        return bankKeywords.any { low.contains(it) }
    }
}
