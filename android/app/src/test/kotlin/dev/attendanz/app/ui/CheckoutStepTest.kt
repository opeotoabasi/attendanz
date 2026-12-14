package dev.attendanz.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which links the in-app payment page follows (ADR 0030). */
class CheckoutStepTest {
    private val back = "https://api.example.test/payments/return"

    private fun step(url: String) = checkoutStep(url, back)

    @Test
    fun paymentAndBankPagesAreShown() {
        assertEquals(CheckoutStep.PAGE, step("https://checkout.novacpayment.com/pay/payments?reference=ATZ1"))
        assertEquals(CheckoutStep.PAGE, step("https://3ds.somebank.example/verify"))
        // Another site with the same path is just a page, not our return address.
        assertEquals(CheckoutStep.PAGE, step("https://api.example.test.evil.example/payments/return"))
    }

    @Test
    fun comingBackIsRecognised() {
        assertEquals(CheckoutStep.RETURN, step("$back?reference=ATZ1&status=successful"))
        assertEquals(CheckoutStep.DONE, step("intent://paid#Intent;scheme=attendanz;package=dev.attendanz.app.debug;end"))
        assertEquals(CheckoutStep.DONE, step("attendanz://paid"))
    }

    @Test
    fun walletAndDiallerLinksLeaveAndUnsafeOnesAreRefused() {
        assertEquals(CheckoutStep.OTHER_APP, step("tel:*737*1%23"))
        assertEquals(CheckoutStep.OTHER_APP, step("opay://pay?order=1"))
        assertEquals(CheckoutStep.OTHER_APP, step("intent://pay#Intent;scheme=opay;end"))
        assertEquals(CheckoutStep.BLOCKED, step("http://checkout.novacpayment.com/"))
        assertEquals(CheckoutStep.BLOCKED, step("file:///data/data/x"))
        assertEquals(CheckoutStep.BLOCKED, step("javascript:alert(1)"))
    }
}
