package com.example.util

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

/**
 * Centralizes defensive FirebaseApp initialization and produces actionable diagnostics
 * when google-services resources are missing from the installed APK.
 */
object FirebaseBootstrap {
    private const val TAG = "FirebaseBootstrap"
    private val lock = Any()

    data class InitResult(
        val app: FirebaseApp?,
        val diagnosticMessage: String? = null
    )

    fun ensureInitialized(context: Context?): InitResult {
        if (context == null) {
            val existing = runCatching { FirebaseApp.getInstance() }.getOrNull()
            return if (existing != null) {
                InitResult(existing)
            } else {
                InitResult(null, "Application context is unavailable to initialize Firebase.")
            }
        }

        val ctx = context.applicationContext ?: context
        synchronized(lock) {
            return try {
                val existingApps = FirebaseApp.getApps(ctx)
                if (existingApps.isNotEmpty()) {
                    val defaultApp = existingApps.firstOrNull {
                        it.name == FirebaseApp.DEFAULT_APP_NAME
                    } ?: existingApps.first()
                    return InitResult(defaultApp)
                }

                // 1. Standard google-services.json auto-initialization
                FirebaseApp.initializeApp(ctx)?.let { app ->
                    Log.i(TAG, "FirebaseApp initialized automatically for project=${app.options.projectId}")
                    return InitResult(app)
                }

                // 2. Explicit FirebaseOptions.fromResource fallback
                FirebaseOptions.fromResource(ctx)?.let { options ->
                    val app = FirebaseApp.initializeApp(ctx, options)
                    Log.i(TAG, "FirebaseApp initialized via FirebaseOptions.fromResource for project=${app.options.projectId}")
                    return InitResult(app)
                }

                // 3. Multi-package string resource lookup fallback (guards against namespace vs applicationId mismatch)
                val optionsFromPackages = buildOptionsFromResources(ctx)
                if (optionsFromPackages != null) {
                    val app = FirebaseApp.initializeApp(ctx, optionsFromPackages)
                    Log.i(TAG, "FirebaseApp initialized via resource package fallback for project=${app.options.projectId}")
                    return InitResult(app)
                }

                val missing = listOf("google_app_id", "google_api_key", "project_id")
                    .filter { resolveStringResource(ctx, it).isNullOrBlank() }
                val message = "Missing Firebase config resources (${missing.joinToString(", ")}) in installed build " +
                    "for ${ctx.packageName} (expected ${BuildConfig.APPLICATION_ID}). " +
                    "Rebuild and reinstall the latest APK with app/google-services.json included."
                Log.e(TAG, message)
                InitResult(null, message)
            } catch (t: Throwable) {
                val detail = t.localizedMessage ?: t::class.java.simpleName
                Log.e(TAG, "Failed to initialize FirebaseApp: $detail", t)
                InitResult(null, detail)
            }
        }
    }

    private fun buildOptionsFromResources(ctx: Context): FirebaseOptions? {
        val appId = resolveStringResource(ctx, "google_app_id") ?: return null
        val apiKey = resolveStringResource(ctx, "google_api_key") ?: return null
        val builder = FirebaseOptions.Builder()
            .setApplicationId(appId)
            .setApiKey(apiKey)

        resolveStringResource(ctx, "project_id")?.let { builder.setProjectId(it) }
        resolveStringResource(ctx, "gcm_defaultSenderId")?.let { builder.setGcmSenderId(it) }
        resolveStringResource(ctx, "google_storage_bucket")?.let { builder.setStorageBucket(it) }
        resolveStringResource(ctx, "firebase_database_url")?.let { builder.setDatabaseUrl(it) }
        return builder.build()
    }

    private fun resolveStringResource(ctx: Context, name: String): String? {
        val resources = ctx.resources ?: return null
        val candidatePackages = buildList {
            add(ctx.packageName)
            ctx.applicationInfo?.packageName?.let { add(it) }
            add(BuildConfig.APPLICATION_ID)
            add("com.example")
        }.filter { it.isNotBlank() }.distinct()

        for (pkg in candidatePackages) {
            val resId = runCatching {
                resources.getIdentifier(name, "string", pkg)
            }.getOrDefault(0)
            if (resId != 0) {
                val value = runCatching { resources.getString(resId) }.getOrNull()
                if (!value.isNullOrBlank()) return value
            }
        }
        return null
    }
}
