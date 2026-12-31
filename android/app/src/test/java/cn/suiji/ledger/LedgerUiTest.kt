package cn.suiji.ledger

import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h568dp-night-xhdpi", fontScale = 1.5f)
class LedgerUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun openBook(tab: Int): Book =
        ui.runOnIdle {
            Book(ui.activity.application)
                .apply {
                    period = "2026-12"
                    config =
                        JSONObject(
                            """{"current_period":"2026-12","settings":{"payday":10},
                "accounts":[{"id":"bank","kind":"cash","name":"银行卡"},{"id":"fund","kind":"fund","name":"公积金"}],
                "categories":[{"id":"餐饮","name":"餐饮"},{"id":"工资","name":"工资"}]}"""
                        )
                    reports =
                        mapOf(
                            "get_budget_status" to
                                JSONObject("""{"meta":{"period_key":"2026-12"},"items":[]}"""),
                            "query_transactions" to
                                JSONObject(
                                    """{"total":2,"items":[
                    {"id":"a","type":"EXPENSE","merchant":"晚餐","amount":6000,"occurred_at":"2026-12-12T10:00:00Z"},
                    {"id":"b","type":"INCOME","category_id":"公积金","amount":85000,"occurred_at":"2026-12-11T10:00:00Z"}]}"""
                                ),
                        )
                    this.tab = tab
                }
                .also { book ->
                    ui.activity.setContent {
                        SuijiTheme { Ledger(book, remember { SnackbarHostState() }) }
                    }
                }
        }

    private fun show(label: String) = ui.onNodeWithText(label).performScrollTo().assertIsDisplayed()

    @Test
    fun nightLoginAndConnectionErrors() {
        assertTrue(
            ui.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        )
        show("打开账本").performClick()
        show("请填写登录密码")
        ui.onNodeWithContentDescription("显示密码").performClick()
        ui.onNodeWithContentDescription("隐藏密码").assertExists()
        val book = openBook(0)
        ui.runOnIdle { book.refreshError = "连接中断" }
        ui.onNodeWithText("刷新失败", substring = true).assertIsDisplayed()
        ui.runOnIdle { book.reports = emptyMap() }
        ui.onNodeWithText("未能读取账本").assertIsDisplayed()
        show("重新连接").assertIsEnabled()
    }

    @Test
    fun salarySheetScrollsAndKeepsDraftsSeparate() {
        openBook(3)
        ui.onNodeWithText("新建计划").performClick()
        ui.onNodeWithContentDescription("关闭").assertIsDisplayed()
        ui.onNodeWithText("个税").assertDoesNotExist()
        show("保存计划").assertIsNotEnabled()
        show("实际到手（元）").performTextInput("12600.01")
        show("公积金入账合计（元，可选）").performTextInput("1800")
        show("改用工资条明细计算").performSemanticsAction(SemanticsActions.OnClick)
        show("基本工资").performTextInput("14900")
        show("个税").performTextInput("500")
        show("返回到手金额简记").performSemanticsAction(SemanticsActions.OnClick)
        show("12600.01")
        show("1800")
        show("保存计划").assertIsEnabled().assertHeightIsAtLeast(48.dp)
        ui.onNodeWithContentDescription("关闭")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithText("保存计划").assertDoesNotExist()
    }

    @Test
    fun batchDeletionRequiresConfirmationAndCanBeCancelled() {
        openBook(1)
        val list = ui.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("批量"))
        ui.onNodeWithText("批量").performClick()
        list.performScrollToNode(hasText("全选本页"))
        ui.onNodeWithText("全选本页").performClick()
        ui.onNodeWithText("处理 2 笔").performClick()
        ui.onNodeWithText("应用修改").assertIsNotEnabled()
        show("批量删除…").performClick()
        ui.onNodeWithText("确认删除").assertIsDisplayed()
        ui.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        ui.onNodeWithText("确认删除").assertDoesNotExist()
        ui.onNodeWithText("处理 2 笔").assertIsEnabled()
    }

    @Test
    fun oldBudgetIsNotShownAsTheNextMonth() {
        val book = openBook(3)
        val list = ui.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("设置预算"))
        ui.onNodeWithText("设置预算").assertIsEnabled()
        ui.runOnIdle {
            book.period = "2027-01"
            book.refreshError = "网络不可用"
        }
        list.performScrollToNode(hasText("未能更新账期"))
        ui.onNodeWithText("设置预算").assertDoesNotExist()
        ui.onNodeWithText("未能更新账期").assertIsDisplayed()
    }

    @Test
    fun searchLongCategoryListAndEditEntry() {
        val book = openBook(0)
        ui.runOnIdle {
            val categories = book.config.getJSONArray("categories")
            for (i in 1..30) categories.put(obj("id" to "id-$i", "name" to "分类选项$i"))
            book.entry()
        }
        show("分类").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithText("搜索选项").performTextInput("选项29")
        ui.onNodeWithText("分类选项29")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        show("分类选项29")
        for (key in listOf("3", "5", "+", "1", "2")) show(key)
            .performSemanticsAction(SemanticsActions.OnClick)
        show("合计 ¥47.00")
        show("保存账单").assertIsEnabled()
    }

    @Test
    fun summaryOptionsAndLocalPreferences() {
        val book = openBook(0)
        ui.runOnIdle {
            book.reports =
                book.reports +
                    ("get_surplus_summary" to
                        obj("cash_income" to 999999999999L, "cash_surplus" to 999999999999L))
        }
        val list = ui.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("统计选项与节余明细"))
        ui.onNodeWithText("统计选项与节余明细").performSemanticsAction(SemanticsActions.OnClick)
        list.performScrollToNode(hasText("剔除一次性收支"))
        ui.onNodeWithText("剔除一次性收支").assertIsOff()
        ui.onNodeWithContentDescription("账本设置").performClick()
        show("首页显示").performSemanticsAction(SemanticsActions.OnClick)
        show("节余趋势").assertIsOn().performSemanticsAction(SemanticsActions.OnClick)
        ui.runOnIdle { assertFalse("trend" in Book(ui.activity.application).home) }
        ui.onNodeWithContentDescription("返回账本设置").performSemanticsAction(SemanticsActions.OnClick)
        show("首页显示")
    }
}
