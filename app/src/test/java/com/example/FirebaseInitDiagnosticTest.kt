package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.util.FirebaseBootstrap
import com.google.firebase.auth.FirebaseAuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirebaseInitDiagnosticTest {

    @Test
    fun `firebase bootstrap initializes default app and auth`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val result = FirebaseBootstrap.ensureInitialized(context)
        assertNotNull("Expected FirebaseApp to initialize (${result.diagnosticMessage})", result.app)
        assertEquals("persona-bag", result.app!!.options.projectId)
        val auth = FirebaseAuth.getInstance(result.app!!)
        assertNotNull("Expected FirebaseAuth instance", auth)
    }
}
