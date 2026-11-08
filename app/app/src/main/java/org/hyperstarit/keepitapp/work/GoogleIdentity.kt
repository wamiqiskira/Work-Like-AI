package org.hyperstarit.keepitapp.work

import android.app.Activity
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/** Android identity UI; only the verified backend response establishes app identity. */
suspend fun signInWithGoogle(activity: Activity, client: PlanningClient) {
    val config = client.loadConfig()
    if (config.googleClientId.isBlank()) throw CloudProblem("auth_unconfigured", "Google sign-in is being set up for this workspace.")
    val nonce = client.challenge()
    val option = GetSignInWithGoogleOption.Builder(config.googleClientId).setNonce(nonce).build()
    val result = CredentialManager.create(activity).getCredential(
        context = activity,
        request = GetCredentialRequest.Builder().addCredentialOption(option).build(),
    )
    val credential = result.credential as? CustomCredential
        ?: throw CloudProblem("invalid_identity", "Please choose a Google account.")
    if (credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) throw CloudProblem("invalid_identity", "Please choose a Google account.")
    client.signIn(GoogleIdTokenCredential.createFrom(credential.data).idToken, nonce)
}
