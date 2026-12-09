package com.moneflect.backup.crypto

/**
 * Base exception for all local backup encryption, key management, verification, and restore errors.
 *
 * Security rule: exception messages MUST NEVER contain plaintext recovery secrets, DEKs,
 * financial amounts, account numbers, or raw message content.
 */
sealed class BackupCryptoException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Thrown when a user-supplied recovery secret fails validation or cannot unwrap the backup DEK. */
class InvalidRecoverySecretException(
    message: String,
    cause: Throwable? = null,
) : BackupCryptoException(message, cause)

/** Thrown when device-keystore wrapping/unwrapping or key bundle operations fail. */
class KeyManagementException(
    message: String,
    cause: Throwable? = null,
) : BackupCryptoException(message, cause)

/** Thrown when creating a consistent database snapshot or checking snapshot integrity fails. */
class SnapshotException(
    message: String,
    cause: Throwable? = null,
) : BackupCryptoException(message, cause)

/** Thrown when encrypting or compressing a backup fails. */
class BackupEncryptionException(
    message: String,
    cause: Throwable? = null,
) : BackupCryptoException(message, cause)

/** Thrown when pre-flight verification (size, SHA-256, header, AEAD tag, schema, integrity) fails. */
class BackupVerificationException(
    message: String,
    cause: Throwable? = null,
) : BackupCryptoException(message, cause)

/** Thrown when atomic database replacement or post-restore migration fails. */
class RestoreException(
    message: String,
    val rolledBack: Boolean = false,
    cause: Throwable? = null,
) : BackupCryptoException(message, cause)

/** Thrown when database writes are attempted while the database is halted due to corruption. */
class DatabaseCorruptedException(
    message: String,
    cause: Throwable? = null,
) : BackupCryptoException(message, cause)
