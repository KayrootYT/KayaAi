package com.kayai.assistant.device

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kayai.assistant.KayaTheme
import androidx.compose.ui.unit.sp
import com.kayai.assistant.normalizeThemeMode

/**
 * Payment handoff screen. KayaAI NEVER sends money: this screen only shows a
 * user-entered summary and, on the user's own tap, opens the official UPI app
 * with a standard `upi://pay` intent for the user to review and authorize there.
 * No PIN/OTP/password is ever read, stored or requested here.
 */
class KayaPaymentConfirmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val upiId = intent.getStringExtra(EXTRA_UPI_ID).orEmpty()
        val amount = intent.getDoubleExtra(EXTRA_AMOUNT, 0.0)
        val payee = intent.getStringExtra(EXTRA_PAYEE).orEmpty()
        val mode = normalizeThemeMode(
            getSharedPreferences("kayai_appearance", MODE_PRIVATE).getString("mode", "dark")
        )
        setContent {
            KayaTheme(mode = mode) {
                KayaPaymentConfirmScreen(
                    upiId = upiId,
                    amount = amount,
                    payee = payee,
                    onConfirm = {
                        val uri = Uri.parse("upi://pay").buildUpon()
                            .appendQueryParameter("pa", upiId)
                            .appendQueryParameter("am", amount.toString())
                            .appendQueryParameter("cu", "INR")
                            .apply { if (payee.isNotBlank()) appendQueryParameter("pn", payee) }
                            .appendQueryParameter("tn", "Payment via KayaAI summary")
                            .build()
                        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching {
                            startActivity(Intent.createChooser(intent, "Payment app chuno").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        finish()
                    },
                    onCancel = { finish() },
                )
            }
        }
    }

    companion object {
        const val EXTRA_UPI_ID = "upi_id"
        const val EXTRA_AMOUNT = "amount"
        const val EXTRA_PAYEE = "payee"
    }
}

@Composable
private fun KayaPaymentConfirmScreen(
    upiId: String,
    amount: Double,
    payee: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Payment Confirm Karo?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "KayaAI khud paise nahi bhejegi. Neeche details tumne di hain — official bank/UPI app mein khud check karke hi aage badho. PIN, OTP, CVV ya password kabhi Kaya ko mat batao.",
                color = colors.error,
                fontWeight = FontWeight.SemiBold,
            )
            if (payee.isNotBlank()) {
                Text("Paane wala: $payee", fontSize = 16.spAmount())
            }
            Text("UPI ID: ${KayaDeviceCommands.maskUpiId(upiId)}", fontSize = 16.spAmount())
            Text("Amount: ₹${"%.2f".format(amount)}", fontSize = 18.spAmount(), fontWeight = FontWeight.Bold)
            Text(
                "Link/QR/UPI ID galat bhi ho sakta hai — app mein naam aur amount dobara mila lena. Koi bhi OTP/PIN mange to pehle ruk jao aur socho.",
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onConfirm, Modifier.fillMaxWidth()) {
                Text("Official Payment App Kholo")
            }
            OutlinedButton(onClick = onCancel, Modifier.fillMaxWidth()) {
                Text("Cancel — Kuch Mat Karo")
            }
        }
    }
}

private fun Int.spAmount() = this.sp
