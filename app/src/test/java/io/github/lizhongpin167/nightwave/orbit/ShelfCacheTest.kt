package io.github.lizhongpin167.nightwave.orbit

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShelfCacheTest {
    @get:Rule val folder=TemporaryFolder()
    private var user:String?="first"
    private fun open()=ShelfCache(folder.root){user}
    private val saved=Shelf(List(746){Row("Track $it","Artist",null)},15,746)
    private val snapshot=CachedShelf("first",100,saved)

    @Test fun coldReadAndExpiry(){
        assertNull(open().read("saved","first",100))
        assertTrue(open().put("saved",snapshot))
        val read=open().read("saved","first",101)!!
        assertEquals(snapshot,read)
        assertTrue(read.fresh(100+FRESH_MS-1))
        assertFalse(read.fresh(100+FRESH_MS))
        assertEquals(snapshot,open().read("saved","first",101+FRESH_MS))
        assertNull(open().read("saved","first",100+MAX_AGE_MS))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
    @Test fun profileSurvivesOfflineButNeverCrossesLoginGenerations() {
        val row = Row("Spotify", "Example", null, "https://example.org/avatar", ownerId = "42")
        val entry = CachedShelf("first", 100, Shelf(listOf(row), 1, 1))
        val later = 100L + 7 * MAX_AGE_MS
        assertTrue(open().put("profile", entry))
        val cached = requireNotNull(open().read("profile", "first", later))
        assertFalse(cached.fresh(later))
        assertEquals(row.subtitle, cached.shelf.rows.single().subtitle)
        assertEquals(row.image, cached.shelf.rows.single().image)
        user = "second"
        assertNull(open().read("profile", "second", later))
        assertFalse(open().put("profile", entry))
        assertTrue(open().put("profile", entry.copy(generation = "second")))
        open().clear()
        assertNull(open().read("profile", "second", later))
    }
    @Test fun readsMinified087WithoutDroppingTypedRows() {
        val old = folder.newFile("orbit-library-v1.json")
        old.writeText("""{"a":"first","b":100,"c":{"a":[],"b":1,"c":0},
            "d":{"a":[{"a":"Song","b":"Singer","e":12,"g":["artist"]}],"b":1,"c":1}}""")
        val migrated = open().read("saved","first",101)!!
        assertEquals(listOf("artist"),migrated.shelf.rows.single().artistUris)
        assertTrue(open().put("saved",migrated))
        assertFalse(old.exists())
        assertEquals(migrated,open().read("saved","first",102))
    }
    @Test fun sectionsSurviveReopenAndFailuresIndependently() {
        val pinned=snapshot.copy(shelf=Shelf(listOf(Row("list","",null)),1,1))
        assertTrue(open().put("lists",pinned))
        assertFalse(open().put("saved",snapshot.copy(shelf=saved.copy(total=800))))
        assertNull(open().read("saved","first",120))
        assertEquals(pinned,open().read("lists","first",120))
        assertTrue(open().put("saved",snapshot))
        assertTrue(open().put("feed_TOP",snapshot))
        assertTrue(open().put("lists",pinned.copy(time=140)))
        assertEquals(snapshot,open().read("saved","first",160))
        assertEquals(snapshot,open().read("feed_TOP","first",160))
        open().clear()
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun noBackupMigrationSurvivesEvictionOfTheCacheDirectory() {
        val old=folder.newFolder("cache")
        val fresh=folder.newFolder("private")
        val json=com.google.gson.Gson().toJson(LibrarySnapshot("first",100,Shelf(emptyList(),1,0),saved))
        java.io.File(old,"orbit-library-v1.json").writeText(json)
        assertEquals(snapshot,ShelfCache(fresh,old){user}.read("saved","first",160))
        assertTrue(old.listFiles()!!.isEmpty())
        assertEquals(snapshot,ShelfCache(fresh,old){user}.read("saved","first",160))
    }

    @Test fun logoutAndLateWriter(){
        assertTrue(open().put("saved",snapshot))
        user=null
        open().clear()
        assertFalse(open().put("saved",snapshot))
        assertNull(open().read("saved","first",110))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
    @Test fun oldWriterCannotReplaceNewLogin(){
        assertTrue(open().put("saved",snapshot))
        user="second"
        assertNull(open().read("saved","second",110))
        val other=snapshot.copy(generation="second")
        assertTrue(open().put("saved",other))
        assertFalse(open().put("saved",snapshot))
        assertNull(open().read("saved","first",110))
        assertEquals(other,open().read("saved","second",110))
    }
    @Test fun failedPaginateDoesNotClobberGoodRows(){
        assertTrue(open().put("saved",snapshot))
        assertFalse(open().put("saved",snapshot.copy(shelf=saved.copy(total=800))))
        assertEquals(snapshot,open().read("saved","first",110))
        folder.root.listFiles()!!.single().writeText("{")
        assertNull(open().read("saved","first",110))
    }
}
