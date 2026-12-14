package dev.attendanz.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import dev.attendanz.app.R
import dev.attendanz.app.net.BankDto
import dev.attendanz.app.net.TransferDto
import java.util.Locale

/** ₦300, or ₦300.50 if Novac ever asks for kobo. */
fun naira(amount: Double): String =
    "₦" + if (amount % 1.0 == 0.0) amount.toLong().toString() else String.format(Locale.UK, "%.2f", amount)

/** Whichever payment screen is open. */
@Composable
fun PayFlow(vm: PlanViewModel, returnUrl: String) {
    val context = LocalContext.current
    when (val paying = vm.paying) {
        is Paying.Page -> PaymentScreen(
            url = paying.url,
            returnUrl = returnUrl,
            onReturned = vm::returnedFromPage,
            onPaid = { vm.confirm(paying.reference) },
            onClose = vm::leaveCheckout,
        )
        is Paying.Transfer -> {
            BackHandler(onBack = vm::leaveCheckout)
            val saved = paying.saved
            TransferScreen(
                saved.transfer,
                millisLeft = saved.expiresAtMillis - ticking(1_000),
                busy = vm.busy,
                message = vm.message,
                testMode = vm.testMode,
                onPaid = { if (vm.testMode) vm.simulate(saved.reference) else vm.confirm(saved.reference) },
                onNewNumber = { vm.pay(saved.plan, PayWay.TRANSFER) },
                onBack = vm::leaveCheckout,
            )
        }
        is Paying.Ussd -> {
            val back = if (paying.dial == null) vm::leaveCheckout else vm::otherBank
            BackHandler(onBack = back)
            UssdScreen(
                banks = vm.banks,
                bank = paying.bank,
                dial = paying.dial,
                busy = vm.busy,
                message = vm.message,
                onBank = vm::chooseBank,
                onDial = { if (!openDialler(context, it)) vm.say("This phone has no dialler. Dial the code from another phone.") },
                testMode = vm.testMode,
                onPaid = { paying.reference?.let { if (vm.testMode) vm.simulate(it) else vm.confirm(it) } },
                onRetry = { vm.loadBanks() },
                onBack = back,
            )
        }
        Paying.Confirming -> {
            BackHandler {} // a few seconds; leaving would only hide the answer
            AppBackground {
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = App.colors.signal)
                    Text("Confirming your payment…", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        null -> Unit
    }
}

private fun openDialler(context: Context, code: String): Boolean = try {
    // The dialler opens with the code typed in; the student presses call. No permission needed.
    context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(code))))
    true
} catch (e: ActivityNotFoundException) {
    false
}

@Composable
fun TransferScreen(
    transfer: TransferDto,
    millisLeft: Long,
    busy: Boolean,
    message: String?,
    onPaid: () -> Unit,
    onNewNumber: () -> Unit,
    onBack: () -> Unit,
    testMode: Boolean = false,
) {
    val context = LocalContext.current
    var copied by remember(transfer.accountNumber) { mutableStateOf(false) }
    val expired = millisLeft <= 0
    Page("Bank transfer", onBack) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = App.colors.signal, trackColor = App.colors.sunken)
        if (testMode) TestModeNotice("Do not send money to this number.")
        Section("") {
            Mono("Send exactly", caps = true)
            Text(naira(transfer.amount), style = MaterialTheme.typography.displayMedium)
        }
        Section("") {
            Mono("To this account", caps = true)
            Text(transfer.accountNumber, style = MaterialTheme.typography.displaySmall.copy(letterSpacing = 2.sp), maxLines = 1)
            Text(transfer.bankName, style = MaterialTheme.typography.titleMedium)
            if (transfer.accountName.isNotBlank()) Hint(transfer.accountName)
            SecondaryButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Account number", transfer.accountNumber))
                    copied = true
                },
                enabled = !expired,
                icon = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
                modifier = Modifier.fillMaxWidth(),
            ) { ButtonLabel(if (copied) "Copied" else "Copy account number") }
        }
        if (expired) {
            Notice("This account number has expired. Do not send money to it.", NoticeKind.WARNING)
            SecondaryButton(onClick = onNewNumber, enabled = !busy, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Get a new number") }
        } else {
            Hint("Pay from your bank app, then come back. This number works once, for ${clockLeft(millisLeft)} more.")
        }
        PrimaryButton(onClick = onPaid, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            ButtonLabel(if (testMode) "Simulate payment" else "I have paid")
        }
        message?.let { Notice(it, NoticeKind.INFO) }
    }
}

@Composable
fun UssdScreen(
    banks: List<BankDto>?,
    bank: String?,
    dial: String?,
    busy: Boolean,
    message: String?,
    onBank: (BankDto) -> Unit,
    onDial: (String) -> Unit,
    onPaid: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    testMode: Boolean = false,
) {
    Page("USSD code", onBack, subtitle = bank) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = App.colors.signal, trackColor = App.colors.sunken)
        if (testMode) TestModeNotice("The code is not real: do not press call.")
        if (dial != null) {
            Section("") {
                Mono("Dial this on the phone with your bank number", caps = true)
                Text(dial, style = MaterialTheme.typography.displaySmall, maxLines = 2)
            }
            PrimaryButton(onClick = { onDial(dial) }, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Dial") }
            Hint("Follow your bank's steps, then come back.")
            SecondaryButton(onClick = onPaid, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                ButtonLabel(if (testMode) "Simulate payment" else "I have paid")
            }
        } else {
            Hint("Choose your bank. USSD needs no data.")
            if (!banks.isNullOrEmpty()) {
                GroupCard {
                    banks.forEachIndexed { i, b ->
                        if (i > 0) RowDivider()
                        ListRow(b.name, onClick = { if (!busy) onBank(b) })
                    }
                }
            } else if (!busy) {
                SecondaryButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Load the banks") }
            }
        }
        message?.let { Notice(it, NoticeKind.INFO) }
    }
}

/** Said plainly, so nobody takes a demo for a real payment or sends money to a test account. */
@Composable
private fun TestModeNotice(warning: String) {
    Notice("No real money moves. $warning", NoticeKind.WARNING, title = "Test mode.")
}
