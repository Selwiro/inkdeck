package ink.inkdeck.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T046：空卡以 rslib 的 is_empty 为主，不再依赖本地化诊断文案。 */
class CardContentTest {

    @Test
    fun backendEmptyFlagWinsEvenWhenHtmlLooksFine() {
        assertTrue(isBrokenCard("<p>question</p>", "<p>answer</p>", backendEmpty = true))
    }

    @Test
    fun blankAnswerWithoutMediaIsBroken() {
        assertTrue(isBrokenCard("<p>question</p>", "", backendEmpty = false))
    }

    @Test
    fun imageOnlyQuestionWithBlankAnswerIsStillReviewable() {
        assertFalse(
            isBrokenCard(
                "<img src=\"image.png\">",
                "",
                backendEmpty = false,
            ),
        )
    }

    @Test
    fun audioOnlyQuestionWithBlankAnswerIsStillReviewable() {
        assertFalse(
            isBrokenCard(
                "[sound:audio.mp3]",
                "",
                backendEmpty = false,
            ),
        )
    }

    @Test
    fun localizedDiagnosticTextAloneDoesNotMarkACardBroken() {
        assertFalse(
            isBrokenCard(
                "<p>未在此卡片上找到</p>",
                "<p>answer</p>",
                backendEmpty = false,
            ),
        )
        assertFalse(
            isBrokenCard(
                "<p>This card has no content</p>",
                "<p>answer</p>",
                backendEmpty = false,
            ),
        )
    }
}
