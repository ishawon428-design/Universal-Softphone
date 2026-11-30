package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.ContactEntity
import com.example.core.data.SoftphoneDatabase
import com.example.telephony.SimDiscoveryManager
import com.example.telephony.SimDiscoveryState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read official app identity from context and BuildConfig`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Universal Softphone", context.getString(R.string.app_name))
        assertEquals("UniPhone", context.getString(R.string.app_short_name))
        assertEquals("Shawon Ahmed Abhi", context.getString(R.string.developer_name))
        assertEquals("One App. Every Call.", context.getString(R.string.app_tagline))
        assertEquals("com.shawon.universalsoftphone", BuildConfig.APPLICATION_ID)
    }

    @Test
    fun `sim discovery reports permission required without inventing sims`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = SimDiscoveryManager(context)
        manager.refresh()
        assertTrue(manager.state.value is SimDiscoveryState.PermissionRequired)
    }

    @Test
    fun `room database persists contacts and speed dial slots`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SoftphoneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.contactDao()
            dao.upsert(
                ContactEntity(
                    name = "Alex Mercer",
                    phoneNumber = "+15550101",
                    sipUri = "sip:alex@pbx.example.com",
                    speedDialSlot = 2,
                    isFavorite = true,
                )
            )
            val all = dao.observeAllContacts().first()
            assertEquals(1, all.size)
            assertEquals("Alex Mercer", all.first().name)
            assertEquals("Alex Mercer", dao.getBySpeedDialSlot(2)?.name)
        } finally {
            db.close()
        }
    }
}
