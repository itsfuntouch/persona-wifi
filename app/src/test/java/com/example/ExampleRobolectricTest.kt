package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Settings Services", appName)
  }

  @Test
  fun `toggle app visibility in launcher disables and enables alias component`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val componentName = android.content.ComponentName(context, "com.example.MainActivityAlias")
    val pm = context.packageManager

    // Hide app
    pm.setComponentEnabledSetting(
        componentName,
        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        android.content.pm.PackageManager.DONT_KILL_APP
    )
    val hiddenState = pm.getComponentEnabledSetting(componentName)
    assertEquals(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, hiddenState)

    // Display app
    pm.setComponentEnabledSetting(
        componentName,
        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        android.content.pm.PackageManager.DONT_KILL_APP
    )
    val restoredState = pm.getComponentEnabledSetting(componentName)
    assertEquals(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, restoredState)
  }

  @Test
  fun `persona view model toggles app hidden state correctly`() {
    val application = ApplicationProvider.getApplicationContext<android.app.Application>()
    val vm = com.example.ui.PersonaViewModel(application)

    vm.setAppHidden(application, hide = true)
    org.junit.Assert.assertTrue(vm.isAppHidden(application))
    org.junit.Assert.assertTrue(vm.isAppIconHidden.value)

    vm.setAppHidden(application, hide = false)
    org.junit.Assert.assertFalse(vm.isAppHidden(application))
    org.junit.Assert.assertFalse(vm.isAppIconHidden.value)
  }
}

