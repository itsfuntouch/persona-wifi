package com.example.auth

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class AuthManager(private val context: Context? = null) {

    companion object {
        private const val TAG = "PersonaAuthManager"
    }

    private val appContext: Context? = context?.applicationContext
    private val initLock = Any()

    @Volatile
    private var cachedAuth: FirebaseAuth? = null

    @Volatile
    private var listenerAttached: Boolean = false

    @Volatile
    private var lastInitError: String? = null

    private val _currentUser = MutableStateFlow<FirebaseUser?>(null)
    val currentUser: StateFlow<FirebaseUser?> = _currentUser.asStateFlow()

    init {
        resolveAuth()
    }

    private fun resolveAuth(): FirebaseAuth? {
        cachedAuth?.let { return it }
        synchronized(initLock) {
            cachedAuth?.let { return it }
            return try {
                val firebaseApp = ensureFirebaseApp()
                val instance = if (firebaseApp != null) {
                    FirebaseAuth.getInstance(firebaseApp)
                } else {
                    FirebaseAuth.getInstance()
                }
                _currentUser.value = instance.currentUser
                if (!listenerAttached) {
                    instance.addAuthStateListener { fa ->
                        _currentUser.value = fa.currentUser
                    }
                    listenerAttached = true
                }
                lastInitError = null
                cachedAuth = instance
                instance
            } catch (e: Throwable) {
                lastInitError = e.localizedMessage ?: e::class.java.simpleName
                Log.e(TAG, "Failed to initialize FirebaseAuth: $lastInitError", e)
                null
            }
        }
    }

    private fun ensureFirebaseApp(): FirebaseApp? {
        val ctx = appContext ?: return runCatching { FirebaseApp.getInstance() }.getOrNull()
        val existingApps = FirebaseApp.getApps(ctx)
        if (existingApps.isNotEmpty()) {
            return existingApps.firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
                ?: existingApps.first()
        }

        // Attempt automatic initialization from google-services.json resources
        val initialized = FirebaseApp.initializeApp(ctx)
        if (initialized != null) {
            Log.i(TAG, "FirebaseApp initialized lazily for project: ${initialized.options.projectId}")
            return initialized
        }

        // Explicit fallback using generated FirebaseOptions resources
        val options = FirebaseOptions.fromResource(ctx)
        if (options != null) {
            Log.i(TAG, "FirebaseApp initialized from FirebaseOptions resources: ${options.projectId}")
            return FirebaseApp.initializeApp(ctx, options)
        }

        Log.e(TAG, "FirebaseOptions.fromResource returned null; google-services.json resources may be missing.")
        return null
    }

    private fun unavailableMessage(): String {
        val detail = lastInitError?.takeIf { it.isNotBlank() }
        return if (detail != null) {
            "Firebase Auth is not available ($detail)."
        } else {
            "Firebase Auth is not available. Verify google-services.json and restart the app."
        }
    }

    private fun mapAuthException(e: Exception, isRegistration: Boolean): String {
        return when (e) {
            is FirebaseAuthWeakPasswordException ->
                "The password is too weak. Please use at least 6 characters."
            is FirebaseAuthUserCollisionException ->
                "An account already exists with this email address."
            is FirebaseAuthInvalidUserException ->
                "No account found with this email. Please check your email or create an account."
            is FirebaseAuthInvalidCredentialsException ->
                if (isRegistration) "Please enter a valid email address."
                else "Incorrect password or invalid email format."
            is FirebaseAuthException -> {
                when (e.errorCode) {
                    "ERROR_OPERATION_NOT_ALLOWED" ->
                        "Email/Password sign-in is not enabled in Firebase Console (Authentication > Sign-in method)."
                    "ERROR_NETWORK_REQUEST_FAILED" ->
                        "Network error. Please check your internet connection."
                    "ERROR_TOO_MANY_REQUESTS" ->
                        "Too many attempts. Please wait a moment and try again."
                    else -> e.localizedMessage ?: "Authentication error (${e.errorCode})."
                }
            }
            else -> e.localizedMessage ?: if (isRegistration) {
                "Registration failed. Please try again."
            } else {
                "Authentication failed. Please check your credentials."
            }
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
            val safeAuth = resolveAuth()
            if (safeAuth == null) {
                onError(unavailableMessage())
                return@launch
            }
            try {
                val result = safeAuth.createUserWithEmailAndPassword(email.trim(), password).await()
                Log.i(TAG, "User registered successfully with UID: ${result.user?.uid}")
                onSuccess()
            } catch (e: Exception) {
                Log.e(TAG, "Registration failed", e)
                onError(mapAuthException(e, isRegistration = true))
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
            val safeAuth = resolveAuth()
            if (safeAuth == null) {
                onError(unavailableMessage())
                return@launch
            }
            try {
                val result = safeAuth.signInWithEmailAndPassword(email.trim(), password).await()
                Log.i(TAG, "User logged in successfully with UID: ${result.user?.uid}")
                onSuccess()
            } catch (e: Exception) {
                Log.e(TAG, "Login failed", e)
                onError(mapAuthException(e, isRegistration = false))
            }
        }
    }

    fun signOut() {
        resolveAuth()?.signOut()
    }
}
