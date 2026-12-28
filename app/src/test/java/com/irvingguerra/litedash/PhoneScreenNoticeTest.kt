package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneScreenNoticeTest {
    @Test
    fun audit02Q1_seeingItBigKeepsTheNoticeForLater() {
        // En grande: sigue sin cerrarse (también si ya se había cerrado el de una proyección anterior).
        assertEquals(0, noticeClosedAfterSee(page = null, closed = 0, projection = 1))
        assertEquals(1, noticeClosedAfterSee(page = null, closed = 1, projection = 2))
        // Con su widget en otra página, el aviso ya cumplió: esa proyección queda cerrada.
        assertEquals(2, noticeClosedAfterSee(page = 1, closed = 0, projection = 2))
    }
}
