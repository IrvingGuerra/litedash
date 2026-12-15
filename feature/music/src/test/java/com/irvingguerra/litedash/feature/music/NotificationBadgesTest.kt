package com.irvingguerra.litedash.feature.music

import android.app.Notification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationBadgesTest {
    private val self = "com.irvingguerra.litedash"

    @Test
    fun aClearableMessageCounts() {
        assertTrue(countsForBadge("com.whatsapp", clearable = true, flags = Notification.FLAG_AUTO_CANCEL, self = self))
        assertTrue(countsForBadge("com.whatsapp", clearable = true, flags = 0, self = self))
    }

    @Test
    fun whatTheUserCannotDismissDoesNotCount() {
        assertFalse(countsForBadge("com.whatsapp", clearable = false, flags = 0, self = self))
    }

    @Test
    fun ongoingAndForegroundDoNotCount() {
        // La música y los servicios en primer plano son fijos: quedan fuera aunque Android los marque descartables.
        assertFalse(countsForBadge("com.spotify.music", clearable = true, flags = Notification.FLAG_ONGOING_EVENT, self = self))
        assertFalse(countsForBadge("com.waze", clearable = true, flags = Notification.FLAG_FOREGROUND_SERVICE, self = self))
    }

    @Test
    fun pausedMusicDoesNotCount() {
        // Auditoría 1.12.1 (08-A6): en pausa, el aviso de la música ya no es fijo ni de primer plano, pero sigue sin contar.
        assertFalse(countsForBadge("com.spotify.music", clearable = true, flags = 0, self = self, media = true))
    }

    @Test
    fun groupSummariesDoNotCount() {
        assertFalse(countsForBadge("com.google.android.gm", clearable = true, flags = Notification.FLAG_GROUP_SUMMARY, self = self))
    }

    @Test
    fun liteDashOwnNotificationsDoNotCount() {
        assertFalse(countsForBadge(self, clearable = true, flags = 0, self = self))
        assertFalse(countsForBadge("$self.debug", clearable = true, flags = 0, self = "$self.debug"))
    }
}
