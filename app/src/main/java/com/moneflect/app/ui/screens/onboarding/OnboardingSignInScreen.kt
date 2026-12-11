package com.moneflect.app.ui.screens.onboarding

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.OAuthCredential
import com.google.firebase.auth.OAuthProvider
import com.moneflect.app.ui.theme.MoneflectThemeTokens

private const val GMAIL_READONLY_SCOPE = "https://www.googleapis.com/auth/gmail.readonly"

@Composable
fun OnboardingSignInScreen(
    isScanning: Boolean,
    onGmailTokenReceived: (String) -> Unit,
    onGoogleIdTokenReceived: (String?) -> Unit,
    onAllowAllAndScanNow: () -> Unit,
    onContinueOffline: () -> Unit,
    onTargetCountsSelected: (bankAccounts: Int, creditCards: Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var signedInEmail by remember {
        mutableStateOf(FirebaseAuth.getInstance().currentUser?.email)
    }
    var includeGmailAlerts by remember { mutableStateOf(true) }
    var expectedBankAccounts by remember { mutableStateOf(2) }
    var expectedCreditCards by remember { mutableStateOf(1) }
    var isSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    var hasSmsPermission by remember {
        mutableStateOf(isPermissionGranted(context, Manifest.permission.READ_SMS))
    }
    var hasNotificationsPermission by remember {
        mutableStateOf(isNotificationsPermissionGranted(context))
    }
    var hasNotificationAccess by remember {
        mutableStateOf(isNotificationAccessGranted(context))
    }

    val refreshPermissions = {
        hasSmsPermission = isPermissionGranted(context, Manifest.permission.READ_SMS)
        hasNotificationsPermission = isNotificationsPermissionGranted(context)
        hasNotificationAccess = isNotificationAccessGranted(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasSmsPermission = granted || isPermissionGranted(context, Manifest.permission.READ_SMS)
    }

    val notificationsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasNotificationsPermission = granted || isNotificationsPermissionGranted(context)
    }

    val sequentialPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshPermissions()
        onAllowAllAndScanNow()
    }

    val launchGoogleSignIn: () -> Unit = {
        authError = null
        val activity = context.findActivity()
        if (activity == null) {
            authError = "Unable to launch Google sign-in from this screen."
        } else {
            isSigningIn = true
            val builder = OAuthProvider.newBuilder("google.com")
            if (includeGmailAlerts) {
                builder.setScopes(listOf(GMAIL_READONLY_SCOPE))
            }
            FirebaseAuth.getInstance()
                .startActivityForSignInWithProvider(activity, builder.build())
                .addOnSuccessListener { authResult ->
                    isSigningIn = false
                    signedInEmail = authResult.user?.email
                        ?: FirebaseAuth.getInstance().currentUser?.email
                    val credential = authResult.credential as? OAuthCredential
                    val accessToken = credential?.accessToken
                    if (!accessToken.isNullOrBlank()) {
                        onGmailTokenReceived(accessToken)
                    }
                    onGoogleIdTokenReceived(credential?.idToken)
                }
                .addOnFailureListener { err ->
                    isSigningIn = false
                    authError = formatGoogleSignInError(err, "Google sign-in failed.")
                }
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Moneflect",
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Your money stays encrypted on your phone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MoneflectThemeTokens.extendedColors.mutedText,
                    )
                }

                // Google Account card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MoneflectThemeTokens.extendedColors.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Google Account",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        if (!signedInEmail.isNullOrBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = signedInEmail.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "Connected",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MoneflectThemeTokens.extendedColors.income,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Include Gmail bank alerts",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(
                                    checked = includeGmailAlerts,
                                    onCheckedChange = { includeGmailAlerts = it },
                                    enabled = !isSigningIn && !isScanning,
                                )
                            }

                            OutlinedButton(
                                onClick = launchGoogleSignIn,
                                enabled = !isSigningIn && !isScanning,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (isSigningIn) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Text(text = "Sign in with Google")
                                }
                            }
                        }

                        if (!authError.isNullOrBlank()) {
                            Text(
                                text = authError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                // Permissions card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MoneflectThemeTokens.extendedColors.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            text = "Permissions",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        PermissionRow(
                            title = "Phone Messages (SMS)",
                            subtitle = "Scan bank SMS & auto-add accounts",
                            isAllowed = hasSmsPermission,
                            enabled = !isScanning,
                            onAllowClick = {
                                smsPermissionLauncher.launch(Manifest.permission.READ_SMS)
                            },
                        )

                        HorizontalDivider(color = MoneflectThemeTokens.extendedColors.divider)

                        PermissionRow(
                            title = "Notifications",
                            subtitle = "Alert you on new expenses",
                            isAllowed = hasNotificationsPermission,
                            enabled = !isScanning,
                            onAllowClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationsPermissionLauncher.launch(
                                        Manifest.permission.POST_NOTIFICATIONS,
                                    )
                                }
                            },
                        )

                        HorizontalDivider(color = MoneflectThemeTokens.extendedColors.divider)

                        PermissionRow(
                            title = "Notification Access",
                            subtitle = "Read live banking & UPI alerts",
                            isAllowed = hasNotificationAccess,
                            enabled = !isScanning,
                            onAllowClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                                    )
                                }
                            },
                        )
                    }
                }

                // Scan scope card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MoneflectThemeTokens.extendedColors.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Scan Scope",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        CountStepperRow(
                            label = "Bank Accounts",
                            value = expectedBankAccounts,
                            minValue = 1,
                            maxValue = 8,
                            enabled = !isScanning,
                            onValueChange = {
                                expectedBankAccounts = it
                                onTargetCountsSelected(expectedBankAccounts, expectedCreditCards)
                            },
                        )
                        HorizontalDivider(color = MoneflectThemeTokens.extendedColors.divider)
                        CountStepperRow(
                            label = "Credit Cards",
                            value = expectedCreditCards,
                            minValue = 0,
                            maxValue = 8,
                            enabled = !isScanning,
                            onValueChange = {
                                expectedCreditCards = it
                                onTargetCountsSelected(expectedBankAccounts, expectedCreditCards)
                            },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Button(
                    onClick = {
                        val missing = buildList {
                            if (!isPermissionGranted(context, Manifest.permission.READ_SMS)) {
                                add(Manifest.permission.READ_SMS)
                            }
                            if (
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !isNotificationsPermissionGranted(context)
                            ) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        if (missing.isNotEmpty()) {
                            sequentialPermissionsLauncher.launch(missing.toTypedArray())
                        } else {
                            onAllowAllAndScanNow()
                        }
                    },
                    enabled = !isScanning && !isSigningIn,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(text = "Allow All & Scan Now")
                    }
                }

                TextButton(
                    onClick = onContinueOffline,
                    enabled = !isScanning,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Continue Offline",
                        color = MoneflectThemeTokens.extendedColors.mutedText,
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    isAllowed: Boolean,
    enabled: Boolean,
    onAllowClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MoneflectThemeTokens.extendedColors.mutedText,
            )
        }

        if (isAllowed) {
            Text(
                text = "Allowed",
                style = MaterialTheme.typography.labelMedium,
                color = MoneflectThemeTokens.extendedColors.income,
                fontWeight = FontWeight.Medium,
            )
        } else {
            FilledTonalButton(
                onClick = onAllowClick,
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = "Allow")
            }
        }
    }
}

private fun isPermissionGranted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun isNotificationsPermissionGranted(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        isPermissionGranted(context, Manifest.permission.POST_NOTIFICATIONS)
    } else {
        true
    }

private fun isNotificationAccessGranted(context: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun formatGoogleSignInError(err: Throwable, fallback: String): String {
    val raw = err.message.orEmpty()
    return if (raw.contains("CONFIGURATION_NOT_FOUND", ignoreCase = true)) {
        "Google Sign-In is not configured in Firebase Authentication yet."
    } else {
        raw.ifBlank { fallback }
    }
}

@Composable
private fun CountStepperRow(
    label: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    enabled: Boolean,
    onValueChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { if (value > minValue) onValueChange(value - 1) },
                enabled = enabled && value > minValue,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("-")
            }
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            OutlinedButton(
                onClick = { if (value < maxValue) onValueChange(value + 1) },
                enabled = enabled && value < maxValue,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("+")
            }
        }
    }
}
