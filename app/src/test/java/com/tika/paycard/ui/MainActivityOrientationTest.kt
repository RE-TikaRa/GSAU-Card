package com.tika.paycard.ui

import android.content.Context
import android.content.res.Configuration
import android.view.View
import androidx.work.Configuration as WorkConfiguration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.tika.paycard.R
import com.tika.paycard.data.Account
import com.tika.paycard.data.AccountStore
import com.tika.paycard.data.UserConsent
import com.tika.paycard.work.KeepAlive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityOrientationTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        UserConsent.accept(context)
        context.getSharedPreferences("paycard_guide", Context.MODE_PRIVATE)
            .edit().putBoolean("guide_shown", true).commit()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            WorkConfiguration.Builder().setExecutor(SynchronousExecutor()).build()
        )
        AccountStore.get(context).add(Account("first", "9"))
        context.getSharedPreferences("keepalive", Context.MODE_PRIVATE)
            .edit().putString("mode", KeepAlive.Mode.STEADY.name).commit()
    }

    @Test
    fun `主界面转成横屏后仍可显示`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()

        RuntimeEnvironment.setQualifiers("+land")
        controller.recreate()

        assertEquals(Configuration.ORIENTATION_LANDSCAPE, controller.get().resources.configuration.orientation)
        assertNotNull(controller.get().findViewById<View>(R.id.cardQr))
    }

    @Test
    fun `付款页转成横屏后仍可显示`() {
        val controller = Robolectric.buildActivity(PayActivity::class.java).setup()

        RuntimeEnvironment.setQualifiers("+land")
        controller.recreate()

        assertEquals(Configuration.ORIENTATION_LANDSCAPE, controller.get().resources.configuration.orientation)
        assertNotNull(controller.get().findViewById<View>(R.id.payQr))
    }
}
