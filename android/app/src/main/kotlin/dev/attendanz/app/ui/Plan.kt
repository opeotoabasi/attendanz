package dev.attendanz.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import dev.attendanz.app.AppContainer
import dev.attendanz.app.R
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.BankDto
import dev.attendanz.app.net.MyPlanDto
import dev.attendanz.app.net.PlanBody
import dev.attendanz.app.net.SavedTransfer
import dev.attendanz.app.net.api
import dev.attendanz.app.net.apiJson
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The student's plan (ADR 0030): free months, paid until when, or over. Transfer and USSD have
 * the app's own screens; card and wallets use Novac's page inside the app. Afterwards the server
 * is asked, and it asks Novac. The app never decides that something was paid.
 */
class PlanViewModel(private val c: AppContainer) : ActionViewModel() {
    var plan by mutableStateOf<MyPlanDto?>(null)
        private set
    var sheetOpen by mutableStateOf(false)

    /** The payment started last, until we know how it ended. */
    private var pending: String? = null

    /** The screen open while the student pays, if any. */
    var paying by mutableStateOf<Paying?>(null)
        private set

    /**
     * In test mode the transfer and USSD screens wait for "Simulate payment", so a demo moves
     * at the speed of whoever is showing it.
     */
    val testMode: Boolean get() = plan?.testMode == true

    /** Banks that can pay by USSD; null until fetched. */
    var banks by mutableStateOf<List<BankDto>?>(null)
        private set

    /** Set once a payment is confirmed: the date it now runs to, shown on Today. */
    var justPaid by mutableStateOf<String?>(null)
        private set

    /** Asks our server now and then whether the open payment has been confirmed. */
    private var watching: Job? = null

    init {
        load()
        viewModelScope.launch { c.paymentReturned.drop(1).collect { checkPending() } }
        viewModelScope.launch { restoreTransfer() }
    }

    /** Android may close the app while the student is in their bank app: show the number again. */
    private suspend fun restoreTransfer() {
        val saved = c.store.transfer()?.let { runCatching { apiJson.decodeFromString<SavedTransfer>(it) }.getOrNull() } ?: return
        if (saved.expiresAtMillis <= System.currentTimeMillis()) return c.store.setTransfer(null).let {}
        pending = saved.reference
        paying = Paying.Transfer(saved)
        watch(saved.reference)
    }

    fun load() = viewModelScope.launch {
        try {
            plan = api { c.api.myPlan() }
        } catch (e: ApiException) {
            // Offline: keep what is shown.
        }
    }

    fun open() {
        message = null
        sheetOpen = true
        load()
    }

    fun pay(planId: String, way: PayWay) {
        message = null
        when (way) {
            PayWay.PAGE -> act {
                val started = api { c.api.startPayment(PlanBody(planId)) }
                val url = started.checkoutUrl ?: return@act
                pending = started.reference
                sheetOpen = false
                paying = Paying.Page(started.reference, url)
                watch(started.reference)
            }
            PayWay.TRANSFER -> act {
                val started = api { c.api.startPayment(PlanBody(planId, "transfer")) }
                val account = started.transfer ?: return@act
                val saved = SavedTransfer(started.reference, planId, account, System.currentTimeMillis() + account.expiresInMinutes * 60_000L)
                c.store.setTransfer(apiJson.encodeToString(saved))
                pending = started.reference
                sheetOpen = false
                paying = Paying.Transfer(saved)
                if (!testMode) watch(started.reference)
            }
            PayWay.USSD -> {
                sheetOpen = false
                paying = Paying.Ussd(planId)
                loadBanks()
            }
        }
    }

    fun loadBanks() = act { banks = api { c.api.ussdBanks() } }

    fun chooseBank(bank: BankDto) = act {
        val ussd = paying as? Paying.Ussd ?: return@act
        val started = api { c.api.startPayment(PlanBody(ussd.plan, "ussd", bank.code)) }
        val dial = started.dial ?: return@act
        pending = started.reference
        paying = ussd.copy(reference = started.reference, bank = bank.name, dial = dial)
        if (!testMode) watch(started.reference)
    }

    /** Back to the list of banks. */
    fun otherBank() {
        message = null
        paying = (paying as? Paying.Ussd)?.let { Paying.Ussd(it.plan) }
    }

    fun say(text: String) {
        message = text
    }

    /** The person closed the payment screen. */
    fun leaveCheckout() {
        message = null
        close()
        sheetOpen = true
        checkPending()
    }

    /**
     * Novac's page finished and sent the student back. The payment has been submitted, so the
     * server may ask Novac.
     */
    fun returnedFromPage() {
        (paying as? Paying.Page)?.let { confirmNow(it.reference) }
    }

    /** "Simulate payment" in test mode: Novac's test mode pays it when asked. */
    fun simulate(reference: String) = confirmNow(reference)

    /** Ask until there is an answer; it can take a few seconds. */
    private fun confirmNow(reference: String) {
        watching?.cancel()
        message = null
        paying = Paying.Confirming
        watching = viewModelScope.launch {
            repeat(CONFIRM_TRIES) {
                val status = try {
                    api { c.api.checkPayment(reference) }.status
                } catch (e: ApiException) {
                    null
                }
                if (settle(status)) return@launch
                delay(3_000)
            }
            paying = null
            c.store.setTransfer(null)
            sheetOpen = true
            message = "Your payment is still being confirmed. It shows here once it is."
            load()
        }
    }

    private fun close() {
        watching?.cancel()
        paying = null
        viewModelScope.launch { c.store.setTransfer(null) }
    }

    /**
     * While a payment screen is open: has the server heard from Novac? This only reads what the
     * server knows, so it is safe before the student has paid.
     */
    private fun watch(reference: String) {
        watching?.cancel()
        watching = viewModelScope.launch {
            repeat(WATCH_TRIES) {
                delay(4_000)
                val status = try {
                    api { c.api.payment(reference) }.status
                } catch (e: ApiException) {
                    null
                }
                if (settle(status)) return@launch
            }
        }
    }

    /** True once [status] is final: paid goes home with the news, failed back to the plans. */
    private suspend fun settle(status: String?): Boolean = when (status) {
        "successful" -> {
            pending = null
            message = null
            sheetOpen = false
            paying = null
            c.store.setTransfer(null)
            try {
                plan = api { c.api.myPlan() }
            } catch (e: ApiException) {
                // Paid either way; the date shows next time.
            }
            justPaid = planDate(plan?.accessUntil)
            true
        }
        "failed", "abandoned", "reversed", "mismatch" -> {
            pending = null
            paying = null
            c.store.setTransfer(null)
            message = NOT_PAID
            sheetOpen = true
            true
        }
        else -> false
    }

    fun seenPaid() {
        justPaid = null
    }

    /** Back in the app: does the server know yet? This does not make it ask Novac. */
    fun checkPending() {
        val ref = pending ?: return
        // Coming back from the dialler must not finish a demo before the button is tapped.
        if (testMode && (paying is Paying.Transfer || paying is Paying.Ussd)) return
        viewModelScope.launch {
            val status = try {
                api { c.api.payment(ref) }.status
            } catch (e: ApiException) {
                null
            }
            if (!settle(status)) load()
        }
    }

    /** "I have paid": only now is it safe for the server to ask Novac. */
    fun confirm(reference: String) = act {
        val status = api { c.api.checkPayment(reference) }.status
        if (!settle(status)) {
            message = "We cannot see your payment yet. If you have sent money, try again in a few minutes."
            plan = api { c.api.myPlan() }
        }
    }
}

private const val CONFIRM_TRIES = 12
private const val WATCH_TRIES = 300 // every 4 s: twenty minutes, as long as an account number lasts

/** The ways to pay, as the plan sheet offers them. */
enum class PayWay { TRANSFER, USSD, PAGE }

/** The screen open while the student pays. */
sealed interface Paying {
    /** Novac's own page: card, OPay, PalmPay. */
    data class Page(val reference: String, val url: String) : Paying

    data class Transfer(val saved: SavedTransfer) : Paying

    /** Back from Novac's page, waiting for the answer. */
    data object Confirming : Paying

    /** First the list of banks; then, once [dial] is known, the code. */
    data class Ussd(val plan: String, val reference: String? = null, val bank: String? = null, val dial: String? = null) : Paying
}

private const val NOT_PAID = "The payment did not go through. Nothing was taken for Attendanz."

private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

fun planDate(iso: String?): String = iso?.let { OffsetDateTime.parse(it).atZoneSameInstant(LAGOS).format(day) } ?: ""

/** Shown on Today when a payment comes through. */
@Composable
fun PaidDialog(until: String, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        icon = { IconBadge(R.drawable.ic_check, tint = App.colors.present, background = App.colors.presentTint, size = 64.dp) },
        title = { Text("Payment received") },
        text = { Text(if (until.isBlank()) "Thank you. You can keep checking in." else "Thank you. Attendanz is yours until $until.") },
        containerColor = App.colors.surface,
        confirmButton = { PrimaryButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Done") } },
    )
}

/** On Today, in one line: how long the free months last, or that they are over. */
@Composable
fun PlanBanner(plan: MyPlanDto?, onOpen: () -> Unit) {
    if (plan == null) return
    val c = App.colors
    val days = plan.daysLeft ?: 0
    val soon = days <= 14
    when {
        plan.state == "expired" -> PlanLine("Free months are over", "Pay", R.drawable.ic_warning, c.review, onOpen)
        plan.state == "trial" -> PlanLine(
            if (days == 0) "Free until today" else if (days == 1) "Free for 1 more day" else "Free for $days more days",
            if (soon) "Pay now" else "See plans",
            R.drawable.ic_clock,
            if (soon) c.signal else c.hairline,
            onOpen,
        )
        plan.state == "paid" && soon -> PlanLine("Paid until ${planDate(plan.accessUntil)}", "Renew", R.drawable.ic_clock, c.signal, onOpen)
    }
}

@Composable
private fun PlanLine(title: String, action: String, icon: Int, edge: Color, onOpen: () -> Unit) {
    GroupCard(border = edge) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(18.dp), tint = App.colors.inkSoft)
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            QuietButton(onClick = onOpen) { ButtonLabel(action) }
        }
    }
}

/** In Settings: where the plan and receipts are. Reps never see it. */
@Composable
fun PlanRow(plan: MyPlanDto?, onOpen: () -> Unit) {
    if (plan == null || plan.state == "free") return
    GroupLabel("Your plan")
    GroupCard {
        ListRow(
            title = when (plan.state) {
                "paid" -> "Paid until ${planDate(plan.accessUntil)}"
                "trial" -> "Free until ${planDate(plan.accessUntil)}"
                else -> "Not paid"
            },
            subtitle = "Plans and receipts",
            leading = { IconBadge(R.drawable.ic_document) },
            onClick = onOpen,
        )
    }
}

/** The sheet behind the banner: the two plans, Pay, and past payments. */
@Composable
fun PlanSheet(
    plan: MyPlanDto?,
    busy: Boolean,
    message: String?,
    onPay: (String, PayWay) -> Unit,
    onDone: () -> Unit,
    onPaid: (String) -> Unit = {},
) {
    var chosen by rememberSaveable { mutableStateOf("year") }
    val c = App.colors
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(if (plan?.state == "paid") "Your plan" else "Keep checking in", style = PageTitle)
        when (plan?.state) {
            "paid" -> StatusPill("Paid until ${planDate(plan.accessUntil)}", Status.PRESENT)
            "trial" -> Hint("Free until ${planDate(plan.accessUntil)}. Paying now adds on after that.")
            "expired" -> Hint("Your free months are over. Your class rep can still mark you present.")
        }
        val plans = plan?.plans.orEmpty()
        plans.forEach { p ->
            val selected = chosen == p.id
            Surface(
                onClick = { chosen = p.id },
                shape = MaterialTheme.shapes.medium,
                color = if (selected) c.signalTint else c.surface,
                border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) c.signal else c.hairline),
            ) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.label, style = MaterialTheme.typography.titleMedium)
                        if (p.id == "year") Hint("Save ₦100 on two half-years")
                    }
                    Text("₦${p.amount}", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
        val price = plans.firstOrNull { it.id == chosen }?.amount
        if (plan?.canPay == true && price != null) {
            PrimaryButton(onClick = { onPay(chosen, PayWay.TRANSFER) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                ButtonLabel(if (busy) "Opening…" else "Pay ₦$price by transfer")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(onClick = { onPay(chosen, PayWay.USSD) }, enabled = !busy, modifier = Modifier.weight(1f)) { ButtonLabel("USSD code") }
                SecondaryButton(onClick = { onPay(chosen, PayWay.PAGE) }, enabled = !busy, modifier = Modifier.weight(1f)) { ButtonLabel("Card or wallet") }
            }
            Hint("Payments are handled by Novac, which receives your name and email. Attendanz never sees your card.")
        } else if (plan != null) {
            Hint("Paying opens soon.")
        }
        plan?.unfinished?.let { reference ->
            SecondaryButton(onClick = { onPaid(reference) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { ButtonLabel("I have paid") }
            Hint("Tap it only after you finish paying.")
        }
        message?.let { Notice(it, NoticeKind.INFO) }
        val receipts = plan?.payments.orEmpty()
        if (receipts.isNotEmpty()) {
            GroupLabel("Payments")
            GroupCard {
                receipts.forEachIndexed { i, r ->
                    if (i > 0) RowDivider()
                    ListRow(
                        title = "₦${r.amount} · ${plans.firstOrNull { it.id == r.plan }?.label ?: r.plan}",
                        subtitle = planDate(r.createdAt) + "  ·  " + r.reference,
                        trailing = {
                            if (r.status == "successful") StatusPill("Paid", Status.PRESENT) else StatusPill("Reversed", Status.REFUSED)
                        },
                    )
                }
            }
        }
        QuietButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Done") }
    }
}
