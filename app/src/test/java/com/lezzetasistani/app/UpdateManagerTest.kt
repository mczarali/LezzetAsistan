package com.lezzetasistani.app

import com.lezzetasistani.app.update.UpdateManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UpdateManagerTest {

    private lateinit var updateManager: UpdateManager

    @Before
    fun setUp() {
        updateManager = UpdateManager()
    }

    @Test
    fun `isNewerVersion returns true when latest version is higher`() {
        assertTrue(updateManager.isNewerVersion("1.1.0", "1.2.0"))
        assertTrue(updateManager.isNewerVersion("1.1.0", "1.1.1"))
        assertTrue(updateManager.isNewerVersion("1.2.0-beta", "1.2.0"))
    }

    @Test
    fun `isNewerVersion returns false when latest version is same or lower`() {
        assertFalse(updateManager.isNewerVersion("1.2.0", "1.2.0"))
        assertFalse(updateManager.isNewerVersion("1.2.0", "1.1.0"))
        assertFalse(updateManager.isNewerVersion("1.2.0", "1.2.0-rc1"))
    }
}
