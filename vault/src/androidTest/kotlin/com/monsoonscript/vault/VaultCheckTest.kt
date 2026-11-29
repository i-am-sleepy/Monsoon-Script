package com.monsoonscript.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The grouping of the vault check (E1.28), on plain keys (pure, no engine). */
class VaultCheckTest {
    private fun item(id: String, login: String, secret: String, modified: Long = 0) = VaultCheck.Item(id, login, secret, modified)

    @Test
    fun nothingFoundInAnEmptyOrCleanVault() {
        val none = VaultCheck.analyse(emptyList())
        assertTrue(none.exact.isEmpty() && none.sameLogin.isEmpty() && none.reused.isEmpty() && none.extraCopies.isEmpty())
        val clean = VaultCheck.analyse(listOf(item("a", "x.com|me", "s1"), item("b", "y.com|me", "s2")))
        assertTrue(clean.exact.isEmpty() && clean.sameLogin.isEmpty() && clean.reused.isEmpty())
    }

    @Test
    fun theSameLoginWithTheSamePasswordIsAnExactCopyAndTheNewestStays() {
        val g = VaultCheck.analyse(listOf(item("old", "x.com|me", "s1", 1), item("new", "x.com|me", "s1", 9), item("older", "x.com|me", "s1", 0)))
        assertEquals(listOf(listOf("new", "old", "older")), g.exact)
        assertEquals(listOf("old", "older"), g.extraCopies)
        assertTrue(g.sameLogin.isEmpty())
        assertTrue(g.reused.isEmpty()) // one login, so no reuse
    }

    @Test
    fun theSameLoginWithDifferentPasswordsIsListedOncePerPasswordAndNeverCleaned() {
        val g = VaultCheck.analyse(listOf(item("a", "x.com|me", "s1", 5), item("a2", "x.com|me", "s1", 1), item("b", "x.com|me", "s2", 9)))
        assertEquals(listOf(listOf("b", "a")), g.sameLogin)
        assertEquals(listOf(listOf("a", "a2")), g.exact)
        assertEquals(listOf("a2"), g.extraCopies) // only the exact copy; "b" is another password and stays
    }

    @Test
    fun aPasswordOnSeveralLoginsIsReusedOncePerLogin() {
        val g = VaultCheck.analyse(listOf(item("a", "x.com|me", "s1", 3), item("b", "y.com|me", "s1", 2), item("b2", "y.com|me", "s1", 1), item("c", "z.com|me", "s9", 1)))
        assertEquals(listOf(listOf("a", "b")), g.reused)
        assertEquals(listOf(listOf("b", "b2")), g.exact)
    }

    @Test
    fun differentUsersOnOneSiteWithOnePasswordCountAsReuse() {
        val g = VaultCheck.analyse(listOf(item("a", "x.com|ann", "s1"), item("b", "x.com|bob", "s1")))
        assertEquals(1, g.reused.size)
        assertEquals(setOf("a", "b"), g.reused.single().toSet())
        assertTrue(g.exact.isEmpty())
    }

    @Test
    fun loginsWithoutAPasswordAreLeftOut() {
        val g = VaultCheck.analyse(listOf(item("a", "x.com|me", ""), item("b", "x.com|me", ""), item("c", "y.com|me", "")))
        assertTrue(g.exact.isEmpty() && g.sameLogin.isEmpty() && g.reused.isEmpty())
    }

    @Test
    fun biggerGroupsComeFirstAndTheOrderIsSteady() {
        val items = listOf(
            item("a1", "a.com|m", "s1", 2), item("a2", "a.com|m", "s1", 1),
            item("b1", "b.com|m", "s2", 2), item("b2", "b.com|m", "s2", 1), item("b3", "b.com|m", "s2", 0),
        )
        val g = VaultCheck.analyse(items)
        assertEquals(listOf(listOf("b1", "b2", "b3"), listOf("a1", "a2")), g.exact)
        assertEquals(g.exact, VaultCheck.analyse(items.reversed()).exact)
    }
}
