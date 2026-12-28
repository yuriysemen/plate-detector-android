package com.github.yuriysemen.resipark.gate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerTextTest {
    @Test
    fun okAnswersStayAsTheyAre() = assertEquals("OK OPEN", answerText("OK OPEN"))

    @Test
    fun errorsAreExplained() {
        assertTrue(answerText("ERR busy").startsWith("ERR busy — ignored"))
        assertTrue(answerText("ERR auth").contains("secret"))
        assertTrue(answerText("ERR something new").endsWith("refused"))
        assertTrue(answerText("ERR gate moving").contains("could stop it"))
    }
}
