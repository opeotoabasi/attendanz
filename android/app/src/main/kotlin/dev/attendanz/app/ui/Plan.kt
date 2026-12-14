package dev.attendanz.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import dev.attendanz.app.net.MyPlanDto
import dev.attendanz.app.net.PlanBody
import dev.attendanz.app.net.StartPaymentDto
import dev.attendanz.app.net.api
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The student's plan (ADR 0030): free months, paid until when, or over. Paying happens on
 * Novac's own page, shown inside the app; afterwards the server is asked, and it asks Novac. The app never decides
 * that something was paid.
 */
class PlanViewModel(private val c: AppContainer) : ActionViewModel() {
    var plan by mutableStateOf<MyPlanDto?>(null)
        private set
    var sheetOpen by mutableStateOf(false)

    /** The payment started last, until we know how it ended. */
    private var pending: String? = null

    /** Novac's page to show inside the app, while the student is paying. */
    var checkout by mutableStateOf<StartPaymentDto?>(null)
        private set

    init {
        load()
        viewModelScope.launch { c.paymentReturned.drop(1).collect { checkPending() } }
    }

    fun load() = viewModelScope.launch {
        try {
            plan = api { c.api.myPlan() }
        } catch (e: dev.attendanz.app.net.ApiException) {
            // Offline: keep what is shown.
        }
    }

    fun open() {
        message = null
        sheetOpen = true
        load()
    }

    fun pay(planId: String) = act {
        val started = api { c.api.startPayment(PlanBody(planId)) }
        pending = started.reference
        sheetOpen = false
        checkout = started
    }

    /** The payment page is done with (Novac sent the student back, or they closed it). */
    fun leaveCheckout() {
        checkout = null
        sheetOpen = true
        checkPending()
    }

    /** "I have paid" on the payment page. */
    fun paidFromCheckout() {
        val reference = checkout?.reference ?: return
        checkout = null
        sheetOpen = true
        confirm(reference)
    }

    /** Back in the app: does the server know yet? This does not make it ask Novac. */
    fun checkPending() {
        val ref = pending ?: return
        viewModelScope.launch {
            val status = try {
                api { c.api.payment(ref) }.status
            } catch (e: dev.attendanz.app.net.ApiException) {
                null
            }
            when (status) {
                "successful" -> {
                    pending = null
                    message = null
                    sheetOpen = true
                }
                "failed", "abandoned", "reversed", "mismatch" -> {
                    pending = null
                    message = NOT_PAID
                }
            }
            load()
        }
    }

    /** "I have paid": only now is it safe for the server to ask Novac. */
    fun confirm(reference: String) = act {
        val status = api { c.api.checkPayment(reference) }.status
        message = when (status) {
            "successful" -> null
            "failed", "abandoned", "reversed", "mismatch" -> NOT_PAID
            else -> "We cannot see your payment yet. If you did not finish paying, tap Pay to start again."
        }
        if (status == "successful") pending = null
        plan = api { c.api.myPlan() }
    }
}

private const val NOT_PAID = "The payment did not go through. Nothing was taken for Attendanz."

private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

fun planDate(iso: String?): String = iso?.let { OffsetDateTime.parse(it).atZoneSameInstant(LAGOS).format(day) } ?: ""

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
    onPay: (String) -> Unit,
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
            PrimaryButton(onClick = { onPay(chosen) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                ButtonLabel(if (busy) "Opening…" else "Pay ₦$price")
            }
            Hint("You pay on Novac's secure page by card, transfer, USSD, OPay or PalmPay. Novac receives your name and email. Attendanz never sees your card.")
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
