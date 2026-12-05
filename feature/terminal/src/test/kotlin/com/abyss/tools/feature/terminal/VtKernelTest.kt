package com.abyss.tools.feature.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * N-TERM-001 内核不变量（纯 JVM）：FR-001 支持面逐条覆盖 +
 * FR-002 安全忽略 + FR-005 滚回淘汰如实计数。
 *
 * 每个用例的期望值都按 VT 官方语义逐步推演（0 基光标、1 基参数、
 * 区内滚动），对应 AC-001「与标准终端一致」的判定基线。
 */
class VtKernelTest {

    private fun screen(cols: Int = 10, rows: Int = 4, scrollback: Int = 8): VtScreen =
        VtScreen(cols = cols, rows = rows, maxScrollback = scrollback)

    private fun render(text: String, cols: Int = 10, rows: Int = 4): Pair<VtParser, VtScreen> {
        val s = screen(cols, rows)
        val p = VtParser(s)
        p.feed(text)
        return p to s
    }

    // ── 基元（FR-001 前置）──────────────────────────────────────────

    @Test
    fun plainTextAndNewlineAdvanceCursor() {
        val (_, s) = render("ab\r\ncd")
        val rows = s.snapshot()
        assertEquals("ab", rows[0].text())
        assertEquals("cd", rows[1].text())
        assertEquals(1, s.cursorRow)
        assertEquals(2, s.cursorCol)
    }

    @Test
    fun carriageReturnResetsColumn() {
        val (_, s) = render("abc\rxy")
        assertEquals("xyc", s.snapshot()[0].text())
    }

    @Test
    fun backspaceClampsAtZero() {
        val (_, s) = render("abc\b\bz")
        assertEquals("azc", s.snapshot()[0].text())
        VtParser(screen()).feed("\b") // 起始退格：不越界、不崩
    }

    @Test
    fun tabJumpsToNextHardStop() {
        val (_, s) = render("a\tb")
        // a 在 0 列；tab 到第 8 列；b 落在 8 列
        assertEquals("a       b", s.snapshot()[0].text())
    }

    @Test
    fun belIsSwallowed() {
        val (_, s) = render("a\u0007b")
        assertEquals("ab", s.snapshot()[0].text())
    }

    @Test
    fun autoWrapAtColumnBoundary() {
        val (_, s) = render("0123456789AB", cols = 10, rows = 4)
        assertEquals("0123456789", s.snapshot()[0].text())
        assertEquals("AB", s.snapshot()[1].text())
    }

    // ── SGR（FR-001：颜色 / 粗体）───────────────────────────────────

    @Test
    fun sgrBoldAndBasicColors() {
        val (_, s) = render("\u001B[1;31mred bold\u001B[0m plain", cols = 40)
        val spans = s.snapshot()[0].spans()
        assertEquals(2, spans.size)
        assertEquals(VtStyle(bold = true, fg = 1), spans[0].style)
        assertEquals("red bold", spans[0].text)
        assertEquals(VtStyle.DEFAULT, spans[1].style)
        assertEquals(" plain", spans[1].text)
    }

    @Test
    fun sgrBrightForegroundAndBackground() {
        val (_, s) = render("\u001B[97;101mX\u001B[0m")
        val span = s.snapshot()[0].spans().single()
        assertEquals(VtStyle(bold = false, fg = 15, bg = 9), span.style)
        assertEquals("X", span.text)
    }

    @Test
    fun sgrDefaultsAndNoBold() {
        val (_, s) = render("\u001B[1;31mA\u001B[22mB\u001B[39mC")
        val spans = s.snapshot()[0].spans()
        assertEquals(VtStyle(bold = true, fg = 1), spans[0].style)
        assertEquals(VtStyle(bold = false, fg = 1), spans[1].style) // 22 取消粗体，色保持
        assertEquals(VtStyle(bold = false, fg = null), spans[2].style) // 39 默认前景
    }

    @Test
    fun sgr256ColorForeground() {
        val (_, s) = render("\u001B[38;5;196mX")
        assertEquals(196, s.snapshot()[0].spans().single().style.fg)
    }

    @Test
    fun sgr256ColorBackground() {
        val (_, s) = render("\u001B[48;5;21mX")
        assertEquals(21, s.snapshot()[0].spans().single().style.bg)
    }

    @Test
    fun sgrTruecolorMapsToNearestPaletteDeterministically() {
        val (_, s) = render("\u001B[38;2;255;0;0mX")
        // (255,0,0) 双命中：基本色 9 与立方 196 同为 0 距离 —— 平局取小
        assertEquals(9, s.snapshot()[0].spans().single().style.fg)
        assertEquals(232, VtPalette.nearest(8, 8, 8)) // 灰阶首格 (8,8,8) 精确命中
        assertEquals(VtPalette.nearest(8, 8, 8), VtPalette.nearest(8, 8, 8)) // 平局取小，稳定
    }

    @Test
    fun paletteCubeAndGrayscaleValues() {
        // 立方 16：RGB 全 0
        assertEquals(0, VtPalette.rgb(16)[0] + VtPalette.rgb(16)[1] + VtPalette.rgb(16)[2])
        // 灰阶 232 = (8,8,8)
        assertEquals(8, VtPalette.rgb(232)[0])
        assertEquals(8, VtPalette.rgb(232)[2])
        // 196 = (255,0,0)
        val red = VtPalette.rgb(196)
        assertEquals(255, red[0])
        assertEquals(0, red[1] + red[2])
    }

    // ── 光标移动（FR-001：CUU/CUD/CUF/CUB）──────────────────────────

    @Test
    fun cursorMovesWithClamping() {
        val (_, s) = render("abc\u001B[2D\u001B[1AX")
        // 'abc' 光标 3 列；CUB2 → 1 列；CUU1 → 行 0（顶夹）；写 X 覆盖 b 位
        assertEquals("aXc", s.snapshot()[0].text())
    }

    @Test
    fun cursorMovesClampAtScreenEdges() {
        val (_, s) = render("\u001B[99A\u001B[99D\u001B[99B\u001B[99C")
        assertEquals(3, s.cursorRow)
        assertEquals(9, s.cursorCol)
    }

    @Test
    fun cupAndChaAndVpa() {
        val (_, s) = render("\u001B[2;3HX") // 行 2 列 3（1 基）
        assertEquals("  X", s.snapshot()[1].text())
        val (_, s2) = render("abcdef\u001B[3GX") // CHA 到第 3 列
        assertEquals("abXdef", s2.snapshot()[0].text())
        val (_, s3) = render("\u001B[3dX") // VPA 到第 3 行（列不动）
        assertEquals("X", s3.snapshot()[2].text())
    }

    @Test
    fun defaultCursorParamsAreOne() {
        val (_, s) = render("abc\u001B[DX")
        assertEquals("abX", s.snapshot()[0].text()) // 缺省 1 格左移
    }

    // ── 擦除（FR-001：ED / EL）─────────────────────────────────────

    @Test
    fun eraseLineModes() {
        // EL0：光标第 3 列 → 清到行尾
        val (_, s0) = render("abcdef\u001B[3G\u001B[0K")
        assertEquals("ab", s0.snapshot()[0].text())
        // EL1：行首到光标（含）
        val (_, s1) = render("abcdef\u001B[3G\u001B[1K")
        assertEquals("   def", s1.snapshot()[0].text())
        // EL 缺省 0：先 CR 到 0 列 → 整行清
        val (_, s2) = render("abcdef\r\u001B[K")
        assertEquals("", s2.snapshot()[0].text())
        // EL2：整行清（光标任意）
        val (_, s3) = render("abcdef\u001B[2K")
        assertEquals("", s3.snapshot()[0].text())
    }

    @Test
    fun eraseDisplayModes() {
        // ED0：光标行 3 到屏尾清
        val (_, s) = render("a\r\nb\r\nc\r\nd\u001B[3;1H\u001B[0J")
        assertEquals("a", s.snapshot()[0].text())
        assertEquals("b", s.snapshot()[1].text())
        assertEquals("", s.snapshot()[2].text())
        assertEquals("", s.snapshot()[3].text())

        // ED1：屏首到光标行（含）清
        val (_, s1) = render("a\r\nb\r\nc\r\nd\u001B[3;1H\u001B[1J")
        assertEquals("", s1.snapshot()[0].text())
        assertEquals("", s1.snapshot()[1].text())
        assertEquals("", s1.snapshot()[2].text())
        assertEquals("d", s1.snapshot()[3].text())

        // ED2：全屏清
        val (_, s2) = render("a\r\nb\u001B[2J")
        assertTrue(s2.snapshot().all { it.text().isEmpty() })
    }

    @Test
    fun eraseCharsECH() {
        val (_, s) = render("abcdef\u001B[1G\u001B[2X") // 从列 1 起 2 格
        assertEquals("  cdef", s.snapshot()[0].text())
    }

    // ── 滚动区（FR-001：DECSTBM）───────────────────────────────────

    @Test
    fun scrollRegionLimitsScrollingToRegion() {
        // 4 行屏；DECSTBM 2-3（0 基行 1..2 为区）；区外行 0 = 头不动
        val (_, s) = render(
            "head" + "\u001B[2;3r" + "\u001B[2;1H" + "a\r\nb\r\nc\r\nd",
            cols = 10, rows = 4,
        )
        val rows = s.snapshot()
        // 区高 2：写入 4 行 → 2 行滚出（a、b 进滚回），屏内区留 c、d
        assertEquals("head", rows[0].text())
        assertEquals("c", rows[1].text())
        assertEquals("d", rows[2].text())
        assertEquals("", rows[3].text())
        assertEquals(2, s.scrollbackRows().size)
        assertEquals("a", s.scrollbackRows()[0].text())
        assertEquals("b", s.scrollbackRows()[1].text())
    }

    @Test
    fun invalidScrollRegionIsIgnored() {
        val (_, s) = render("x\u001B[3;2ry") // top >= bottom：忽略（FR-002）
        assertEquals("xy", s.snapshot()[0].text())
        VtParser(screen()).feed("\u001B[0;0r") // 顶底同行：忽略不炸
    }

    @Test
    fun reverseIndexScrollsDownInsideRegion() {
        // 区顶再 RI → 区内下滚：区尾行出区，区顶补空行；区外行 0 / 3 不动
        val (_, s) = render(
            "a\r\nb\r\nc\r\nd" + "\u001B[2;3r" + "\u001B[2;1H" + "\u001BM",
            cols = 10, rows = 4,
        )
        val rows = s.snapshot()
        assertEquals("a", rows[0].text()) // 区外（行 0）
        assertEquals("", rows[1].text()) // 区顶补空
        assertEquals("b", rows[2].text()) // 区内整体下移
        assertEquals("d", rows[3].text()) // 区外（行 3）—— c 被滚出区尾丢弃
    }

    // ── 滚回与淘汰（FR-005）─────────────────────────────────────────

    @Test
    fun scrollbackEvictionIsCountedHonestly() {
        val s = screen(cols = 4, rows = 2, scrollback = 3)
        val p = VtParser(s)
        // 7 行输出：屏 2 行 + 滚回 3 行 + 淘汰 3 行（1、2、3 被滚回上限挤掉）
        p.feed("1\r\n2\r\n3\r\n4\r\n5\r\n6\r\n7\r\n")
        assertEquals(3, s.scrollbackRows().size)
        assertEquals(3, s.evictedRows)
        assertEquals("4", s.scrollbackRows()[0].text())
        assertEquals("5", s.scrollbackRows()[1].text())
        assertEquals("6", s.scrollbackRows()[2].text())
        assertEquals("7", s.snapshot()[0].text()) // 屏内留最后一行
    }

    // ── 安全忽略（FR-002）───────────────────────────────────────────

    @Test
    fun unsupportedSequencesAreSwallowedWithoutGarbage() {
        val (_, s) = render(
            "a\u001B[?25h\u001B]0;window title\u0007\u001B\\ b\u001B(B c\u001B[99Z d\u001B[4h",
        )
        // DECSET（?25h）/ OSC 标题 / 字符集选择 / 未知 final Z / 无 '？' 的
        // DECSET 形态 4h 全部吞掉；只有裸文本上屏
        assertEquals("a b c d", s.snapshot()[0].text())
    }

    @Test
    fun incompleteSequencesAtEofAreSafe() {
        val (_, s) = render("ok\u001B[12;") // 悬空参数：不炸不吐
        assertEquals("ok", s.snapshot()[0].text())
        VtParser(screen()).feed("\u001B") // 孤立 ESC
        VtParser(screen()).feed("\u001B]0;unterminated") // 悬空 OSC
    }

    @Test
    fun parserNeverThrowsOnArbitraryControlNoise() {
        val p = VtParser(screen())
        val noise = buildString {
            for (code in 0..0x2F) append(code.toChar())
            for (code in 0x80..0xFF) append(code.toChar())
            append("  ??")
        }
        p.feed(noise) // 不抛即过（FR-002）
    }

    // ── 存取光标（ESC 7/8 与 CSI s/u）─────────────────────────────

    @Test
    fun decscDecrcSaveRestoreCursor() {
        val (_, s) = render("abc\u001B7\rxyz\u001B8W")
        // 保存于 'abc' 后（第 3 列）；覆盖写后恢复；W 落回第 3 列
        assertEquals("xyzW", s.snapshot()[0].text())
    }

    @Test
    fun csiSaveRestoreCursor() {
        val (_, s) = render("abc\u001B[s\rxyz\u001B[uW")
        assertEquals("xyzW", s.snapshot()[0].text())
    }

    // ── spans 合并（FR-003：渲染层消费单元）────────────────────────

    @Test
    fun spansMergeAdjacentSameStyleCells() {
        val (_, s) = render("\u001B[31mab\u001B[0mcd")
        val spans = s.snapshot()[0].spans()
        assertEquals(2, spans.size)
        assertEquals("ab", spans[0].text)
        assertEquals(VtStyle(fg = 1), spans[0].style)
        assertEquals("cd", spans[1].text)
    }

    @Test
    fun spansTrimTrailingDefaultBlanks() {
        val (_, s) = render("ab")
        assertEquals(1, s.snapshot()[0].spans().size)
        assertEquals("ab", s.snapshot()[0].spans().single().text)
        val empty = VtRow(List(4) { VtCell() })
        assertTrue(empty.spans().isEmpty())
    }

    // ── AC-001 样例：与标准终端一致的复合输出 ──────────────────────

    @Test
    fun ac001CompositeRenderMatchesStandardTerminal() {
        val (_, s) = render(
            "\u001B[2J\u001B[1;1H" +
                "\u001B[1;32mOK\u001B[0m three checks\r\n" +
                "\u001B[31mFAIL\u001B[0m one missing\r\n" +
                "\u001B[33mWARN\u001B[0m partial\r\n",
            cols = 40, rows = 6,
        )
        val rows = s.snapshot()
        assertEquals("OK three checks", rows[0].text())
        assertEquals("FAIL one missing", rows[1].text())
        assertEquals("WARN partial", rows[2].text())
        assertEquals(VtStyle(bold = true, fg = 2), rows[0].spans().first().style)
        assertEquals(VtStyle(fg = 1), rows[1].spans().first().style)
        assertEquals(VtStyle(fg = 3), rows[2].spans().first().style)
        assertEquals(3, s.cursorRow) // 三行后光标落在第 4 行（0 基 3）
    }

    // ── RIS 全复位 ──────────────────────────────────────────────────

    @Test
    fun fullResetClearsStyleRegionAndScreen() {
        val (_, s) = render("\u001B[4;4r\u001B[1;31mX\u001BcY")
        // RIS 后：滚动区复位全屏、样式清零、屏清、光标原点
        assertEquals("Y", s.snapshot()[0].text())
        assertEquals(0, s.cursorRow)
        assertEquals(1, s.cursorCol)
    }

    // ── 缺陷收口回归（组合 SGR / 字符串型序列 / 数值上限）──────────────

    /** 首行渲染文本（列宽默认 20；充裕以容纳一次性输出）。 */
    private fun firstLine(text: String, cols: Int = 20): String =
        render(text, cols = cols).second.snapshot()[0].text()

    @Test
    fun extendedColorDoesNotSwallowFollowingParams() {
        // 38;5;196 之后紧跟的 31 必须生效（旧实现多跳一位，把 31 吞掉）
        val (_, s) = render("\u001B[38;5;196;31mX")
        assertEquals(VtStyle(fg = 1), s.snapshot()[0].spans().single().style)

        // 38;2;255;0;0 之后的粗体 1 必须生效（旧实现吞掉 1）
        val (_, s2) = render("\u001B[38;2;255;0;0;1mX")
        assertEquals(VtStyle(bold = true, fg = 9), s2.snapshot()[0].spans().single().style)

        // 两条扩展色串联：通道与数值各自独立生效
        val (_, s3) = render("\u001B[48;5;21;38;5;196mX")
        assertEquals(VtStyle(fg = 196, bg = 21), s3.snapshot()[0].spans().single().style)

        // 扩展色后接被忽略的 SGR（4 下划线）再接 31：31 仍生效
        val (_, s4) = render("\u001B[1;38;5;196;4;31mX")
        assertEquals(VtStyle(bold = true, fg = 1), s4.snapshot()[0].spans().single().style)
    }

    @Test
    fun loneExtendedColorAtEndIsUnchanged() {
        // 无后续参数：修复后与旧行为一致（不回归）
        val (_, s) = render("\u001B[38;5;196mX")
        assertEquals(196, s.snapshot()[0].spans().single().style.fg)
    }

    @Test
    fun dcsPmApcSosStringsAreSwallowed() {
        // DCS：ESC P … ESC \ 整段吞掉（旧实现落到 GROUND，内容被当正文打印）
        assertEquals("ab", firstLine("a\u001BPqrs\u001B\\b"))
        // PM：ESC ^ … BEL
        assertEquals("ab", firstLine("a\u001B^proprietary\u0007b"))
        // APC：ESC _ … ESC \
        assertEquals("ab", firstLine("a\u001B_apc-payload\u001B\\b"))
        // SOS：ESC X … ESC \
        assertEquals("ab", firstLine("a\u001BXsos-payload\u001B\\b"))
    }

    @Test
    fun oversizedNumericParamsClampInsteadOfOverflow() {
        // 超长光标参数：旧实现 *10 累加溢出成负数 → 光标跳错；夹取后稳落末列
        val (_, s) = render("\u001B[99999999999999999999C") // cols = 10
        assertEquals(9, s.cursorCol)
        // 超长 SGR 参数：不抛异常、后续字符照常上屏
        assertEquals("X", firstLine("\u001B[99999999999999999999mX", cols = 10))
        // 超长 ECH 计数：夹取后不越界，只清光标之后
        assertEquals("abc", firstLine("abc\u001B[999999999999X", cols = 10))
    }

    @Test
    fun outOfRangeTruecolorComponentsClampAndDoNotOverflow() {
        // 旧实现 Int 平方溢出成负距离 → 选错色；夹取后等同按 255 处理
        assertEquals(VtPalette.nearest(255, 0, 0), VtPalette.nearest(1_000_000, 0, 0))
        assertEquals(
            VtPalette.nearest(255, 255, 255),
            VtPalette.nearest(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE),
        )
        // 直接喂超范围真彩：仍拿到确定的最近色（基本红 9），不因溢出选到暗色
        val (_, s) = render("\u001B[38;2;1000000;0;0mX")
        assertEquals(9, s.snapshot()[0].spans().single().style.fg)
    }
}
