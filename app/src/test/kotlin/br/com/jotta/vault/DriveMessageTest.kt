package br.com.jotta.vault

import android.app.Activity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveMessageTest {
    @Test
    fun preservesStageAndAllowlistedStatusCodes() {
        val codes = listOf(8, 10, 16, 12500, 12501, 7, 42)
        DriveAuthStage.entries.forEach { stage ->
            codes.forEach { code ->
                val message = authorizationMessage(stage, code)
                assertTrue(message.contains("(${stage.label}, código $code)"))
                assertFalse(message.contains("@"))
                assertFalse(message.contains("Bearer", ignoreCase = true))
            }
            val nullMessage = authorizationMessage(stage, null)
            assertTrue(nullMessage.contains("(${stage.label})."))
        }
    }

    @Test
    fun codeEightIncludesRetryGuidanceInBothStages() {
        val requestMsg = authorizationMessage(DriveAuthStage.REQUEST, 8)
        val resultMsg = authorizationMessage(DriveAuthStage.RESULT, 8)

        assertTrue(requestMsg.contains("solicitação, código 8"))
        assertTrue(requestMsg.contains("Tente novamente"))
        assertTrue(resultMsg.contains("retorno, código 8"))
        assertTrue(resultMsg.contains("backup manual"))
    }

    @Test
    fun networkFailureCodeSevenMentionsConnectionInBothStages() {
        val requestMsg = authorizationMessage(DriveAuthStage.REQUEST, 7)
        val resultMsg = authorizationMessage(DriveAuthStage.RESULT, 7)

        assertTrue(requestMsg.contains("solicitação, código 7"))
        assertTrue(requestMsg.contains("internet"))
        assertTrue(resultMsg.contains("retorno, código 7"))
        assertTrue(resultMsg.contains("internet"))
    }

    @Test
    fun resolveActivityResultHandlesSuccessCancelAndCanceledWithData() {
        val success = GoogleDriveAuthHelper.resolveActivityResult(
            resultCode = Activity.RESULT_OK,
            hasData = true,
            parse = { DriveAuthOutcome.Authorized("tok-synth") },
        )
        assertTrue(success is DriveAuthOutcome.Authorized)
        assertEquals("tok-synth", (success as DriveAuthOutcome.Authorized).accessToken)

        var parseCalled = false
        val voluntaryCancel = GoogleDriveAuthHelper.resolveActivityResult(
            resultCode = Activity.RESULT_CANCELED,
            hasData = false,
            parse = {
                parseCalled = true
                DriveAuthOutcome.Authorized("unexpected")
            },
        )
        assertFalse(parseCalled)
        assertTrue(voluntaryCancel is DriveAuthOutcome.Unavailable)
        assertEquals(
            GoogleDriveAuthHelper.CANCELLED_MESSAGE,
            (voluntaryCancel as DriveAuthOutcome.Unavailable).message,
        )

        val canceledWithPayload = GoogleDriveAuthHelper.resolveActivityResult(
            resultCode = Activity.RESULT_CANCELED,
            hasData = true,
            parse = { DriveAuthOutcome.Unavailable(authorizationMessage(DriveAuthStage.RESULT, 8)) },
        )
        assertTrue(canceledWithPayload is DriveAuthOutcome.Unavailable)
        assertTrue((canceledWithPayload as DriveAuthOutcome.Unavailable).message.contains("retorno, código 8"))

        val okWithoutData = GoogleDriveAuthHelper.resolveActivityResult(
            resultCode = Activity.RESULT_OK,
            hasData = false,
            parse = { DriveAuthOutcome.Authorized("unexpected") },
        )
        assertTrue(okWithoutData is DriveAuthOutcome.Unavailable)
        assertTrue((okWithoutData as DriveAuthOutcome.Unavailable).message.contains("(retorno)."))
    }
}
