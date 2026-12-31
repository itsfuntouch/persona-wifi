package com.example.auth

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class AuthManager {

    companion object {
        private const val TAG = "PersonaAuthManager"
    }

    private val auth: FirebaseAuth? by lazy {
        try {
            Firebase.auth
        } catch (_: Exception) {
            null
        }
    }

    private val _currentUser = MutableStateFlow<FirebaseUser?>(null)
    val currentUser: StateFlow<FirebaseUser?> = _currentUser.asStateFlow()

    init {
        try {
            auth?.let { firebaseAuth ->
                _currentUser.value = firebaseAuth.currentUser
                firebaseAuth.addAuthStateListener { fa ->
                    _currentUser.value = fa.currentUser
                }
            }
        } catch (_: Exception) {
        }
    }

    fun registerWithEmailPassword(
        email: String,
        password: String,
        scope: CoroutineScope,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        scope.launch {
            val safeAuth = auth
            if (safeAuth == null) {
                onError("Firebase Auth is not available.")
                return@launch
            }
            try {
                val result = safeAuth.createUserWithEmailAndPassword(email.trim(), password).await()
                Log.i(TAG, "User registered successfully with UID: ${result.user?.uid}")
                onSuccess()
            } catch (e: FirebaseAuthWeakPasswordException) {
                onError("The password is too weak. Please use at least 6 characters.")
            } catch (e: FirebaseAuthUserCollisionException) {
                onError("An account already exists with this email address.")
            } catch (e: FirebaseAuthInvalidCredentialsException) {
                onError("Please enter a valid email address.")
            } catch (e: Exception) {
                Log.e(TAG, "Registration failed", e)
                onError(e.localizedMessage ?: "Registration failed. Please try again.")
            }
        }
    }

    fun loginWithEmailPassword(
        email: String,
        password: String,
        scope: CoroutineScope,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        scope.launch {
            val safeAuth = auth
            if (safeAuth == null) {
                onError("Firebase Auth is not available.")
                return@launch
            }
            try {
                val result = safeAuth.signInWithEmailAndPassword(email.trim(), password).await()
                Log.i(TAG, "User logged in successfully with UID: ${result.user?.uid}")
                onSuccess()
            } catch (e: FirebaseAuthInvalidUserException) {
                onError("No account found with this email. Please check your email or create an account.")
            } catch (e: FirebaseAuthInvalidCredentialsException) {
                onError("Incorrect password or invalid email format.")
            } catch (e: Exception) {
                Log.e(TAG, "Login failed", e)
                onError(e.localizedMessage ?: "Authentication failed. Please check your credentials.")
            }
        }
    }

    fun signOut() {
        auth?.signOut()
    }
}
