package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.auth.AuthScreen
import com.example.auth.AuthStatus
import com.example.auth.AuthViewModel
import com.example.security.configureAppCheck
import com.example.ui.chat.ChatWorkspaceRoute
import com.example.ui.theme.LuminaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure App Check with launch intent BEFORE setContent, ViewModels, or Firebase calls
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            LuminaTheme {
                AppContent()
            }
        }
    }
}

@Composable
fun AppContent(
    authViewModel: AuthViewModel = viewModel()
) {
    val authUiState by authViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    when (val status = authUiState.status) {
        is AuthStatus.Checking,
        is AuthStatus.Unauthenticated -> {
            AuthScreen(
                uiState = authUiState,
                onAttemptAutoSignIn = { credentialManager ->
                    authViewModel.attemptAutoSignIn(context, credentialManager)
                },
                onGoogleSignInClick = { credentialManager ->
                    authViewModel.signInWithGoogle(context, credentialManager)
                },
                onDismissError = authViewModel::clearError
            )
        }

        is AuthStatus.Authenticated -> {
            val user = status.user
            key(user.uid) {
                ChatWorkspaceRoute(
                    currentUserId = user.uid,
                    userEmail = user.email,
                    userDisplayName = user.displayName,
                    onSignOut = { credentialManager ->
                        authViewModel.signOut(credentialManager)
                    }
                )
            }
        }
    }
}
