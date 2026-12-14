package dev.attendanz.app.auth

import dev.attendanz.app.data.Store
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.AttendanzApi
import dev.attendanz.app.net.ConsentBody
import dev.attendanz.app.net.DemoStartBody
import dev.attendanz.app.net.EmailBody
import dev.attendanz.app.net.JoinBody
import dev.attendanz.app.net.MeDto
import dev.attendanz.app.net.NameBody
import dev.attendanz.app.net.Tokens
import dev.attendanz.app.net.VerifyCodeBody
import dev.attendanz.app.net.api
import dev.attendanz.app.net.apiJson
import dev.attendanz.app.net.errorMessage

sealed interface VerifyOutcome {
    data class SignedIn(val me: MeDto) : VerifyOutcome

    /** First sign-in: the student must agree to the data notice first (HTTP 428). */
    data object ConsentRequired : VerifyOutcome
}

/** Sign-in with a one-time code sent to the school email (ADR 0002). */
class AuthRepository(
    private val api: AttendanzApi,
    private val tokens: Tokens,
    private val store: Store,
    /** Runs first, while the server still knows this phone. */
    private val onSigningOut: suspend () -> Unit = {},
    /** Clears what else is stored for the account (prepared sessions, ADR 0018). */
    private val onSignOut: suspend () -> Unit = {},
) {
    /** Sign up with no school email; the account waits for the class rep (ADR 0027). */
    suspend fun join(email: String, code: String, name: String, matricNo: String, photo: ByteArray): MeDto {
        val body = JoinBody(
            email.trim().lowercase(), code.trim(), consent = true, name = name.trim(), matricNo = matricNo.trim(),
            photo = java.util.Base64.getEncoder().encodeToString(photo),
        )
        val r = api { api.join(body) }
        val tokensBody = r.body()
        if (!r.isSuccessful || tokensBody == null) throw ApiException(r.code(), r.errorMessage())
        tokens.set(tokensBody)
        return refreshProfile()
    }

    suspend fun requestCode(email: String, noSchoolEmail: Boolean = false) {
        val r = api { api.requestCode(EmailBody(email.trim().lowercase(), noSchoolEmail)) }
        if (!r.isSuccessful) throw ApiException(r.code(), r.errorMessage())
        // A join request needs the form too, which is not kept: only sign-in is remembered.
        store.setCodeAskedFor(email.trim().lowercase().takeUnless { noSchoolEmail }, System.currentTimeMillis())
    }

    /** A code for the demo class (ADR 0031): for people with no school email. */
    suspend fun demoRequestCode(email: String) {
        val r = api { api.demoRequestCode(EmailBody(email.trim().lowercase())) }
        if (!r.isSuccessful) throw ApiException(r.code(), r.errorMessage())
    }

    /** Sign in to a new demo class, or to the place held for this address in one. */
    suspend fun demoStart(email: String, code: String, name: String): MeDto {
        val r = api { api.demoStart(DemoStartBody(email.trim().lowercase(), code.trim(), name.trim(), consent = true)) }
        val body = r.body()
        if (!r.isSuccessful || body == null) throw ApiException(r.code(), r.errorMessage())
        tokens.set(body)
        store.setCodeAskedFor(null, 0)
        return refreshProfile()
    }

    /** The address this phone asked a code for, if that was in the last few minutes. */
    suspend fun codeAskedFor(): String? = store.codeAskedFor(System.currentTimeMillis())

    suspend fun verify(email: String, code: String, consent: Boolean): VerifyOutcome {
        val r = api { api.verifyCode(VerifyCodeBody(email.trim().lowercase(), code.trim(), consent)) }
        if (r.code() == 428) return VerifyOutcome.ConsentRequired
        val body = r.body()
        if (!r.isSuccessful || body == null) throw ApiException(r.code(), r.errorMessage())
        tokens.set(body)
        store.setCodeAskedFor(null, 0)
        return VerifyOutcome.SignedIn(refreshProfile())
    }

    suspend fun refreshProfile(): MeDto {
        val me = api { api.me() }
        store.setProfileJson(apiJson.encodeToString(MeDto.serializer(), me))
        return me
    }

    /** The name is first suggested from the school email; the person can change it. */
    suspend fun rename(name: String): MeDto {
        val me = api { api.updateMe(NameBody(name.trim())) }
        store.setProfileJson(apiJson.encodeToString(MeDto.serializer(), me))
        return me
    }

    /** Agree to the current consent text, shown after it changed (ADR 0019). */
    suspend fun giveConsent(policyVersion: String): MeDto {
        val me = api { api.giveConsent(ConsentBody(accept = true, policyVersion = policyVersion)) }
        store.setProfileJson(apiJson.encodeToString(MeDto.serializer(), me))
        return me
    }

    suspend fun cachedProfile(): MeDto? =
        store.profileJson()?.let { runCatching { apiJson.decodeFromString(MeDto.serializer(), it) }.getOrNull() }

    suspend fun signOut() {
        onSigningOut()
        tokens.clear()
        store.clearAccount()
        onSignOut()
    }
}
