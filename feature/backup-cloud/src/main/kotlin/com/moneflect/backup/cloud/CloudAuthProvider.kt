package com.moneflect.backup.cloud

import com.google.firebase.auth.FirebaseAuth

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

    override suspend fun disconnectAndRevoke(): Result<Unit> = runCatching {
        onRevokeGoogleAccess()
        firebaseAuthProvider().signOut()
    }
}
