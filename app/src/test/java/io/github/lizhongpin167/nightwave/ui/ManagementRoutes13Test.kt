package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ManagementRoutes13Test {
    @Test fun returnFromMigrationVisitsSyncBeforeTheHostsOwnRoot() {
        // NightWave and the disconnected Spotify setup use "", connected Spotify uses "tabs".
        for (root in listOf("", "tabs")) {
            assertEquals(LIKE_SYNC_ROUTE, managementParent(MIGRATION_ROUTE, root))
            assertEquals(root, managementParent(LIKE_SYNC_ROUTE, root))
            assertEquals(root, managementParent(SOUND_ROUTE, root))
        }
    }

    @Test fun sharedPagesNeverInterceptLibraryOrLocalCacheSettings() {
        assertEquals(setOf(SOUND_ROUTE, LIKE_SYNC_ROUTE, MIGRATION_ROUTE), managementPages)
        assertFalse(CACHE_DOWNLOAD_ROUTE in managementPages)
        assertFalse(managementPages.any { it in libraryRoutes })
    }
}
