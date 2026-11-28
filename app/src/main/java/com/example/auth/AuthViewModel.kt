package com.example.auth

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed interface AuthStatus {
    data object Checking : AuthStatus
    data object Unauthenticated : AuthStatus
    data class Authenticated(val user: FirebaseUser) : AuthStatus
}

data class AuthUiState(
    val status: AuthStatus = AuthStatus.Checking,
    val isSigningIn: Boolean = false,
    val errorMessage: String? = null
)

class AuthViewModel(
    private val auth: FirebaseAuth = Firebase.auth
) : ViewModel() {

    private val _currentUser = MutableStateFlow<FirebaseUser?>(auth.currentUser)
    val currentUser: StateFlow<FirebaseUser?> = _currentUser.asStateFlow()

    private val _uiState = MutableStateFlow(
        AuthUiState(
            status = auth.currentUser?.let { AuthStatus.Authenticated(it) }
                ?: AuthStatus.Unauthenticated
        )
    )
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private var hasAttemptedAutoSignIn = false

    private val authStateListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val user = firebaseAuth.currentUser
        _currentUser.value = user
        _uiState.update { state ->
            state.copy(
                status = user?.let { AuthStatus.Authenticated(it) } ?: AuthStatus.Unauthenticated,
                isSigningIn = if (user != null) false else state.isSigningIn,
                errorMessage = if (user != null) null else state.errorMessage
            )
        }
    }

    init {
        auth.addAuthStateListener(authStateListener)
    }

    fun attemptAutoSignIn(context: Context, credentialManager: CredentialManager) {
        if (hasAttemptedAutoSignIn || auth.currentUser != null) return
        hasAttemptedAutoSignIn = true

        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            return
        }

        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()

        // One credential option per GetCredentialRequest for Android API 36 responsiveness
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        viewModelScope.launch {
            _uiState.update { it.copy(status = AuthStatus.Checking) }
            try {
                val cred = credentialManager.getCredential(context, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                } else {
                    _uiState.update {
                        it.copy(
                            status = auth.currentUser?.let { u -> AuthStatus.Authenticated(u) }
                                ?: AuthStatus.Unauthenticated
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        status = auth.currentUser?.let { u -> AuthStatus.Authenticated(u) }
                            ?: AuthStatus.Unauthenticated
                    )
                }
            }
        }
    }

    fun signInWithGoogle(context: Context, credentialManager: CredentialManager) {
        if (_uiState.value.isSigningIn) return

        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            _uiState.update {
                it.copy(errorMessage = "Google Sign-In configuration missing: default_web_client_id not found")
            }
            return
        }

        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        // One credential option per GetCredentialRequest
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        viewModelScope.launch {
            _uiState.update { it.copy(isSigningIn = true, errorMessage = null) }
            try {
                val activityContext = context as? Activity ?: context
                val cred = credentialManager.getCredential(activityContext, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                } else {
                    _uiState.update {
                        it.copy(
                            isSigningIn = false,
                            errorMessage = "Unexpected credential type received."
                        )
                    }
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w(TAG, "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
                _uiState.update { it.copy(isSigningIn = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Google Sign-In failed", e)
                _uiState.update {
                    it.copy(
                        isSigningIn = false,
                        errorMessage = e.localizedMessage ?: "Sign-in failed. Please try again."
                    )
                }
            }
        }
    }

    fun signOut(credentialManager: CredentialManager) {
        hasAttemptedAutoSignIn = true
        viewModelScope.launch {
            withContext(NonCancellable) {
                try {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to clear credential state: ${e.message}")
                } finally {
                    auth.signOut()
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        auth.removeAuthStateListener(authStateListener)
    }

    companion object {
        private const val TAG = "Auth"
    }
}
