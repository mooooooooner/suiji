package cn.suiji.ledger

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PayDraftTest {
    @Test
    fun simpleEntryNeverGuessesTheFundSplit() {
        val draft = PayDraft(obj(), 0)
        assertNull(draft.payload())
        draft.takeHome = "8000.01"
        assertEquals(800001L, draft.payload()!!.getLong("take_home"))
        assertEquals(0L, draft.payload()!!.getLong("fund_total"))
        draft.deposits = "0.001"
        assertNull(draft.payload())
        draft.deposits = "1250.03"
        val saved = draft.payload()!!
        assertEquals(125003L, saved.getLong("fund_total"))
        assertFalse(saved.has("personal_fund"))
        draft.detailed = true
        assertNull(draft.payload())
        draft.income["基本工资"] = "10000000000"
        draft.income["绩效及津贴"] = "1"
        assertNull(draft.payload())
        draft.detailed = false
        assertEquals(saved.toString(), draft.payload().toString())
    }

    @Test
    fun originalPayslipSurvivesMetadataEditsAndDraftSwitching() {
        val original =
            JSONObject(
                """{"earnings":{"基本工资":900000,"全勤奖":10000},"deductions":{"专项":0,"个税":20000},
            "personal_fund":30000,"employer_fund":40000,"fund_account_id":"other"}"""
            )
        val before = original.toString()
        val draft = PayDraft(original, 860000)
        assertEquals("8600.00", draft.takeHome)
        assertEquals("700.00", draft.deposits)
        draft.takeHome = "8600"
        assertEquals(before, draft.payload().toString())
        draft.detailed = true
        draft.personal = "200"
        val changed = draft.payload()!!
        assertEquals(0L, changed.getJSONObject("deductions").getLong("专项"))
        assertEquals(10000L, changed.getJSONObject("earnings").getLong("全勤奖"))
        assertEquals(20000L, changed.getLong("personal_fund"))
        draft.detailed = false
        assertEquals(before, draft.payload().toString())
        draft.takeHome = "8800"
        val simple = draft.payload()!!
        assertFalse(simple.has("earnings"))
        assertEquals("other", simple.getString("fund_account_id"))
        assertEquals(880000L, simple.getLong("take_home"))
        assertEquals(before, original.toString())
    }
}
