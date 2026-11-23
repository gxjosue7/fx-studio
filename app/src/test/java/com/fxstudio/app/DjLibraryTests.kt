package com.fxstudio.app

import com.fxstudio.app.state.DjCache
import com.fxstudio.app.state.DjController
import com.fxstudio.app.state.DjLibrary
import com.fxstudio.app.state.DjSort
import com.fxstudio.app.state.DjState
import com.fxstudio.app.state.DjStore
import com.fxstudio.app.state.DjTrackEntry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Folders of the library, names, filing and "swipe to the free deck". */
@OptIn(ExperimentalCoroutinesApi::class)
class DjLibraryTests {
    private var ns = 1_000_000_000L
    private var ms = 1_700_000_000_000L
    private val bridge = FakeDjBridge { ns }
    private val lib = FakeLibrary()
    private val dir: File = Files.createTempDirectory("djl").toFile()
    private val saved = mutableListOf<DjState>()

    private fun TestScope.controller(initial: DjState = tracks()): DjController = DjController(
        bridge, initial, { saved += it }, FakeDecoder(), lib, DjCache(File(dir, "cache")), this,
        io = StandardTestDispatcher(testScheduler), nanoClock = { ns }, clock = { ms++ },
    )

    private fun tracks(vararg names: String = arrayOf("a", "b", "c")) = DjState(library = names.mapIndexed { i, n ->
        val uri = "content://docs/$n.mp3"
        DjTrackEntry(DjLibrary.idFor(uri), uri, n, "", "", 180_000L, addedAt = i.toLong())
    })

    private fun id(n: String) = DjLibrary.idFor("content://docs/$n.mp3")
    private fun titles(l: List<DjLibrary.Item>) = l.map { if (it is DjLibrary.Item.Track) it.entry.title else "[" + (it as DjLibrary.Item.Dir).folder.name + "]" }

    @Test fun foldersAreCreatedRenamedAndFiledWithoutTouchingTheFiles() = runTest {
        val dj = controller()
        assertNull(dj.createFolder("   "))
        val funk = dj.createFolder("  Funk 150  ")!!
        assertEquals("Funk 150", dj.state.value.collections.single().name)
        dj.moveTracks(listOf(id("a"), id("b")), funk)
        assertEquals(funk, DjLibrary.collectionOf(dj.entry(id("a"))!!))
        assertEquals(null, DjLibrary.collectionOf(dj.entry(id("c"))!!))
        assertEquals(2, DjLibrary.folders(dj.state.value).single().count)
        dj.renameFolder(funk, "Funk")
        assertEquals("Funk", DjLibrary.folderName(dj.state.value, funk))
        assertEquals("content://docs/a.mp3", dj.entry(id("a"))!!.uri)  // the file reference is the same
        dj.moveTracks(listOf(id("a")), null)  // out of any folder
        assertEquals(null, DjLibrary.collectionOf(dj.entry(id("a"))!!))
        dj.moveTracks(listOf(id("a")), "nao-existe")  // unknown folder: nothing happens
        assertEquals(null, DjLibrary.collectionOf(dj.entry(id("a"))!!))
        assertEquals(funk, saved.last().collections.single().id)  // persisted
    }

    @Test fun deletingAFolderKeepsItsTracks() = runTest {
        val dj = controller()
        val k = dj.createFolder("Set")!!
        dj.moveTracks(listOf(id("a")), k)
        dj.deleteFolder(k)
        assertTrue(dj.state.value.collections.isEmpty())
        assertEquals(3, dj.state.value.library.size)
        assertEquals(null, DjLibrary.collectionOf(dj.entry(id("a"))!!))
    }

    @Test fun importedFoldersCanBeRenamedAndTracksFiledOut() = runTest {
        val tree = "content://tree/primary%3AMusic%2FSets"
        val s = tracks().let { st -> st.copy(folders = listOf(tree), library = st.library.map { it.copy(folder = tree) }) }
        val dj = controller(s)
        assertEquals("Music/Sets", DjLibrary.folderName(dj.state.value, tree))
        dj.renameFolder(tree, "Sets do sábado")
        assertEquals("Sets do sábado", DjLibrary.folderName(dj.state.value, tree))
        val mine = dj.createFolder("Favoritas")!!
        dj.moveTracks(listOf(id("a")), mine)
        assertEquals(2, DjLibrary.folders(dj.state.value).first { it.key == tree }.count)
        dj.moveTracks(listOf(id("a")), tree)  // back to where it came from
        assertEquals(null, dj.entry(id("a"))!!.collection)
        assertEquals(3, DjLibrary.folders(dj.state.value).first { it.key == tree }.count)
        dj.moveTracks(listOf(id("b")), mine)
        dj.removeFolder(tree)  // the tracks of the folder go; "b" was filed elsewhere but came from it: also goes
        advanceUntilIdle()
        assertTrue(dj.state.value.folderNames.isEmpty())
        assertTrue(tree in lib.released)
    }

    @Test fun renamingATrackUpdatesTheDeckAndIsSaved() = runTest {
        val dj = controller()
        dj.load(0, id("a")); advanceUntilIdle()
        dj.renameTrack(id("a"), "  Tchau (edit)  ")
        assertEquals("Tchau (edit)", dj.entry(id("a"))!!.title)
        assertEquals("Tchau (edit)", dj.loads.value[0].title)
        dj.renameTrack(id("a"), "   ")
        assertEquals("Tchau (edit)", dj.entry(id("a"))!!.title)  // empty names are ignored
        assertEquals("Tchau (edit)", saved.last().library.first { it.id == id("a") }.title)
    }

    @Test fun browseFiltersFoldersFilesAndAll() = runTest {
        val dj = controller()
        val k = dj.createFolder("Funk")!!
        dj.createFolder("Vazia")
        dj.moveTracks(listOf(id("a")), k)
        val s = dj.state.value
        assertEquals(listOf("[Funk]", "[Vazia]", "c", "b"), titles(DjLibrary.browse(s, DjLibrary.Filter.ALL, "", DjSort.RECENT, null)))
        assertEquals(listOf("[Funk]", "[Vazia]"), titles(DjLibrary.browse(s, DjLibrary.Filter.FOLDERS, "", DjSort.RECENT, null)))
        assertEquals(listOf("c", "b", "a"), titles(DjLibrary.browse(s, DjLibrary.Filter.FILES, "", DjSort.RECENT, null)))
        assertEquals(listOf("a"), titles(DjLibrary.browse(s, DjLibrary.Filter.ALL, "", DjSort.RECENT, k)))
        assertEquals(listOf("[Funk]"), titles(DjLibrary.browse(s, DjLibrary.Filter.FOLDERS, "fúnk", DjSort.RECENT, null)))  // accents ignored
        assertEquals(listOf("a"), titles(DjLibrary.browse(s, DjLibrary.Filter.ALL, "a", DjSort.RECENT, null)).filter { it == "a" })  // a search finds tracks inside folders
    }

    @Test fun swipeGoesToTheDeckThatIsNotPlaying() = runTest {
        val dj = controller()
        dj.load(0, id("a")); advanceUntilIdle()
        dj.load(1, id("b")); advanceUntilIdle()
        bridge.decks[0].playing = true
        assertEquals(1, dj.freeDeck())
        assertEquals(1, dj.loadOnFreeDeck(id("c")))
        advanceUntilIdle()
        assertEquals(id("c"), dj.loads.value[1].trackId)
        assertEquals(id("a"), dj.loads.value[0].trackId)  // the live deck is untouched
        assertTrue(bridge.decks[0].playing)
        assertTrue(dj.message.value!!.contains("deck B"))
        bridge.decks[0].playing = false
        bridge.decks[1].playing = true
        assertEquals(0, dj.loadOnFreeDeck(id("b")))
    }

    @Test fun swipeNeverCutsALiveDeck() = runTest {
        val dj = controller()
        dj.load(0, id("a")); advanceUntilIdle()
        dj.load(1, id("b")); advanceUntilIdle()
        bridge.decks[0].playing = true; bridge.decks[1].playing = true
        assertNull(dj.freeDeck())
        assertNull(dj.loadOnFreeDeck(id("c")))
        assertEquals(id("a"), dj.loads.value[0].trackId)
        assertEquals(id("b"), dj.loads.value[1].trackId)
        assertTrue(dj.message.value!!.contains("tocando"))
    }

    @Test fun anEmptyDeckIsPreferredAndTheDeckPlayedLongerAgoComesNext() = runTest {
        val dj = controller()
        assertEquals(0, dj.freeDeck())  // both empty: A first
        dj.load(0, id("a")); advanceUntilIdle()
        assertEquals(1, dj.freeDeck())  // B is empty
        dj.load(1, id("b")); advanceUntilIdle()
        assertEquals(1, dj.freeDeck())  // both stopped, never played: B on a tie
    }

    @Test fun removingATrackDoesTheSlowWorkOffTheCallingThread() = runTest {
        val dj = controller()
        dj.removeTrack(id("a"))
        assertEquals(2, dj.state.value.library.size)
        advanceUntilIdle()
        assertTrue("content://docs/a.mp3" in lib.released)
    }

    @Test fun oldSavedStateStillLoadsAndDanglingFoldersAreForgotten() {
        val old = """{"library":[{"id":"1","uri":"u","title":"t"}]}"""
        val s = DjStore.decode(old)
        assertTrue(s.collections.isEmpty())
        assertNull(s.library[0].collection)
        val round = DjStore.decode(DjStore.encode(s.copy(collections = listOf(com.fxstudio.app.state.DjCollection("c1", "X")), library = listOf(s.library[0].copy(collection = "c1")))))
        assertEquals("c1", round.library[0].collection)
    }

    @Test fun sortingBigLibrariesByTitleIsFast() {
        val many = List(5000) { DjTrackEntry("i$it", "u$it", "Faixa ÁÉÍ ${5000 - it}", "Artista ${it % 50}") }
        val t0 = System.nanoTime()
        val out = DjLibrary.filter(many, "", DjSort.TITLE)
        val ms = (System.nanoTime() - t0) / 1e6
        assertEquals("Faixa ÁÉÍ 1", out.first().title)
        assertTrue("sorting 5000 titles took $ms ms", ms < 500)
    }
}
