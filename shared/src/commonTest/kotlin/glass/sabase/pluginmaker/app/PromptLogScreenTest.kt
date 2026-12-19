package glass.sabase.pluginmaker.app

import glass.sabase.pluginmaker.log.PromptRecord
import kotlin.test.Test
import kotlin.test.assertEquals

class PromptLogScreenTest {
    private val r = PromptRecord(
        id = "1", projectId = "p", jobId = "j", at = 1_797_651_296_000L, turn = 3, model = "claude-opus-5-5",
        instruction = "現在位置の近くにある観光スポットを一覧にして、タップで次の場所を出して、長押しで地図のリンクをスマホに出して",
        systemId = "s",
    )

    @Test
    fun 一覧の行は日時とモデルと何回目かと依頼の冒頭() {
        assertEquals("2026-12-19 12:34:56・claude-opus-5-5・3 回目", promptRecordHeadline(r))
        assertEquals(41, promptRecordLead(r).length)
        assertEquals('…', promptRecordLead(r).last())
        assertEquals("短い依頼 2行目", promptRecordLead(r.copy(instruction = "短い依頼\n2行目")))
    }

    @Test
    fun 共有のファイルの名前はプラグインの名前から作る() {
        assertEquals("カウンター-prompts.md", promptLogFileName("カウンター"))
        assertEquals("a_b-prompts-2.md", promptLogFileName("a/b", "-2"))
    }
}
