package com.monsoonscript.keyboard.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list of vaults the app knows (E1.27, D109): switching, adding, forgetting and how the list is kept as text. */
class VaultBookTest {
    private fun v(file: String, name: String = file, key: String? = null, writable: Boolean = true, recent: List<String> = emptyList()) = SavedVault(file, name, key, writable, recent)
    private fun files(b: VaultBook) = b.all.map { it.file }

    @Test
    fun anEmptyBookHasNothing() {
        val b = VaultBook(null, emptyList())
        assertEquals(0, b.count)
        assertNull(b.current)
    }

    @Test
    fun usingAFirstVaultMakesItCurrent() {
        val b = VaultBook(null, emptyList()).use(v("a"))
        assertEquals("a", b.current?.file)
        assertTrue(b.others.isEmpty())
    }

    @Test
    fun anotherVaultBecomesCurrentAndTheOldOneGoesToTheEnd() {
        val b = VaultBook(v("a"), listOf(v("b"))).use(v("c"))
        assertEquals("c", b.current?.file)
        assertEquals(listOf("c", "b", "a"), files(b))
    }

    @Test
    fun parkingKeepsTheVaultAndLeavesNothingCurrent() {
        val b = VaultBook(v("a"), listOf(v("b"))).park()
        assertNull(b.current)
        assertEquals(listOf("b", "a"), files(b))
        assertEquals(listOf("b", "a"), files(b.park())) // parking again changes nothing
    }

    @Test
    fun parkThenUseAddsTheNewVaultAndKeepsTheParkedOne() {
        val b = VaultBook(v("a"), emptyList()).park().use(v("b"))
        assertEquals("b", b.current?.file)
        assertEquals(listOf("a"), b.others.map { it.file })
    }

    @Test
    fun switchingSwapsThePlaceInTheListSoItsOrderStaysSteady() {
        val b = VaultBook(v("a"), listOf(v("b"), v("c")))
        val s = b.switchTo("c")
        assertEquals("c", s.current?.file)
        assertEquals(listOf("b", "a"), s.others.map { it.file })
        val back = s.switchTo("a")
        assertEquals("a", back.current?.file)
        assertEquals(listOf("b", "c"), back.others.map { it.file })
    }

    @Test
    fun switchingToTheCurrentOrAnUnknownFileChangesNothing() {
        val b = VaultBook(v("a"), listOf(v("b")))
        assertEquals(listOf("a", "b"), files(b.switchTo("a")))
        assertEquals(listOf("a", "b"), files(b.switchTo("zzz")))
        assertEquals("a", b.switchTo("zzz").current?.file)
    }

    @Test
    fun switchingFromNothingCurrentTakesTheFileOutOfTheList() {
        val b = VaultBook(null, listOf(v("a"), v("b"))).switchTo("b")
        assertEquals("b", b.current?.file)
        assertEquals(listOf("a"), b.others.map { it.file })
    }

    @Test
    fun usingAKnownFileOnlySwitchesAndKeepsItsDetails() {
        val b = VaultBook(v("a"), listOf(v("b", name = "Work", key = "k", recent = listOf("1", "2")))).use(v("b", name = "other name"))
        assertEquals("b", b.current?.file)
        assertEquals("Work", b.current?.name)
        assertEquals("k", b.current?.key)
        assertEquals(listOf("1", "2"), b.current?.recent)
        assertEquals(2, b.count) // no duplicate
    }

    @Test
    fun forgettingAnotherVaultLeavesTheCurrentOne() {
        val b = VaultBook(v("a"), listOf(v("b"), v("c"))).remove("b")
        assertEquals("a", b.current?.file)
        assertEquals(listOf("c"), b.others.map { it.file })
    }

    @Test
    fun forgettingTheCurrentVaultPromotesTheFirstOther() {
        val b = VaultBook(v("a"), listOf(v("b"), v("c"))).remove("a")
        assertEquals("b", b.current?.file)
        assertEquals(listOf("c"), b.others.map { it.file })
        val last = VaultBook(v("a"), emptyList()).remove("a")
        assertNull(last.current)
        assertEquals(0, last.count)
    }

    @Test
    fun forgettingAnUnknownFileChangesNothing() {
        val b = VaultBook(v("a"), listOf(v("b"))).remove("zzz")
        assertEquals(listOf("a", "b"), files(b))
    }

    @Test
    fun theListSurvivesBeingKeptAsText() {
        val list = listOf(
            v("content://x/doc%3A1", name = "Work vault", key = "content://k/1", writable = false, recent = listOf("id1", "id2")),
            v("file with\ttab\nand \\ backslash", name = "Odd\tname\n", key = null, writable = true, recent = emptyList()),
        )
        val back = VaultBook.decode(VaultBook.encode(list))
        assertEquals(list, back)
    }

    @Test
    fun anEmptyOrDamagedTextGivesNoVaults() {
        assertTrue(VaultBook.decode("").isEmpty())
        assertTrue(VaultBook.decode("garbage line without tabs").isEmpty())
        assertEquals(1, VaultBook.decode("a\tName\t\t1\t\nbroken").size)
    }

    @Test
    fun theSetAsideVaultComesBackWhenTheWelcomePageIsLeftAndStillWorksWithANewVault() {
        val parked = VaultBook(v("a"), listOf(v("b"))).park() // "Add another vault": nothing is current, a and b wait
        val back = parked.switchTo(parked.others.first().file) // the welcome page was left: the first one is current again
        assertEquals("b", back.current?.file)
        assertEquals(listOf("a"), back.others.map { it.file })
        val added = back.use(v("c")) // a file chosen afterwards: the new vault is current and nothing is lost
        assertEquals("c", added.current?.file)
        assertEquals(listOf("a", "b"), added.others.map { it.file })
    }
}
