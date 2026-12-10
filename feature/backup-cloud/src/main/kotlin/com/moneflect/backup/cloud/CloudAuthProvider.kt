package com.moneflect.backup.cloud

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

data class CloudUser(
    val uid: String,
    val email: String? = null,
    val displayName: String? = null,
)

/**
 * Abstraction over Firebase Auth (Google Sign-In) for per-user cloud backup ownership
 * and disconnect/revoke flows.
 */
interface CloudAuthProvider {
    fun currentUser(): CloudUser?

    fun requireUserId(): String {
        return currentUser()?.uid
            ?: throw IllegalStateException("Cloud backup requires an authenticated user.")
    }

    suspend fun signInWithGoogleIdToken(idToken: String): Result<CloudUser> =
        Result.failure(UnsupportedOperationException("Google sign-in is not supported by this provider."))

    suspend fun disconnectAndRevoke(): Result<Unit>
}

class FirebaseCloudAuthProvider(
    private val firebaseAuthProvider: () -> FirebaseAuth = { FirebaseAuth.getInstance() },
    private val onRevokeGoogleAccess: suspend () -> Unit = {},
) : CloudAuthProvider {

    override fun currentUser(): CloudUser? {
        val user = firebaseAuthProvider().currentUser ?: return null
        return CloudUser(
            uid = user.uid,
            email = user.email,
            displayName = user.displayName,
        )
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): Result<CloudUser> {
        return try {
            require(idToken.isNotBlank()) { "Google ID token must not be blank." }
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            val authResult = firebaseAuthProvider().signInWithCredential(credential).await()
            val user = authResult.user ?: firebaseAuthProvider().currentUser
                ?: throw IllegalStateException("Firebase sign-in succeeded without a user.")
            Result.success(
                CloudUser(
                    uid = user.uid,
                    email = user.email,
                    displayName = user.displayName,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun disconnectAndRevoke(): Result<Unit> = runCatching {
        onRevokeGoogleAccess()
        firebaseAuthProvider().signOut()
    }
}
